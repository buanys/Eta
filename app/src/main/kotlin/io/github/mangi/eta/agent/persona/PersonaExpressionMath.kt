package io.github.mangi.eta.agent.persona

import kotlin.math.exp
import kotlin.math.ln

/**
 * 表达：八种回法、口头禅、按对方的反应学偏好。全是纯函数。
 *
 * 分工：**情境先过滤，性格再采样**。危机里不许开玩笑，人家让帮忙就先解决问题；
 * 只有开放的话题才轮到"她平时爱怎么说话"。
 */
internal object PersonaExpressionMath {

    /** 采样温度：越低越守规矩，越高越随机。0.35 是"有点个性但不乱来"。 */
    const val TEMPERATURE = 0.35
    /** 每轮学一点点，避免一次反应就把口吻带跑。 */
    const val LEARN_STEP = 0.12
    /** 口头禅每次使用加的分、每晚衰减。 */
    const val CATCHPHRASE_GAIN = 1.0
    const val CATCHPHRASE_DECAY = 0.85

    enum class Strategy(val wire: String, val label: String, val prior: Double) {
        EMPATHY("empathy", "共情", 0.25),
        ADVICE("advice", "给建议", 0.15),
        TEASE("tease", "调侃", 0.10),
        ASK("ask", "追问", 0.12),
        SHARE("share", "说自己的事", 0.10),
        COQUETRY("coquetry", "撒娇", 0.03),
        QUIET("quiet", "安静陪着", 0.15),
        ENCOURAGE("encourage", "鼓励", 0.10),
        ;

        companion object {
            fun of(wire: String?): Strategy? = entries.firstOrNull { it.wire == wire }
        }
    }

    enum class Situation { CRISIS, REQUEST, OPEN }

    private val CRISIS_WORDS = listOf("自杀", "不想活", "活不下去", "崩溃", "撑不住", "难受死")
    private val REQUEST_WORDS = listOf("帮我", "怎么", "能不能", "查一下", "写个", "修一下", "怎么办")

    fun situation(prompt: String): Situation = when {
        CRISIS_WORDS.any { prompt.contains(it) } -> Situation.CRISIS
        REQUEST_WORDS.any { prompt.contains(it) } -> Situation.REQUEST
        else -> Situation.OPEN
    }

    /** 危机固定认真回答；请求固定先解决问题；只有开放话题才按性格采样。 */
    fun allowed(situation: Situation): List<Strategy> = when (situation) {
        Situation.CRISIS -> listOf(Strategy.EMPATHY, Strategy.QUIET, Strategy.ENCOURAGE)
        Situation.REQUEST -> listOf(Strategy.ADVICE, Strategy.ASK)
        Situation.OPEN -> Strategy.entries
    }

    /** 对方的反应加进偏好：喜欢 +1、没反应 0、不喜欢 −1；带饱和，不会越学越极端。 */
    fun learn(
        prefs: Map<String, Double>,
        strategy: Strategy?,
        reaction: Int,
    ): Map<String, Double> {
        if (strategy == null || reaction == 0) return prefs
        val current = prefs[strategy.wire] ?: 0.0
        val step = LEARN_STEP * reaction.coerceIn(-1, 1)
        val next = (current + step * (1 - current.coerceAtLeast(0.0))).coerceIn(-0.5, 1.0)
        return prefs + (strategy.wire to next)
    }

    /** softmax 采样；`next()` 返回 [0,1)。 */
    fun pick(
        prefs: Map<String, Double>,
        allowed: List<Strategy>,
        next: () -> Double,
        temperature: Double = TEMPERATURE,
    ): Strategy {
        if (allowed.isEmpty()) return Strategy.QUIET
        if (allowed.size == 1) return allowed.single()
        val scores = allowed.map { (it.prior + (prefs[it.wire] ?: 0.0)) / temperature.coerceAtLeast(0.01) }
        val max = scores.max()
        val weights = scores.map { exp(it - max) }
        val total = weights.sum()
        var roll = next().coerceIn(0.0, 0.999_999) * total
        for (index in allowed.indices) {
            roll -= weights[index]
            if (roll <= 0.0) return allowed[index]
        }
        return allowed.last()
    }

    /** 口头禅的门槛随亲密度下降：处得越久，越像对方说话。 */
    fun catchphraseReady(weight: Double, intimacy: Double): Boolean {
        val gate = 4.0 - 2.5 * (intimacy / 100.0).coerceIn(0.0, 1.0)
        return weight >= gate
    }

    /** 每晚衰减：不用的短语慢慢退场。 */
    fun nightly(weight: Double): Double = (weight * CATCHPHRASE_DECAY).coerceAtLeast(0.0)

    /** 用了一次：按对方当时的反应加权重。 */
    fun used(weight: Double, reaction: Int): Double =
        (weight + CATCHPHRASE_GAIN + reaction).coerceAtLeast(0.0)

    /** 监控台用：把偏好翻成人话，不显示小数。 */
    fun describe(prefs: Map<String, Double>): List<Pair<Strategy, Double>> =
        Strategy.entries
            .map { it to (prefs[it.wire] ?: 0.0) }
            .sortedByDescending { it.second }

    /** 供调试：把分数压成 1..6 的百分制，不参与决策。 */
    fun percent(value: Double): Int = ((value.coerceIn(-0.5, 1.0) + 0.5) / 1.5 * 100).toInt()
}
