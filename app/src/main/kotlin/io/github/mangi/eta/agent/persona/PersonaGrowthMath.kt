package io.github.mangi.eta.agent.persona

/**
 * 每周成长：只动五个维度，每项最多 ±0.03，而且拉得住。
 *
 * 两条纪律：
 * 1. **必须有原因**。说不清因为哪件事变的，就不准变。
 * 2. **往锚点拉**。每调一次都被基线拽一点，避免连着几十周漂成一个陌生人。
 */
internal object PersonaGrowthMath {

    const val MAX_STEP = 0.03
    const val ANCHOR_PULL = 0.02
    const val ANCHOR = 0.5
    const val MIN_VALUE = 0.05
    const val MAX_VALUE = 0.95

    /** 大五：开放 / 尽责 / 外向 / 宜人 / 神经质。 */
    val TRAITS = listOf("o", "c", "e", "a", "n")

    fun label(trait: String): String = when (trait) {
        "o" -> "开放"
        "c" -> "较真"
        "e" -> "外向"
        "a" -> "随和"
        "n" -> "敏感"
        else -> trait
    }

    fun baseline(traits5: Map<String, Double>): Map<String, Double> =
        TRAITS.associateWith { (traits5[it] ?: ANCHOR).coerceIn(MIN_VALUE, MAX_VALUE) }

    /** 一步：先夹住步长，再按锚点拉回一点，最后夹住取值范围。 */
    fun step(current: Double, delta: Double): Double {
        val stepped = current + delta.coerceIn(-MAX_STEP, MAX_STEP) + ANCHOR_PULL * (ANCHOR - current)
        return stepped.coerceIn(MIN_VALUE, MAX_VALUE)
    }

    /** 撤销一步。 */
    fun undo(current: Double, before: Double): Double = before.coerceIn(MIN_VALUE, MAX_VALUE)

    /** 把模型给的「往哪边动」翻成可落库的步长；方向不清或幅度为 0 就丢掉。 */
    fun sanitize(trait: String, delta: Double): Double? {
        if (trait !in TRAITS) return null
        if (delta == 0.0 || delta.isNaN()) return null
        return delta.coerceIn(-MAX_STEP, MAX_STEP)
    }
}
