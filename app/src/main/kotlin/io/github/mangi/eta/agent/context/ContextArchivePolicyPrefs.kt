package io.github.mangi.eta.agent.context

import io.github.mangi.eta.config.Prefs

/**
 * 从偏好读温层衰减策略。缺省值与 [ContextArchiveDecay.Policy] 一致，
 * 用户可在设置页调整半衰期、保留天数与 prune 闲置天数。
 */
internal object ContextArchivePolicyPrefs {
    fun fromPrefs(): ContextArchiveDecay.Policy = ContextArchiveDecay.Policy(
        enabled = Prefs.isEnabled(Prefs.Keys.AGENT_CONTEXT_ARCHIVE_DECAY_ENABLED),
        halfLifeDays = Prefs.getInt(Prefs.Keys.AGENT_CONTEXT_ARCHIVE_HALF_LIFE_DAYS)
            .coerceIn(1, 3650).toDouble(),
        pruneIdleDays = Prefs.getInt(Prefs.Keys.AGENT_CONTEXT_ARCHIVE_PRUNE_IDLE_DAYS)
            .coerceIn(1, 3650).toDouble(),
        retentionDays = Prefs.getInt(Prefs.Keys.AGENT_CONTEXT_ARCHIVE_RETENTION_DAYS)
            .takeIf { it > 0 }?.toDouble(),
    )
}
