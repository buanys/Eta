package io.github.mangi.eta.agent.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 冲突判定：主体 + 谓词类 + 极性。宁可漏判，不可误判。 */
class MemoryConflictDetectorTest {

    @Test
    fun `opposite polarity on the same subject and predicate conflicts`() {
        val hit = MemoryConflictDetector.detect(
            new = "老大不喜欢美式",
            existing = listOf("a" to "老大喜欢美式"),
        )
        assertEquals("a", hit)
    }

    @Test
    fun `same polarity does not conflict`() {
        assertNull(
            MemoryConflictDetector.detect(
                new = "老大喜欢拿铁",
                existing = listOf("a" to "老大喜欢美式"),
            ),
        )
    }

    @Test
    fun `different subjects do not conflict`() {
        assertNull(
            MemoryConflictDetector.detect(
                new = "小梦不喜欢美式",
                existing = listOf("a" to "老大喜欢美式"),
            ),
        )
    }

    @Test
    fun `subject normalization ignores case spaces and punctuation`() {
        assertEquals(
            "laoda",
            MemoryConflictDetector.normalizeSubject("  Lao Da， "),
        )
        assertEquals(
            "老大",
            MemoryConflictDetector.normalizeSubject("老　大"),
        )
    }

    @Test
    fun `adverbs after the subject do not break matching`() {
        val hit = MemoryConflictDetector.detect(
            new = "老大很不喜欢美式",
            existing = listOf("a" to "老大喜欢美式"),
        )
        assertEquals("a", hit)
    }

    @Test
    fun `predicate lookup prefers the longer word`() {
        assertEquals(MemoryPredicate.USAGE, MemoryConflictDetector.predicateOf("把输入法改用 Gboard"))
        assertEquals(MemoryPredicate.USAGE, MemoryConflictDetector.predicateOf("用 Termux 写代码"))
    }

    @Test
    fun `unknown predicates never conflict`() {
        assertNull(
            MemoryConflictDetector.detect(
                new = "今天天气不错",
                existing = listOf("a" to "今天天气不好"),
            ),
        )
    }

    @Test
    fun `stopword lookalikes are not treated as predicates`() {
        // 「现在」里的「在」不是地点谓词
        assertEquals(MemoryPredicate.PREFERENCE, MemoryConflictDetector.predicateOf("我现在喜欢下雨天"))
    }

    @Test
    fun `negation after the predicate does not flip polarity`() {
        // 后半句的「不」说的是拿铁，不是美式
        val hit = MemoryConflictDetector.detect(
            new = "老大喜欢美式，不喝拿铁",
            existing = listOf("a" to "老大喜欢美式"),
        )
        assertNull(hit)
    }

    @Test
    fun `location change with opposite usage is detected`() {
        val hit = MemoryConflictDetector.detect(
            new = "老大不在成都了",
            existing = listOf("a" to "老大在成都"),
        )
        assertEquals("a", hit)
    }
}
