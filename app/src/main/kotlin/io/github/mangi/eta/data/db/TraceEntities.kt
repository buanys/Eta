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
 * 一个执行阶段的落库形态。
 *
 * 开始与结束各写一次，同一个 spanId 覆盖：
 * 如果只留下 status=running 的记录，说明这个阶段开始后没有闭合，
 * 轨迹页据此标断口。
 */
@Entity(
    tableName = "trace_spans",
    indices = [
        Index("trace_id"),
        Index("started_at_ms"),
        Index("feature"),
    ],
)
internal data class TraceSpanEntity(
    @PrimaryKey @ColumnInfo(name = "span_id") val spanId: String,
    @ColumnInfo(name = "trace_id") val traceId: String,
    @ColumnInfo(name = "parent_span_id") val parentSpanId: String?,
    @ColumnInfo(name = "name") val name: String,
    @ColumnInfo(name = "feature") val feature: String,
    @ColumnInfo(name = "started_at_ms") val startedAtMs: Long,
    @ColumnInfo(name = "ended_at_ms") val endedAtMs: Long?,
    @ColumnInfo(name = "status") val status: String,
    @ColumnInfo(name = "attributes_json") val attributesJson: String,
)

/**
 * 首次完整跑通时学到的那条阶段序列，之后用来对比。
 * 不需要人工声明期望路径。
 */
@Entity(tableName = "trace_golden_paths")
internal data class TraceGoldenPathEntity(
    @PrimaryKey @ColumnInfo(name = "feature") val feature: String,
    @ColumnInfo(name = "span_names_json") val spanNamesJson: String,
    @ColumnInfo(name = "updated_at_ms") val updatedAtMs: Long,
)

internal data class TraceHeadRow(
    val traceId: String,
    val feature: String,
    val startedAtMs: Long,
    val durationMs: Long,
    val spanCount: Int,
    val runningCount: Int,
    val errorCount: Int,
)

@Dao
internal interface TraceDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSpan(span: TraceSpanEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSpans(spans: List<TraceSpanEntity>)

    @Query("SELECT * FROM trace_spans WHERE trace_id = :traceId ORDER BY started_at_ms ASC")
    suspend fun spansByTrace(traceId: String): List<TraceSpanEntity>

    @Query(
        "SELECT trace_id AS traceId, feature, MIN(started_at_ms) AS startedAtMs, " +
            "MAX(IFNULL(ended_at_ms, started_at_ms)) - MIN(started_at_ms) AS durationMs, " +
            "COUNT(*) AS spanCount, " +
            "IFNULL(SUM(CASE WHEN status = 'running' THEN 1 ELSE 0 END), 0) AS runningCount, " +
            "IFNULL(SUM(CASE WHEN status = 'error' THEN 1 ELSE 0 END), 0) AS errorCount " +
            "FROM trace_spans GROUP BY trace_id " +
            // 孤立节点（持久化、组装上下文等）没有运行上下文时也各占一个 traceId，
            // 不过滤的话列表会被"一阶段"的碎片刷满。保留真正的运行入口、Hook 通道，
            // 以及任何至少有两个阶段的 trace。
            "HAVING COUNT(*) > 1 " +
            "OR MAX(CASE WHEN name IN ('run.execute', 'ui.send', 'ipc.request', 'runtime.admit') " +
            "THEN 1 ELSE 0 END) = 1 " +
            "OR MAX(CASE WHEN name LIKE 'hook.%' THEN 1 ELSE 0 END) = 1 " +
            "ORDER BY startedAtMs DESC LIMIT :limit",
    )
    suspend fun recentTraceHeads(limit: Int): List<TraceHeadRow>

    /** 启动时把长时间停在 running 的记录收成断口，避免永远显示"运行中"。 */
    @Query(
        "SELECT * FROM trace_spans WHERE status = 'running' AND started_at_ms < :cutoff " +
            "ORDER BY started_at_ms ASC LIMIT 100",
    )
    suspend fun staleRunningSpans(cutoff: Long): List<TraceSpanEntity>

    @Query("DELETE FROM trace_spans WHERE started_at_ms < :cutoff")
    suspend fun deleteBefore(cutoff: Long)

    @Query("DELETE FROM trace_spans")
    suspend fun deleteAll()

    @Query("SELECT * FROM trace_golden_paths WHERE feature = :feature")
    suspend fun goldenPath(feature: String): TraceGoldenPathEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGoldenPath(path: TraceGoldenPathEntity)

    @Query("DELETE FROM trace_golden_paths WHERE feature = :feature")
    suspend fun deleteGoldenPath(feature: String)
}
