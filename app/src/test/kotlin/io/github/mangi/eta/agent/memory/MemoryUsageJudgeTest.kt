package io.github.mangi.eta.agent.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryUsageJudgeTest {

    private fun item(id: String, content: String) = MemoryInjectionItem(id, content)

    @Test
    fun `reply that repeats the entry counts as used`() {
        val items = listOf(item("1", "老大住在合川"))
        // 复述主要成分，而不是只带到一两个词——只带到「合川」不算用到了这条记忆
        assertTrue(MemoryUsageJudge.usedIds(items, "你住在合川，我记着的。").contains("1"))
    }

    @Test
    fun `reply that never mentions the entry does not count`() {
        val items = listOf(item("1", "老大住在合川"))
        assertTrue(MemoryUsageJudge.usedIds(items, "今天天气不错，出去走走？").isEmpty())
    }

    @Test
    fun `partial mention below the threshold does not count`() {
        val items = listOf(item("1", "工作日九点到六点不要打扰"))
        val ids = MemoryUsageJudge.usedIds(items, "现在是九点，我在忙。")
        assertTrue(ids.isEmpty())
    }

    @Test
    fun `punctuation and spacing do not affect the match`() {
        val items = listOf(item("1", "老大喜欢喝美式咖啡"))
        assertTrue(MemoryUsageJudge.usedIds(items, "记得你爱喝美式咖啡。").contains("1"))
    }

    @Test
    fun `empty reply uses nothing`() {
        val items = listOf(item("1", "老大住在合川"))
        assertTrue(MemoryUsageJudge.usedIds(items, "").isEmpty())
    }

    @Test
    fun `coverage is bounded to zero and one`() {
        val full = MemoryUsageJudge.coverage("老大住在合川", "老大住在合川")
        assertEquals(1.0, full, 0.0001)
        val none = MemoryUsageJudge.coverage("老大住在合川", "随便聊聊")
        assertEquals(0.0, none, 0.0001)
        assertFalse(none > 0.0)
    }
}
