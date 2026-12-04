package io.github.mangi.eta.data.repository

import android.content.Context
import androidx.room.Room
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.db.UsageEventEntity
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class UsageStatsRepositoryTest {
    private lateinit var database: EtaDatabase
    private lateinit var repository: UsageStatsRepository

    @Before
    fun setUp() {
        val context: Context = RuntimeEnvironment.getApplication()
        database = Room.inMemoryDatabaseBuilder(context, EtaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = UsageStatsRepository(context, database)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `aggregates by model and request kind`() = runBlocking {
        val now = System.currentTimeMillis()
        database.usageEventDao().insertIgnoringConflicts(
            listOf(
                event(now, "gpt-4o", "GPT-4o", "chat", input = 1000, cached = 600, output = 500),
                event(now, "gpt-4o", "GPT-4o", "chat", input = 500, cached = 300, output = 200),
                event(now, "deepseek", "DeepSeek", "compaction", input = 200, cached = 0, output = 100),
            ),
        )

        val report = repository.report(UsageTimeRange.SEVEN_DAYS, now = now)

        assertEquals(3, report.total.requests)
        assertEquals(1700, report.total.inputTokens.toInt())
        assertEquals(900, report.total.cachedTokens.toInt())
        assertEquals(800, report.total.outputTokens.toInt())
        assertEquals(2, report.byModel.size)
        assertEquals("GPT-4o", report.byModel.first().label)
        assertEquals(2, report.byKind.first { it.kind == "chat" }.summary.requests)
        assertEquals(1, report.byKind.first { it.kind == "compaction" }.summary.requests)
    }

    @Test
    fun `duplicate message id is ignored`() = runBlocking {
        val now = System.currentTimeMillis()
        val event = event(now, "gpt-4o", "GPT-4o", "chat", input = 1000, cached = 0, output = 100)
        val dao = database.usageEventDao()
        dao.insertIgnoringConflicts(listOf(event))
        dao.insertIgnoringConflicts(listOf(event))

        val report = repository.report(UsageTimeRange.ALL, now = now)

        assertEquals(1, report.total.requests)
        assertEquals(1000, report.total.inputTokens.toInt())
    }

    @Test
    fun `range excludes older events`() = runBlocking {
        val now = System.currentTimeMillis()
        database.usageEventDao().insertIgnoringConflicts(
            listOf(
                event(now, "gpt-4o", "GPT-4o", "chat", input = 100, cached = 0, output = 10),
                event(
                    now - TimeUnit.DAYS.toMillis(10),
                    "gpt-4o",
                    "GPT-4o",
                    "chat",
                    input = 900,
                    cached = 0,
                    output = 90,
                ),
            ),
        )

        val today = repository.report(UsageTimeRange.TODAY, now = now)
        val all = repository.report(UsageTimeRange.ALL, now = now)

        assertEquals(100, today.total.inputTokens.toInt())
        assertEquals(1000, all.total.inputTokens.toInt())
    }

    @Test
    fun `cache hit rate is null without input tokens`() = runBlocking {
        val now = System.currentTimeMillis()
        database.usageEventDao().insertIgnoringConflicts(
            listOf(event(now, null, null, "chat", input = 0, cached = 0, output = 10)),
        )

        val report = repository.report(UsageTimeRange.TODAY, now = now)

        assertNull(report.total.cacheHitRate)
        assertEquals("unknown", report.byModel.single().label)
    }

    private fun event(
        timeMs: Long,
        modelId: String?,
        label: String?,
        kind: String,
        input: Int,
        cached: Int,
        output: Int,
    ) = UsageEventEntity(
        timeMs = timeMs,
        conversationId = "conversation",
        messageId = "message-$timeMs-$kind-$modelId-$input",
        modelId = modelId,
        modelLabel = label,
        requestKind = kind,
        inputTokens = input,
        cachedTokens = cached,
        outputTokens = output,
    )
}
