package io.github.mangi.eta.data.repository

import android.content.Context
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.db.UsageAggregateRow
import java.util.Calendar
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/** 用量统计的时间窗口。 */
enum class UsageTimeRange {
    TODAY,
    SEVEN_DAYS,
    THIRTY_DAYS,
    ALL,
}

/** 一组用量指标的聚合值。命中率只对输入 token 有意义。 */
data class UsageSummary(
    val requests: Int = 0,
    val inputTokens: Long = 0,
    val cachedTokens: Long = 0,
    val cacheWriteTokens: Long = 0,
    val outputTokens: Long = 0,
    val reasoningTokens: Long = 0,
    val llmMs: Long = 0,
) {
    val cacheHitRate: Float?
        get() = if (inputTokens > 0) cachedTokens.toFloat() / inputTokens else null

    internal companion object {
        fun from(row: UsageAggregateRow?): UsageSummary = UsageSummary(
            requests = row?.requests ?: 0,
            inputTokens = row?.inputTokens ?: 0,
            cachedTokens = row?.cachedTokens ?: 0,
            cacheWriteTokens = row?.cacheWriteTokens ?: 0,
            outputTokens = row?.outputTokens ?: 0,
            reasoningTokens = row?.reasoningTokens ?: 0,
            llmMs = row?.llmMs ?: 0,
        )
    }
}

data class UsageByModel(
    val modelId: String?,
    val label: String,
    val summary: UsageSummary,
)

data class UsageByKind(
    val kind: String,
    val summary: UsageSummary,
)

data class UsageReport(
    val range: UsageTimeRange,
    val total: UsageSummary = UsageSummary(),
    val byModel: List<UsageByModel> = emptyList(),
    val byKind: List<UsageByKind> = emptyList(),
)

/**
 * 用量统计的查询边界。写入不在这里：落库与消息同事务，由 [AgentConversationStore] 完成，
 * 这里只负责读与清理。
 */
data class DailyUsage(
    val date: LocalDate,
    val requests: Int,
    val tokens: Long,
)

internal class UsageStatsRepository(
    context: Context,
    private val database: EtaDatabase = EtaDatabase.get(context.applicationContext),
) {

    suspend fun report(
        range: UsageTimeRange,
        now: Long = System.currentTimeMillis(),
    ): UsageReport {
        val dao = database.usageEventDao()
        val fromMs = range.startMs(now)
        return UsageReport(
            range = range,
            total = UsageSummary.from(dao.sumTotal(fromMs)),
            byModel = dao.sumByModel(fromMs).map { row ->
                UsageByModel(
                    modelId = row.modelId,
                    label = row.modelLabel?.takeIf { it.isNotBlank() }
                        ?: row.modelId
                        ?: UNKNOWN_MODEL_LABEL,
                    summary = UsageSummary.from(row),
                )
            },
            byKind = dao.sumByKind(fromMs).map { row ->
                UsageByKind(
                    kind = row.requestKind.orEmpty(),
                    summary = UsageSummary.from(row),
                )
            },
        )
    }

    /**
     * 最近 [days] 天（含今天）的逐日用量。缺失日期补零，
     * 保证热力图不会因为空白日而错位。
     */
    suspend fun daily(days: Int = 140): List<DailyUsage> {
        val today = LocalDate.now()
        val start = today.minusDays((days - 1).toLong())
            .atStartOfDay(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()
        val rows = database.usageEventDao().daily(start).associateBy { it.day }
        return (0 until days).map { offset ->
            val date = today.minusDays((days - 1 - offset).toLong())
            val row = rows[date.toString()]
            DailyUsage(date = date, requests = row?.requests ?: 0, tokens = row?.tokens ?: 0)
        }
    }

    suspend fun count(): Int = database.usageEventDao().count()

    suspend fun clearAll() {
        database.usageEventDao().deleteAll()
    }

    /** 保留最近 [retentionDays] 天，写入后低频调用即可。 */
    suspend fun prune(now: Long = System.currentTimeMillis(), retentionDays: Long = 365) {
        val cutoff = now - TimeUnit.DAYS.toMillis(retentionDays)
        database.usageEventDao().deleteBefore(cutoff)
    }

    private fun UsageTimeRange.startMs(now: Long): Long = when (this) {
        UsageTimeRange.TODAY -> startOfDay(now)
        UsageTimeRange.SEVEN_DAYS -> now - TimeUnit.DAYS.toMillis(7)
        UsageTimeRange.THIRTY_DAYS -> now - TimeUnit.DAYS.toMillis(30)
        UsageTimeRange.ALL -> 0L
    }

    private fun startOfDay(now: Long): Long = Calendar.getInstance().apply {
        timeInMillis = now
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private companion object {
        const val UNKNOWN_MODEL_LABEL = "unknown"
    }
}
