package io.github.mangi.eta.agent.persona

import kotlin.math.pow

/**
 * 人格快照与它的演化规则。纯函数，不碰数据库，可单测。
 *
 * 三层三套时间常数：
 * - 快变量（情绪、精力）按半衰期指数衰减回基线；
 * - 慢变量（信任、熟悉度）按天推进，信任对数增长 + 常量衰减；
 * - 事件只给增量，删掉事件照样能算出「现在什么状态」。
 */
internal data class PersonaSnapshot(
    val valence: Double = 0.0,
    val arousal: Double = 0.3,
    val energy: Double = 0.7,
    val trust: Double = 0.3,
    val familiarity: Double = 0.0,
    val lastReason: String = "",
    val lastEventAt: Long = 0L,
) {
    fun clamped(): PersonaSnapshot = copy(
        valence = valence.coerceIn(-1.0, 1.0),
        arousal = arousal.coerceIn(0.0, 1.0),
        energy = energy.coerceIn(0.0, 1.0),
        trust = trust.coerceIn(0.0, 1.0),
        familiarity = familiarity.coerceIn(0.0, 1.0),
    )
}

internal enum class PersonaEventKind { PRAISED, REBUKED, LATE_NIGHT, LONG_SESSION, INTERACTION }

internal object PersonaStateMath {

    /** 情绪半衰期（小时）：效价 6、唤醒 2、精力 12。 */
    const val VALENCE_HALF_LIFE_HOURS = 6.0
    const val AROUSAL_HALF_LIFE_HOURS = 2.0
    const val ENERGY_HALF_LIFE_HOURS = 12.0

    /** 信任：每次有效交互向 1 靠 2%，每天掉 0.004；熟悉度按 500 轮饱和。 */
    const val TRUST_GAIN = 0.02
    const val TRUST_DAILY_DECAY = 0.004
    const val FAMILIARITY_TURNS = 500.0

    /** 熟悉度只增不减：`1 - exp(-turns / 500)`。 */
    fun familiarityFor(turns: Int): Double = 1 - kotlin.math.exp(-turns / FAMILIARITY_TURNS)

    private const val HOUR_MS = 3_600_000.0
    private const val DAY_MS = 86_400_000.0

    fun baseline() = PersonaSnapshot()

    /** 事件增量。同一事件重复触发会持续累积，这是「连续被怼才真的冷下来」的来源。 */
    fun apply(snapshot: PersonaSnapshot, kind: PersonaEventKind, reason: String, now: Long): PersonaSnapshot {
        val next = when (kind) {
            PersonaEventKind.PRAISED -> snapshot.copy(
                valence = snapshot.valence + 0.15,
                arousal = snapshot.arousal + 0.05,
            )
            PersonaEventKind.REBUKED -> snapshot.copy(
                valence = snapshot.valence - 0.20,
                arousal = snapshot.arousal + 0.10,
            )
            PersonaEventKind.LATE_NIGHT -> snapshot.copy(energy = snapshot.energy - 0.10)
            PersonaEventKind.LONG_SESSION -> snapshot.copy(energy = snapshot.energy - 0.15)
            PersonaEventKind.INTERACTION -> snapshot.copy(
                trust = snapshot.trust + TRUST_GAIN * (1 - snapshot.trust),
            )
        }
        return next.copy(lastReason = reason.ifBlank { snapshot.lastReason }, lastEventAt = now).clamped()
    }

    /** 从上次事件到现在，按半衰期把快变量拉回基线；慢变量按整天推进。 */
    fun decay(snapshot: PersonaSnapshot, now: Long): PersonaSnapshot {
        val elapsed = (now - snapshot.lastEventAt).coerceAtLeast(0L)
        if (elapsed == 0L) return snapshot
        val base = baseline()
        val valence = decayToward(snapshot.valence, base.valence, elapsed, VALENCE_HALF_LIFE_HOURS)
        val arousal = decayToward(snapshot.arousal, base.arousal, elapsed, AROUSAL_HALF_LIFE_HOURS)
        val energy = decayToward(snapshot.energy, base.energy, elapsed, ENERGY_HALF_LIFE_HOURS)
        val days = elapsed / DAY_MS
        val trust = (snapshot.trust - TRUST_DAILY_DECAY * days).coerceAtLeast(0.0)
        return snapshot.copy(
            valence = valence,
            arousal = arousal,
            energy = energy,
            trust = trust,
        ).clamped()
    }

    private fun decayToward(value: Double, target: Double, elapsedMs: Long, halfLifeHours: Double): Double {
        val halfLives = elapsedMs / HOUR_MS / halfLifeHours
        val remaining = 0.5.pow(halfLives)
        return target + (value - target) * remaining
    }
}
