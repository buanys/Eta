package io.github.mangi.eta.agent.memory

import io.github.mangi.eta.data.db.MemoryEntryEntity
import io.github.mangi.eta.data.model.MemoryEntry
import io.github.mangi.eta.data.model.MemoryKind
import io.github.mangi.eta.data.model.MemorySource
import io.github.mangi.eta.data.repository.FakeMemoryDao
import io.github.mangi.eta.data.repository.MemoryRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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

    private fun buildInjection(
        dao: FakeMemoryDao,
        window: Int = 128_000,
        query: String? = null,
    ): MemoryInjection = runBlocking {
        MemoryInjectionBuilder.build(MemoryRepository(dao, "main"), window, query)
    }

    private fun build(dao: FakeMemoryDao, window: Int = 128_000): AgentMemoryContext =
        buildInjection(dao, window).context

    /** 系统提示里的规矩 + 跟随用户消息的补丁，合起来才是模型看到的全部。 */
    private fun MemoryInjection.allText(): String =
        listOf(context.coreContent, runtime).filter { it.isNotBlank() }.joinToString("\n")

    @Test
    fun `rules go to the system prompt and the rest rides with the user message`() {
        val dao = FakeMemoryDao()
        dao.seed(entry("1", MemoryKind.AUTHORIZATION, "app:微信", "可以代发消息，每天不超过 3 条"))
        dao.seed(entry("2", MemoryKind.CONSTRAINT, "topic:工作时间", "工作日九点到六点不打扰"))
        dao.seed(entry("3", MemoryKind.FACT, "user", "老大住在合川"))
        dao.seed(entry("4", MemoryKind.PREFERENCE, "person:张三", "张三喜欢喝美式"))
        dao.seed(entry("5", MemoryKind.FACT, "topic:缓存", "缓存策略已经改成分层"))

        val injection = buildInjection(dao, query = "缓存")
        val rules = injection.context.coreContent
        val runtime = injection.runtime

        // 规矩段是缓存前缀的一部分，只能有规矩
        assertTrue(rules.contains("每天不超过 3 条"))
        assertTrue(rules.contains("工作日九点到六点不打扰"))
        assertFalse(rules.contains("老大住在合川"))

        // 画像与召回跟随用户消息
        assertTrue(runtime.contains("老大住在合川"))
        assertTrue(runtime.contains("张三喜欢喝美式"))
        assertTrue(runtime.contains("缓存策略已经改成分层"))
        assertTrue(runtime.indexOf("老大住在合川") < runtime.indexOf("缓存策略已经改成分层"))
    }

    @Test
    fun `rules block is byte stable across different questions`() {
        val dao = FakeMemoryDao()
        dao.seed(entry("1", MemoryKind.CONSTRAINT, "topic:工作时间", "工作日九点到六点不打扰"))
        dao.seed(entry("2", MemoryKind.AUTHORIZATION, "app:日历", "可以代为创建日程"))
        dao.seed(entry("3", MemoryKind.FACT, "topic:缓存", "缓存策略分三层"))

        val first = buildInjection(dao, query = "缓存怎么做的")
        val second = buildInjection(dao, query = "帮我建个日程")
        // 问法不同，规则段必须逐字节相同，否则前缀缓存每轮作废
        assertEquals(first.context.coreContent, second.context.coreContent)
        // 而随消息走的补丁本来就该不同
        assertNotEquals(first.runtime, second.runtime)
    }

    @Test
    fun `taboo is filtered out of the prompt`() {
        val dao = FakeMemoryDao()
        dao.seed(entry("1", MemoryKind.TABOO, "topic:工作", "不要主动提工作"))
        dao.seed(entry("2", MemoryKind.FACT, "user", "老大住在合川"))

        val text = buildInjection(dao).allText()
        assertFalse(text.contains("不要主动提工作"))
        assertTrue(text.contains("老大住在合川"))
    }

    @Test
    fun `inference is marked as provisional`() {
        val dao = FakeMemoryDao()
        dao.seed(
            entry("1", MemoryKind.INFERENCE, "user", "老大可能喜欢清淡口味", confidence = 0.4),
        )
        // 推断不进画像段，只在被召回时出现——它本来就不该当背景事实。
        dao.searchResult = dao.entries.values.toList()
        val text = buildInjection(dao, query = "口味").allText()
        assertTrue(text.contains("（推断）"))
    }

    @Test
    fun `empty memory yields blank content so caller can fall back`() {
        val context = build(FakeMemoryDao())
        assertEquals("", context.coreContent)
    }

    @Test
    fun `budget truncates long rules and flags it`() {
        val dao = FakeMemoryDao()
        repeat(80) { index ->
            dao.seed(
                entry(
                    id = "e$index",
                    // 规矩不封顶，才能把预算顶穿；画像段有 12 条上限。
                    kind = MemoryKind.CONSTRAINT,
                    subject = "topic:规则$index",
                    content = "第 $index 条：一条很长的约束内容，用来测试预算截断".padEnd(90, '。'),
                ),
            )
        }
        val context = build(dao, window = 8_000)
        assertTrue(context.coreTruncated)
        assertTrue(context.coreContent.length <= context.coreBudgetChars)
    }

    @Test
    fun `subject mentioned in the query is recalled as relevant`() {
        val dao = FakeMemoryDao()
        dao.seed(entry("1", MemoryKind.FACT, "app:微信", "微信里不要发长语音"))
        // app 主题只在被提及时召回
        assertFalse(buildInjection(dao).runtime.contains("不要发长语音"))

        val withQuery = buildInjection(dao, query = "帮我在微信里回一下")
        assertTrue(withQuery.runtime.contains("不要发长语音"))
    }

    @Test
    fun `full text recall pulls entries the subject match misses`() {
        val dao = FakeMemoryDao()
        dao.seed(entry("1", MemoryKind.FACT, "topic:缓存", "缓存策略分三层"))
        dao.searchResult = dao.entries.values.toList()

        val injection = buildInjection(dao, query = "我们上次说的缓存")
        assertTrue(injection.runtime.contains("缓存策略分三层"))
        assertTrue(injection.items.any { it.id == "1" })
    }

    @Test
    fun `user stated facts outrank model inferences`() {
        val now = 1_000_000L
        fun domain(id: String, kind: MemoryKind, source: MemorySource, confidence: Double) =
            MemoryEntry(
                id = id,
                scope = "main",
                kind = kind,
                subject = "user",
                content = "x",
                payloadJson = "{}",
                confidence = confidence,
                source = source,
                evidenceId = null,
                status = "active",
                validFrom = 1_000,
                validTo = null,
                supersededBy = null,
                revision = 0,
                createdAt = 1_000,
                updatedAt = 1_000,
                lastHitAt = null,
                hitCount = 0,
            )
        val user = domain("1", MemoryKind.FACT, MemorySource.USER, 0.9)
        val model = domain("2", MemoryKind.INFERENCE, MemorySource.MODEL, 0.4)
        assertTrue(MemoryInjectionBuilder.score(user, now) > MemoryInjectionBuilder.score(model, now))
    }

    @Test
    fun `taboo blocks related entries from being injected`() {
        val dao = FakeMemoryDao()
        dao.seed(entry("1", MemoryKind.TABOO, "topic:工作", "不要主动提工作"))
        dao.seed(entry("2", MemoryKind.FACT, "user", "老大最近工作压力很大"))
        dao.seed(entry("3", MemoryKind.FACT, "user", "老大住在合川"))

        val text = buildInjection(dao).allText()
        assertFalse("老大最近工作压力很大" in text)
        assertTrue(text.contains("老大住在合川"))
    }

    @Test
    fun `expired entries are not injected`() {
        val dao = FakeMemoryDao()
        dao.seed(
            entry("1", MemoryKind.FACT, "user", "下周三下午三点开会")
                .copy(expiresAt = 1_000L),
        )
        assertFalse(buildInjection(dao).allText().contains("开会"))
    }

    @Test
    fun `faded low-importance inference is not injected but still searchable`() = runBlocking {
        val dao = FakeMemoryDao()
        dao.seed(
            entry("1", MemoryKind.INFERENCE, "user", "老大可能喜欢清淡口味", confidence = 0.4)
                .copy(importance = 0.4),
        )
        dao.searchResult = dao.entries.values.toList()
        assertFalse(buildInjection(dao, query = "口味").allText().contains("清淡"))
        assertTrue(MemoryRepository(dao, "main").search("口味").isNotEmpty())
    }

    @Test
    fun `rules never fade`() {
        val dao = FakeMemoryDao()
        dao.seed(
            entry("1", MemoryKind.AUTHORIZATION, "app:微信", "可以代发消息")
                .copy(createdAt = 1L, updatedAt = 1L, lastHitAt = null),
        )
        assertTrue(build(dao).coreContent.contains("可以代发消息"))
    }
}
