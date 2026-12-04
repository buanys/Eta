package io.github.mangi.eta.agent.memory

import io.github.mangi.eta.data.db.MemoryEntryEntity
import io.github.mangi.eta.data.model.MemoryKind
import io.github.mangi.eta.data.model.MemorySource
import io.github.mangi.eta.data.repository.FakeMemoryDao
import io.github.mangi.eta.data.repository.MemoryRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryInjectionBuilderTest {

    private fun entry(
        id: String,
        kind: MemoryKind,
        subject: String,
        content: String,
        confidence: Double = 0.9,
    ) = MemoryEntryEntity(
        id = id,
        scope = "main",
        kind = kind.wire,
        subject = subject,
        content = content,
        confidence = confidence,
        source = MemorySource.USER.wire,
        status = "active",
        validFrom = 1_000,
        createdAt = 1_000,
        updatedAt = 1_000,
    )

    private fun FakeMemoryDao.seed(vararg rows: MemoryEntryEntity) = runBlocking {
        rows.forEach { upsert(it) }
    }

    private fun build(dao: FakeMemoryDao, window: Int = 128_000): AgentMemoryContext = runBlocking {
        MemoryInjectionBuilder.build(MemoryRepository(dao, "main"), window)
    }

    @Test
    fun `entries are grouped by purpose`() {
        val dao = FakeMemoryDao()
        dao.seed(entry("1", MemoryKind.AUTHORIZATION, "app:微信", "可以代发消息，每天不超过 3 条"))
        dao.seed(entry("2", MemoryKind.CONSTRAINT, "topic:工作时间", "工作日九点到六点不打扰"))
        dao.seed(entry("3", MemoryKind.FACT, "user", "老大住在合川"))
        dao.seed(entry("4", MemoryKind.PREFERENCE, "person:张三", "张三喜欢喝美式"))
        dao.seed(entry("5", MemoryKind.FACT, "topic:缓存", "缓存策略已经改成分层"))

        val text = build(dao).coreContent
        assertTrue(text.indexOf("授权与约束") < text.indexOf("关于用户"))
        assertTrue(text.indexOf("关于用户") < text.indexOf("当前相关"))
        assertTrue(text.contains("每天不超过 3 条"))
        assertTrue(text.contains("老大住在合川"))
        assertTrue(text.contains("张三喜欢喝美式"))
        assertTrue(text.contains("缓存策略已经改成分层"))
    }

    @Test
    fun `taboo is filtered out of the prompt`() {
        val dao = FakeMemoryDao()
        dao.seed(entry("1", MemoryKind.TABOO, "topic:工作", "不要主动提工作"))
        dao.seed(entry("2", MemoryKind.FACT, "user", "老大住在合川"))

        val text = build(dao).coreContent
        assertFalse(text.contains("不要主动提工作"))
        assertTrue(text.contains("老大住在合川"))
    }

    @Test
    fun `inference is marked as provisional`() {
        val dao = FakeMemoryDao()
        dao.seed(
            entry("1", MemoryKind.INFERENCE, "user", "老大可能喜欢清淡口味", confidence = 0.4),
        )
        val text = build(dao).coreContent
        assertTrue(text.contains("（推断）"))
    }

    @Test
    fun `empty memory yields blank content so caller can fall back`() {
        val context = build(FakeMemoryDao())
        assertEquals("", context.coreContent)
    }

    @Test
    fun `budget truncates long memory and flags it`() {
        val dao = FakeMemoryDao()
        repeat(80) { index ->
            dao.seed(
                entry(
                    id = "e$index",
                    kind = MemoryKind.FACT,
                    subject = "user",
                    content = "第 $index 条：老大的一条很长的记忆内容，用来测试预算截断".padEnd(90, '。'),
                ),
            )
        }
        val context = build(dao, window = 8_000)
        assertTrue(context.coreTruncated)
        assertTrue(context.coreContent.length <= context.coreBudgetChars)
    }
}
