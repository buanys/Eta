package io.github.mangi.eta.agent.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 联想边的算术。
 *
 * 纯 JVM：这台机器上 Robolectric 起不来，`memory.db` 的迁移与查询测不了，
 * 所以「公式对不对」只能靠这里守住。每个用例对应模型文档第六节的一个常量。
 */
class MemoryEdgeMathTest {

    // ---- pairsFor ----

    @Test
    fun `a pair needs both ends activated and a product above the threshold`() {
        val pairs = MemoryEdgeMath.pairsFor(
            mapOf(
                "a" to 0.9,
                "b" to 0.5, // 0.9 × 0.5 = 0.45，成边
                "c" to 0.2, // 0.9 × 0.2 = 0.18，乘积不够
                "d" to 0.1, // 一端就低于 0.2，不参与
            ),
        )
        assertEquals(listOf("a" to "b"), pairs)
    }

    @Test
    fun `the product threshold is thirty hundredths`() {
        // 0.75 × 0.4 = 0.3 正好压线，要算成边；0.7 × 0.4 = 0.28 不算。
        assertTrue(MemoryEdgeMath.pairsFor(mapOf("a" to 0.75, "b" to 0.4)).isNotEmpty())
        assertTrue(MemoryEdgeMath.pairsFor(mapOf("a" to 0.7, "b" to 0.4)).isEmpty())
    }

    @Test
    fun `pairs are ordered strongest first and always a before b`() {
        val pairs = MemoryEdgeMath.pairsFor(mapOf("z" to 0.9, "y" to 0.9, "x" to 0.4))
        // 0.9 × 0.9 最强，但两端要按字典序写成 a < b
        assertEquals("y" to "z", pairs.first())
        pairs.forEach { (a, b) ->
            assertTrue("$a 应排在 $b 前面", a < b)
        }
    }

    @Test
    fun `one round keeps at most sixty pairs`() {
        // 12 条全激活 → C(12,2) = 66 对，必须截到 60。
        val activations = (0 until 12).associate { index ->
            "n${index.toString().padStart(2, '0')}" to 1.0 - index * 0.02
        }
        val pairs = MemoryEdgeMath.pairsFor(activations)
        assertEquals(MemoryEdgeMath.MAX_PAIRS, pairs.size)
        // 最强的两端一定在里面：n00 与 n01
        assertTrue(pairs.contains("n00" to "n01"))
    }

    @Test
    fun `fewer than two active entries make no pair`() {
        assertTrue(MemoryEdgeMath.pairsFor(emptyMap()).isEmpty())
        assertTrue(MemoryEdgeMath.pairsFor(mapOf("a" to 1.0)).isEmpty())
    }

    // ---- nextWeight ----

    @Test
    fun `a new edge starts at one tenth`() {
        assertEquals(0.1, MemoryEdgeMath.nextWeight(null, product = 1.0), 1e-9)
    }

    @Test
    fun `reinforcement grows toward one but never past it`() {
        // 0.5 + 0.02 × 1.0 × (1 − 0.5) = 0.51
        assertEquals(0.51, MemoryEdgeMath.nextWeight(0.5, product = 1.0), 1e-9)
        // 已经到顶就停在 1.0
        assertEquals(1.0, MemoryEdgeMath.nextWeight(1.0, product = 1.0), 1e-9)
        // 连续强化不会越界
        var w = 0.1
        repeat(500) { w = MemoryEdgeMath.nextWeight(w, product = 1.0) }
        assertTrue(w <= 1.0)
        assertTrue(w > 0.99)
    }

    @Test
    fun `weaker coactivation grows an edge more slowly`() {
        val strong = MemoryEdgeMath.nextWeight(0.5, product = 1.0)
        val weak = MemoryEdgeMath.nextWeight(0.5, product = 0.3)
        assertTrue(strong > weak)
    }

    // ---- spreadScore ----

