package io.github.mangi.eta.agent.persona.life

import kotlin.math.min
import kotlin.math.pow

/**
 * 一条命的演化规则。全是纯函数：不查库、不看系统时钟，方便对着数字调参、也方便单测。
 *
 * 三套时间常数：
 * - 心情按半衰期回落到由「情绪敏感度」决定的基线；
 * - 关系是一堆带天数的修正项，各自线性淡出；
 * - 阶段只升不降。
 */
internal object PersonaLifeMath {

    const val HOUR_MS = 3_600_000.0
    const val DAY_MS = 86_400_000.0

    /** 心情回落半衰期：6 小时。 */
    const val MOOD_HALF_LIFE_HOURS = 6.0
    /** 精力回落半衰期：12 小时。 */
    const val ENERGY_HALF_LIFE_HOURS = 12.0
    /** 唤醒基线：清醒时精力在 0.7 附近。 */
    const val ENERGY_BASE = 0.7
    const val AROUSAL_BASE = 0.3

    /** 情绪敏感度默认值（0..1），由性格的 N 维决定；没定性格时取中间。 */
    const val DEFAULT_N = 0.5
    const val DEFAULT_A = 0.5

    /** 阶段点数门槛：认识 / 聊得来 / 好朋友 / 知己。 */
    val STAGE_POINTS = listOf(0.0, 12.0, 40.0, 100.0)
    val FRIEND_STAGES = listOf("认识", "聊得来", "好朋友", "知己")
    val LOVER_STAGES = listOf("心动", "热恋", "稳定", "默契")

    /**
     * 一条消息对她意味着什么，以及满强度时的效果。
     *
     * 负项进「心结」，正项进「亲密度」；`days` 是这条影响从满值线性淡到 0 的天数。
     */
    data class Appraisal(
        val closeness: Double = 0.0,
        val grudge: Double = 0.0,
        val mood: Double,
        val days: Int,
        val label: String,
    )

    val APPRAISALS: Map<String, Appraisal> = mapOf(
        "praise" to Appraisal(closeness = 0.08, mood = 0.35, days = 14, label = "被夸了"),
        "warmth" to Appraisal(closeness = 0.10, mood = 0.30, days = 21, label = "被关心了"),
        "share" to Appraisal(closeness = 0.06, mood = 0.15, days = 14, label = "对方跟她分享"),
        "seek_comfort" to Appraisal(closeness = 0.08, mood = -0.05, days = 21, label = "对方找她倾诉"),
        "apology" to Appraisal(closeness = 0.10, mood = 0.25, days = 21, label = "对方道歉了"),
        "offense" to Appraisal(grudge = 0.25, mood = -0.35, days = 10, label = "被冒犯了"),
        "insult" to Appraisal(grudge = 0.45, mood = -0.55, days = 30, label = "被骂了"),
        "neglect" to Appraisal(grudge = 0.05, mood = -0.25, days = 3, label = "好久没人理"),
        "reunion" to Appraisal(closeness = 0.04, mood = 0.30, days = 7, label = "对方回来了"),
    )

    /** 平稳时的基线由 N 决定：越敏感的人反而越容易停在低处。 */
    fun baseline(traitsN: Double = DEFAULT_N): Double = 0.15 + 0.2 * (0.5 - traitsN.coerceIn(0.0, 1.0))

    fun moodNow(mood: Mood, traitsN: Double, now: Long): Mood {
        if (mood.at == 0L) return mood
        val base = baseline(traitsN)
        val hours = (now - mood.at).coerceAtLeast(0L) / HOUR_MS
        val k = 0.5.pow(hours / MOOD_HALF_LIFE_HOURS)
        val energyK = 0.5.pow(hours / ENERGY_HALF_LIFE_HOURS)
        val valence = base + (mood.valence - base) * k
        val settled = k < 0.25
        return mood.copy(
            valence = valence,
            arousal = AROUSAL_BASE + (mood.arousal - AROUSAL_BASE) * k,
            energy = ENERGY_BASE + (mood.energy - ENERGY_BASE) * energyK,
            label = if (settled) labelOf(valence) else mood.label,
            reason = if (settled) "" else mood.reason,
        )
    }

