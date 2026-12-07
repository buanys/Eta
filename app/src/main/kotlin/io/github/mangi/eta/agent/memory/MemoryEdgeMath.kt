package io.github.mangi.eta.agent.memory

import kotlin.math.log2
import kotlin.math.pow

/** 一条带分数的召回候选。MMR 要比正文的相似度，所以正文一起带着。 */
internal data class Scored(
    val id: String,
    val text: String,
    val score: Double,
)

/**
 * 联想边的全部算术。纯函数，不碰数据库、不碰 Android API——
 * 这台机器上 Robolectric 起不来，公式只能靠纯 JVM 单测守住。
 *
 * 参数取自 `记忆星云模型.md` 第六节，全部来自 agent-memory 的源码常量。
 */
internal object MemoryEdgeMath {

    /** 一端激活低于这条线就不参与连边：两个都「刚想起来」才算共激活。 */
    const val MIN_END_ACTIVATION = 0.2

    /** 两端激活的乘积阈值，低于它不成边。 */
    const val MIN_PAIR_PRODUCT = 0.3

    /** 单轮最多连多少对，防止一次大召回把边表刷爆。 */
    const val MAX_PAIRS = 60

    const val NEW_EDGE_WEIGHT = 0.1

    /** 赫布学习率：每次共激活往 1 涨一点，不是一次到位。 */
    const val HEBB_ETA = 0.02

    /** 每跳衰减，`0.55^hop`。2 跳时只剩 0.3 左右，再远就不该算了。 */
    const val GAMMA = 0.55

    /** 单节点赫布边上限：超过就按 [pruneScore] 剪最弱的。语义边与显式边不受这条限制。 */
    const val MAX_HEBBIAN_PER_NODE = 16

    /**
     * 本轮要连的对子：两端激活都 ≥ [MIN_END_ACTIVATION]、乘积 ≥ [MIN_PAIR_PRODUCT]，
     * 按乘积降序取前 [MAX_PAIRS] 对。
     *
     * 返回的每对保证 `first < second`——边表无向、单行，方向不同会重复建边。
     * 同分时按 id 排，保证同样的输入永远得到同样的顺序（否则写库顺序不稳定，
     * 超过 60 对时截断结果会随机抖动）。
     */
    fun pairsFor(activations: Map<String, Double>): List<Pair<String, String>> {
        val hot = activations.entries
            .filter { it.value >= MIN_END_ACTIVATION }
            .map { it.key to it.value }
        if (hot.size < 2) return emptyList()
        val pairs = mutableListOf<Triple<String, String, Double>>()
        for (i in hot.indices) {
            for (j in i + 1 until hot.size) {
                val product = hot[i].second * hot[j].second
                if (product < MIN_PAIR_PRODUCT) continue
                val left = hot[i].first
                val right = hot[j].first
                if (left == right) continue
                val a = if (left < right) left else right
                val b = if (left < right) right else left
                pairs += Triple(a, b, product)
            }
        }
        return pairs
            .sortedWith(
                compareByDescending<Triple<String, String, Double>> { it.third }
                    .thenBy { it.first }
                    .thenBy { it.second },
            )
            .take(MAX_PAIRS)
            .map { it.first to it.second }
    }

    /**
     * 赫布强化后的权重。
     *
     * 新边给 [NEW_EDGE_WEIGHT]（0.1），老边 `w += η × 乘积 × (1 − w)`，封顶 1.0。
     * `(1 − w)` 让边越强涨得越慢，避免反复共激活把边顶死在 1 上失去区分度。
     */
    fun nextWeight(
        existing: Double?,
        product: Double,
        eta: Double = HEBB_ETA,
        init: Double = NEW_EDGE_WEIGHT,
    ): Double = if (existing == null) {
        init
    } else {
        (existing + eta * product * (1.0 - existing)).coerceIn(0.0, 1.0)
    }

    /**
     * 剪枝排序分：`w × log2(1 + fireCount)`，越小越先被剪。
     *
     * 只看权重会误伤「弱但常走」的边：刚建立的边权重都从 0.1 起，但每轮都被一起
     * 想起来的那条显然更值钱。触发次数取对数（1 次算 1、3 次算 2、7 次算 3），
     * 让「经常一起出现」抵掉一部分权重差距，又不至于让一次狂刷顶掉一条强边。
     */
    fun pruneScore(w: Double, fireCount: Long): Double = w * log2(1.0 + fireCount)

    /**
     * 图臂的扩散分：`父分 × 边权 × γ^hop`。
     *
     * `hop` 从 1 开始算——第一跳就是 `× γ`，第二跳是 `× γ²`。
     */
    fun spreadScore(
        parentScore: Double,
        edgeWeight: Double,
        hop: Int,
        gamma: Double = GAMMA,
    ): Double = parentScore * edgeWeight * gamma.pow(hop)

    /**
     * 二元组 Jaccard 相似度，用于 MMR 去冗余。
     *
     * 只留字母数字与汉字（标点、空格全丢）：换行和标点不该让两条几乎相同的记忆
     * 看起来不一样。清理后不足两个字就没法比，此时只认「原文完全相同」。
     */
    fun bigramJaccard(a: String, b: String): Double {
        val left = bigrams(a)
        val right = bigrams(b)
        if (left.isEmpty() || right.isEmpty()) {
            return if (a.trim() == b.trim()) 1.0 else 0.0
        }
        val intersection = left.count { it in right }
        val union = left.size + right.size - intersection
        return if (union == 0) 0.0 else intersection.toDouble() / union
    }

    /**
     * 贪心 MMR：每轮选 `λ × 分 − (1 − λ) × 与已选的最大相似度` 最高的那个。
     *
     * 与已选项相似度超过 [threshold] 的直接跳过——那些是同一件事的两种说法，
     * 一起注入只会挤占预算。分数相同的按 id 排，保证结果稳定。
     */
    fun mmrSelect(
        candidates: List<Scored>,
        limit: Int,
        lambda: Double = 0.7,
        threshold: Double = 0.85,
    ): List<Scored> {
        if (limit <= 0) return emptyList()
        val remaining = candidates
            .sortedWith(compareByDescending<Scored> { it.score }.thenBy { it.id })
            .toMutableList()
        val selected = mutableListOf<Scored>()
        while (selected.size < limit && remaining.isNotEmpty()) {
            var bestIndex = -1
            var bestValue = Double.NEGATIVE_INFINITY
            remaining.forEachIndexed { index, candidate ->
                val maxSimilarity = selected.maxOfOrNull { bigramJaccard(it.text, candidate.text) } ?: 0.0
                if (maxSimilarity > threshold) return@forEachIndexed
                val value = lambda * candidate.score - (1.0 - lambda) * maxSimilarity
                if (value > bestValue) {
                    bestValue = value
                    bestIndex = index
                }
            }
            if (bestIndex < 0) break
            selected += remaining.removeAt(bestIndex)
        }
        return selected
    }

    private fun bigrams(text: String): Set<String> {
        val clean = text.filter { it.isLetterOrDigit() }
        if (clean.length < 2) return emptySet()
        return (0 until clean.length - 1).mapTo(HashSet()) { clean.substring(it, it + 2) }
    }
}
