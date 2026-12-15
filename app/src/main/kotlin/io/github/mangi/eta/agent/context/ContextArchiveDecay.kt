package io.github.mangi.eta.agent.context

import io.github.mangi.eta.data.db.ContextArchiveEntryEntity

/**
 * 温层归档的衰减与遗忘策略。全部是纯函数，方便单测和校准。
 *
 * 只有强度确实低于阈值才会降级；`pinned` 一律豁免。降级是软操作：dormant 仍可召回，
 * pruned 才清正文，且保留来源指针与计数，所以误杀之后还能按 id 恢复。
 */
internal object ContextArchiveDecay {

    const val DAY_MS = 24L * 60 * 60 * 1000
    private const val EPSILON = 1e-4

    data class Policy(
        val enabled: Boolean = true,
        /** 强度减半所需天数。 */
        val halfLifeDays: Double = 30.0,
        /** 低于此强度转 dormant。 */
        val dormantStrength: Double = 0.25,
        /** 低于此强度且久未命中才转 pruned。 */
        val pruneStrength: Double = 0.05,
        /** 距最后一次命中多少天后才允许 prune。 */
        val pruneIdleDays: Double = 120.0,
        /** 条目默认保留天数；null 表示不设期限。 */
        val retentionDays: Double? = null,
    )

    /** 指数衰减：每过一个半衰期强度减半，不改历史，可重复计算。 */
    fun decayStrength(
        strength: Double,
        elapsedDays: Double,
        halfLifeDays: Double,
    ): Double {
        if (strength <= 0.0) return 0.0
        if (halfLifeDays <= 0.0) return strength.coerceIn(0.0, 1.0)
        if (elapsedDays <= 0.0) return strength.coerceIn(0.0, 1.0)
        val halvings = elapsedDays / halfLifeDays
        return (strength * Math.pow(0.5, halvings)).coerceIn(0.0, 1.0)
    }

    /** 命中一次：强度回到 1.0，命中计数由调用方累加。 */
    fun strengthAfterHit(current: Double): Double = maxOf(current, 1.0)

    /**
     * 一次评估后的新状态与强度；null 表示不需要写库（状态与强度都没变）。
     */
    data class Decision(
        val strength: Double,
        val status: String,
        val clearSummary: Boolean,
    )

    fun evaluate(
        entry: ContextArchiveEntryEntity,
        now: Long,
        policy: Policy,
    ): Decision? {
        if (!policy.enabled || entry.pinned) return null
        if (entry.status == ContextArchiveEntryEntity.STATUS_PRUNED) return null
        val idleSince = entry.lastHitAt ?: entry.createdAt
        val idleDays = (now - idleSince).toDouble() / DAY_MS
        if (idleDays <= 0.0) return null
        val strength = decayStrength(entry.strength, idleDays, policy.halfLifeDays)
        val expiredByRetention = policy.retentionDays?.let { days ->
            now - entry.createdAt >= (days * DAY_MS).toLong()
        } ?: false
        val status = when {
            expiredByRetention && strength <= policy.dormantStrength ->
                ContextArchiveEntryEntity.STATUS_PRUNED
            strength <= policy.pruneStrength && idleDays >= policy.pruneIdleDays ->
                ContextArchiveEntryEntity.STATUS_PRUNED
            strength <= policy.dormantStrength ->
                ContextArchiveEntryEntity.STATUS_DORMANT
            else -> ContextArchiveEntryEntity.STATUS_ACTIVE
        }
        val unchanged = status == entry.status &&
            kotlin.math.abs(strength - entry.strength) < EPSILON
        if (unchanged) return null
        return Decision(
            strength = strength,
            status = status,
            clearSummary = status == ContextArchiveEntryEntity.STATUS_PRUNED &&
                entry.status != ContextArchiveEntryEntity.STATUS_PRUNED,
        )
    }

    /** 恢复一条被衰减的条目：回到 active、强度复位、保留原命中历史。 */
    fun restored(entry: ContextArchiveEntryEntity): ContextArchiveEntryEntity =
        entry.copy(strength = 1.0, status = ContextArchiveEntryEntity.STATUS_ACTIVE)

    /** 召回排序权重：强度主导，命中次数做轻微加成，固定条目最优先。 */
    fun rankScore(entry: ContextArchiveEntryEntity): Double {
        if (entry.pinned) return Double.MAX_VALUE
        val hits = 1.0 + entry.hitCount.coerceAtMost(20) * 0.05
        return entry.strength * hits
    }
}
