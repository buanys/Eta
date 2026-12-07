package io.github.mangi.eta.agent.persona

import kotlin.math.pow
import kotlin.random.Random

/**
 * 表达库：口吻不是写死的，是被聊出来的。
 *
 * 学习只收「一段话本身」——整句、短、无换行、无代码、非寒暄；
 * 使用按 `权重 × 时间衰减` 加权采样一条，权重随命中上升、随时间下降。
 */
internal object PersonaExpressionBank {

    const val MIN_CHARS = 4
    const val MAX_CHARS = 40
    const val INITIAL_WEIGHT = 0.5
    const val HIT_BONUS = 0.05
    const val HALF_LIFE_DAYS = 30.0
    const val PRUNE_BELOW = 0.05
    const val PRUNE_AFTER_DAYS = 90

    private val GREETINGS = setOf("好的", "嗯", "收到", "在的", "你好", "谢谢", "好", "行")
    private val DAY_MS = 86_400_000.0

    fun isLearnable(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.length !in MIN_CHARS..MAX_CHARS) return false
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) return false
        if (trimmed.contains("```") || trimmed.contains('\n')) return false
        if (trimmed in GREETINGS) return false
        // 至少有一个字母、数字或汉字，纯符号不要
        return trimmed.any { it.isLetterOrDigit() }
    }

    /** 权重随最近一次命中衰减：半衰期 30 天。 */
    fun effectiveWeight(weight: Double, lastHitAt: Long?, now: Long): Double {
        val base = lastHitAt ?: return weight
        val days = (now - base).coerceAtLeast(0L) / DAY_MS
        return weight * 0.5.pow(days / HALF_LIFE_DAYS)
    }

    fun hit(weight: Double): Double = (weight + HIT_BONUS).coerceAtMost(1.0)

    fun shouldPrune(weight: Double, lastHitAt: Long?, now: Long): Boolean {
        if (weight >= PRUNE_BELOW) return false
        val reference = lastHitAt ?: return true
        return now - reference > PRUNE_AFTER_DAYS * 86_400_000L
    }

    fun pick(
        candidates: List<Candidate>,
        now: Long,
        random: Random = Random.Default,
    ): Candidate? {
        if (candidates.isEmpty()) return null
        val weighted = candidates.map { it to effectiveWeight(it.weight, it.lastHitAt, now) }
            .filter { it.second > 0.0 }
        if (weighted.isEmpty()) return null
        val total = weighted.sumOf { it.second }
        var cursor = random.nextDouble() * total
        for ((candidate, weight) in weighted) {
            cursor -= weight
            if (cursor <= 0.0) return candidate
        }
        return weighted.last().first
    }

    data class Candidate(val id: Long, val text: String, val weight: Double, val lastHitAt: Long?)
}
