package io.github.mangi.eta.agent.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryMigrationTest {

    @Test
    fun `only bullet lines become entries`() {
        val markdown = """
            # 核心记忆

            ## 用户称呼

            - 姓名：不黯
            - 日常称呼：老大（用户明确要求以后这样称他）

            一些说明文字，不是条目。
        """.trimIndent()

        val entries = MemoryMigration.parseEntries(markdown)
        assertEquals(
            listOf("姓名：不黯", "日常称呼：老大（用户明确要求以后这样称他）"),
            entries,
        )
    }

    @Test
    fun `blank and heading lines are ignored`() {
        val entries = MemoryMigration.parseEntries("# 标题\n\n## 章节\n- \n- 有效条目")
        assertEquals(listOf("有效条目"), entries)
    }

    @Test
    fun `empty document yields nothing`() {
        assertTrue(MemoryMigration.parseEntries("").isEmpty())
        assertTrue(MemoryMigration.parseEntries("# 只有标题").isEmpty())
    }
}
