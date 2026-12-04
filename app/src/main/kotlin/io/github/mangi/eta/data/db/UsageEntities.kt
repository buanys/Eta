package io.github.mangi.eta.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * 一次模型请求的用量记录。
 *
 * 与消息表分开存储：消息表既没有模型身份也没有稳定时间戳，
 * 而统计只需要固定宽度的数值列，不该扫含大文本的消息表。
 * `message_id + request_kind` 唯一：流式保存会反复重写同一条消息，
 * 冲突时忽略，保证每次请求只落一行。
 */
@Entity(
    tableName = "usage_events",
    indices = [
        Index("time_ms"),
        Index("model_id"),
        Index("conversation_id"),
        Index(value = ["message_id", "request_kind"], unique = true),
    ],
)
internal data class UsageEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "time_ms") val timeMs: Long,
    @ColumnInfo(name = "conversation_id") val conversationId: String,
    @ColumnInfo(name = "message_id") val messageId: String,
    @ColumnInfo(name = "provider_id") val providerId: String? = null,
    @ColumnInfo(name = "model_id") val modelId: String? = null,
    @ColumnInfo(name = "model_label") val modelLabel: String? = null,
    @ColumnInfo(name = "request_kind") val requestKind: String,
    @ColumnInfo(name = "input_tokens") val inputTokens: Int = 0,
    @ColumnInfo(name = "cached_tokens") val cachedTokens: Int = 0,
    @ColumnInfo(name = "cache_write_tokens") val cacheWriteTokens: Int = 0,
    @ColumnInfo(name = "output_tokens") val outputTokens: Int = 0,
    @ColumnInfo(name = "reasoning_tokens") val reasoningTokens: Int = 0,
    @ColumnInfo(name = "step_count") val stepCount: Int = 0,
    @ColumnInfo(name = "llm_ms") val llmMs: Long = 0,
)

internal data class DailyUsageRow(
    val day: String,
    val requests: Int,
    val tokens: Long,
)

internal data class UsageAggregateRow(
    val modelId: String? = null,
    val modelLabel: String? = null,
    val requestKind: String? = null,
    val requests: Int = 0,
    val inputTokens: Long = 0,
    val cachedTokens: Long = 0,
    val cacheWriteTokens: Long = 0,
    val outputTokens: Long = 0,
    val reasoningTokens: Long = 0,
    val llmMs: Long = 0,
)

@Dao
internal interface UsageEventDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnoringConflicts(events: List<UsageEventEntity>)

    @Query("SELECT COUNT(*) FROM usage_events")
    suspend fun count(): Int

    @Query("DELETE FROM usage_events WHERE time_ms < :cutoff")
    suspend fun deleteBefore(cutoff: Long)

    @Query("DELETE FROM usage_events")
    suspend fun deleteAll()

    @Query(
        "SELECT model_id AS modelId, model_label AS modelLabel, " +
            "COUNT(*) AS requests, " +
            "IFNULL(SUM(input_tokens), 0) AS inputTokens, " +
            "IFNULL(SUM(cached_tokens), 0) AS cachedTokens, " +
            "IFNULL(SUM(cache_write_tokens), 0) AS cacheWriteTokens, " +
            "IFNULL(SUM(output_tokens), 0) AS outputTokens, " +
            "IFNULL(SUM(reasoning_tokens), 0) AS reasoningTokens, " +
            "IFNULL(SUM(llm_ms), 0) AS llmMs " +
            "FROM usage_events WHERE time_ms >= :fromMs " +
            "GROUP BY model_id, model_label " +
            "ORDER BY SUM(input_tokens + output_tokens) DESC",
    )
    suspend fun sumByModel(fromMs: Long): List<UsageAggregateRow>

    @Query(
        "SELECT NULL AS modelId, NULL AS modelLabel, " +
            "request_kind AS requestKind, " +
            "COUNT(*) AS requests, " +
            "IFNULL(SUM(input_tokens), 0) AS inputTokens, " +
            "IFNULL(SUM(cached_tokens), 0) AS cachedTokens, " +
            "IFNULL(SUM(cache_write_tokens), 0) AS cacheWriteTokens, " +
            "IFNULL(SUM(output_tokens), 0) AS outputTokens, " +
            "IFNULL(SUM(reasoning_tokens), 0) AS reasoningTokens, " +
            "IFNULL(SUM(llm_ms), 0) AS llmMs " +
            "FROM usage_events WHERE time_ms >= :fromMs " +
            "GROUP BY request_kind " +
            "ORDER BY SUM(input_tokens + output_tokens) DESC",
    )
    suspend fun sumByKind(fromMs: Long): List<UsageAggregateRow>

    @Query(
        "SELECT NULL AS modelId, NULL AS modelLabel, NULL AS requestKind, " +
            "COUNT(*) AS requests, " +
            "IFNULL(SUM(input_tokens), 0) AS inputTokens, " +
            "IFNULL(SUM(cached_tokens), 0) AS cachedTokens, " +
            "IFNULL(SUM(cache_write_tokens), 0) AS cacheWriteTokens, " +
            "IFNULL(SUM(output_tokens), 0) AS outputTokens, " +
            "IFNULL(SUM(reasoning_tokens), 0) AS reasoningTokens, " +
            "IFNULL(SUM(llm_ms), 0) AS llmMs " +
            "FROM usage_events WHERE time_ms >= :fromMs",
    )
    suspend fun sumTotal(fromMs: Long): UsageAggregateRow

    @Query(
        "SELECT strftime('%Y-%m-%d', time_ms / 1000, 'unixepoch', 'localtime') AS day, " +
            "COUNT(*) AS requests, " +
            "IFNULL(SUM(input_tokens + output_tokens), 0) AS tokens " +
            "FROM usage_events WHERE time_ms >= :fromMs " +
            "GROUP BY day ORDER BY day",
    )
    suspend fun daily(fromMs: Long): List<DailyUsageRow>
}