    fun labelOf(valence: Double): String = when {
        valence >= 0.55 -> "开心"
        valence >= 0.3 -> "心情不错"
        valence >= 0.05 -> "平静"
        valence >= -0.25 -> "有点低落"
        else -> "难过"
    }

    /**
     * 应用一次评估。返回新的心情与要追加的关系项；纯函数，谁来落库由调用方决定。
     *
     * 道歉还会把之前每一个旧伤砍一半——但不会一次抹平。
     */
    fun appraise(
        mood: Mood,
        bond: Bond,
        kind: String,
        intensity: Double,
        reason: String,
        now: Long,
        traitsN: Double = DEFAULT_N,
        traitsA: Double = DEFAULT_A,
        feeling: String = "",
        existingMods: List<BondMod> = bond.mods,
    ): Pair<Mood, List<BondMod>> {
        val spec = APPRAISALS[kind] ?: return mood to existingMods
        val k = intensity.coerceIn(0.1, 1.0)
        val sensitivity = if (spec.mood < 0) 1 + 0.8 * (traitsN - 0.5) * 2 else 1.0
        val current = moodNow(mood, traitsN, now)
        val valence = (current.valence + spec.mood * k * sensitivity).coerceIn(-1.0, 1.0)
        val nextMood = Mood(
            valence = valence,
            arousal = (current.arousal + 0.3 * k).coerceIn(0.0, 1.0),
            energy = current.energy,
            label = feeling.take(8).ifBlank { labelOf(valence) },
            reason = reason.ifBlank { spec.label }.take(40),
            at = now,
        )
        val value = if (spec.closeness > 0) spec.closeness * k else -(spec.grudge * k)
        val mods = existingMods.toMutableList()
        mods += BondMod(
            kind = kind,
            value = value,
            days = spec.days,
            at = now,
            reason = reason.ifBlank { spec.label }.take(40),
        )
        if (kind == "apology") {
            for (index in mods.indices) {
                val m = mods[index]
                if (m.value < 0 && m.at <= now && !m.forgiven) mods[index] = m.copy(value = m.value / 2, forgiven = true)
            }
        }
        val trimmed = if (mods.size > 200) mods.filter { weight(it, now) > 0.0 }.takeLast(200) else mods
        return nextMood to trimmed
    }

    fun weight(mod: BondMod, now: Long): Double =
        if (mod.days <= 0) 0.0 else (1.0 - (now - mod.at) / (mod.days * DAY_MS)).coerceAtLeast(0.0)

    data class BondNow(val closeness: Double, val grudge: Double, val hurt: BondMod?)

    fun bondNow(bond: Bond, now: Long, traitsN: Double = DEFAULT_N, traitsA: Double = DEFAULT_A): BondNow {
        var closeness = 0.0
        var grudge = 0.0
        var hurt: BondMod? = null
        for (mod in bond.mods) {
            val w = weight(mod, now)
            if (w == 0.0) continue
            if (mod.value > 0) {
                closeness += mod.value * w
            } else {
                // 敏感又不好相处的人，伤得更重、记得更久。
                grudge += -mod.value * (1 + traitsN - 0.5 * traitsA) * w
                if (hurt == null || mod.at >= hurt.at) hurt = mod
            }
        }
        return BondNow(
            closeness = min(1.0, closeness),
            grudge = min(1.0, grudge),
            hurt = if (grudge > 0.05) hurt else null,
        )
    }

    fun stageOf(intimacy: Double): Int = STAGE_POINTS.indexOfLast { intimacy >= it }.coerceAtLeast(0)

    fun stageNames(lover: Boolean): List<String> = if (lover) LOVER_STAGES else FRIEND_STAGES

    /** 阶段只升不降：返回应当采用的阶段。 */
    fun settleStage(bond: Bond, now: Long): Bond {
        val next = maxOf(stageOf(bond.intimacy), bond.stage)
        return if (next == bond.stage) bond else bond.copy(stage = next, stageAt = now)
    }

    /** 最近的关系变化，新的在前，已淡出的不算。 */
    fun recentChanges(bond: Bond, now: Long, limit: Int = 6): List<BondMod> =
        bond.mods.filter { weight(it, now) > 0.0 }.takeLast(limit).reversed()
}