    @Test
    fun `spread decays by gamma per hop`() {
        assertEquals(0.55, MemoryEdgeMath.spreadScore(1.0, 1.0, hop = 1), 1e-9)
        assertEquals(0.55 * 0.55, MemoryEdgeMath.spreadScore(1.0, 1.0, hop = 2), 1e-9)
        // 父分与边权都是乘数
        assertEquals(
            0.5 * 0.8 * 0.55 * 0.55,
            MemoryEdgeMath.spreadScore(0.5, 0.8, hop = 2),
            1e-9,
        )
    }

    @Test
    fun `each hop scores lower than the last`() {
        val one = MemoryEdgeMath.spreadScore(1.0, 0.9, hop = 1)
        val two = MemoryEdgeMath.spreadScore(1.0, 0.9, hop = 2)
        assertTrue(two < one)
    }

    // ---- bigramJaccard ----

    @Test
    fun `identical chinese text scores one`() {
        assertEquals(1.0, MemoryEdgeMath.bigramJaccard("老大住在合川", "老大住在合川"), 1e-9)
    }

    @Test
    fun `punctuation and spaces do not make two texts different`() {
        assertEquals(
            1.0,
            MemoryEdgeMath.bigramJaccard("老大住在合川。", "老大，住在 合川"),
            1e-9,
        )
    }

    @Test
    fun `unrelated text scores zero`() {
        assertEquals(0.0, MemoryEdgeMath.bigramJaccard("老大住在合川", "张三喜欢美式"), 1e-9)
    }

    @Test
    fun `partial overlap is between zero and one`() {
        // 老大住在合川 / 老大住在成都 → 交 3、并 7
        val similarity = MemoryEdgeMath.bigramJaccard("老大住在合川", "老大住在成都")
        assertTrue(similarity > 0.0)
        assertTrue(similarity < 0.5)
    }

    @Test
    fun `text shorter than two characters only matches itself`() {
        assertEquals(1.0, MemoryEdgeMath.bigramJaccard("", ""), 1e-9)
        assertEquals(0.0, MemoryEdgeMath.bigramJaccard("a", "b"), 1e-9)
        // 单字对单字：清理后不足两个字，按原文比
        assertEquals(0.0, MemoryEdgeMath.bigramJaccard("好", "行"), 1e-9)
    }

    // ---- mmrSelect ----

    @Test
    fun `mmr drops a near duplicate and keeps the high scorer`() {
        val selected = MemoryEdgeMath.mmrSelect(
            listOf(
                Scored("a", "缓存策略分三层", 0.9),
                // 只多一个字，Jaccard 0.857 > 0.85，属于同一件事的两种说法
                Scored("b", "缓存策略分三层了", 0.88),
                Scored("c", "张三喜欢美式咖啡", 0.5),
            ),
            limit = 3,
        )
        assertEquals(listOf("a", "c"), selected.map { it.id })
    }

    @Test
    fun `mmr keeps unrelated entries even when they score lower`() {
        val selected = MemoryEdgeMath.mmrSelect(
            listOf(
                Scored("a", "缓存策略分三层", 0.9),
                Scored("b", "张三喜欢美式咖啡", 0.4),
            ),
            limit = 2,
        )
        assertEquals(listOf("a", "b"), selected.map { it.id })
    }

    @Test
    fun `mmr honours the limit and always takes the top scorer first`() {
        val selected = MemoryEdgeMath.mmrSelect(
            listOf(
                Scored("low", "第一条内容", 0.3),
                Scored("top", "第二条内容", 0.95),
                Scored("mid", "第三条内容", 0.6),
            ),
            limit = 2,
        )
        assertEquals(2, selected.size)
        assertEquals("top", selected.first().id)
    }

    @Test
    fun `mmr returns nothing for an empty candidate list`() {
        assertTrue(MemoryEdgeMath.mmrSelect(emptyList(), limit = 5).isEmpty())
        assertFalse(MemoryEdgeMath.mmrSelect(listOf(Scored("a", "内容", 0.5)), limit = 0).isNotEmpty())
    }
}
