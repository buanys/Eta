package io.github.mangi.eta.data.trace

import io.github.mangi.eta.core.trace.TraceFeature
import io.github.mangi.eta.core.trace.TraceStatus
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.db.TraceGoldenPathEntity
import io.github.mangi.eta.data.db.TraceSpanEntity
import java.util.concurrent.TimeUnit
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal val TracePathJson = Json { encodeDefaults = false }

data class TraceNode(
    val spanId: String,
    val parentSpanId: String?,
    val name: String,
    val status: TraceStatus,
    val startedAtMs: Long,
    val durationMs: Long?,
    val attributes: Map<String, String>,
    val children: List<TraceNode>,
)

data class TraceTree(
    val traceId: String,
    val feature: String,
    val startedAtMs: Long,
    val totalMs: Long,
    val roots: List<TraceNode>,
    val hasBreak: Boolean,
    val hasError: Boolean,
)

data class TraceSummary(
    val traceId: String,
    val feature: String,
    val startedAtMs: Long,
    val durationMs: Long,
    val spanCount: Int,
    val hasBreak: Boolean,
    val hasError: Boolean,
)

/** 实际路径与黄金路径的差异。missing 为空且 extra 为空才算"按设计跑完"。 */
data class TracePathDiff(
    val expected: List<String>,
    val actual: List<String>,
    val missing: List<String>,
    val extra: List<String>,
) {
    val matchesGolden: Boolean get() = missing.isEmpty() && extra.isEmpty()
}

/**
 * 轨迹读取与黄金路径学习。
 *
 * 写入不在这里：由 [RoomTraceSink] 完成。这里只负责读、对比、清理。
 * 黄金路径不需要人工声明，第一次完整跑通时自动学会。
 */
internal class TraceRepository(
    private val database: EtaDatabase,
) {
    private val dao
        get() = database.traceDao()

    suspend fun recent(limit: Int = 50): List<TraceSummary> = dao.recentTraceHeads(limit).map { head ->
        TraceSummary(
            traceId = head.traceId,
            feature = head.feature,
            startedAtMs = head.startedAtMs,
            durationMs = head.durationMs,
            spanCount = head.spanCount,
            hasBreak = head.runningCount > 0,
            hasError = head.errorCount > 0,
        )
    }

    suspend fun tree(traceId: String): TraceTree? {
        val rows = dao.spansByTrace(traceId)
        if (rows.isEmpty()) return null
        val spans = rows.map { it.toSpan() }
        // 埋点没有显式传 parent：按时间区间推断——完全包含它、且跨度最紧的那个是父节点。
        val parentOf = inferParents(spans)
        val byParent = spans.groupBy { parentOf[it.spanId] }
        val knownIds = spans.mapTo(HashSet()) { it.spanId }

        fun build(span: io.github.mangi.eta.core.trace.TraceSpan): TraceNode = TraceNode(
            spanId = span.spanId,
            parentSpanId = parentOf[span.spanId],
            name = span.name,
            status = span.status,
            startedAtMs = span.startedAtMs,
            durationMs = span.durationMs,
            attributes = span.attributes,
            children = byParent[span.spanId].orEmpty()
                .sortedBy { it.startedAtMs }
                .map(::build),
        )

        val roots = spans.filter { parentOf[it.spanId] == null }
            .sortedBy { it.startedAtMs }
            .map(::build)
        val start = spans.minOf { it.startedAtMs }
        val end = spans.maxOf { it.endedAtMs ?: it.startedAtMs }
        return TraceTree(
            traceId = traceId,
            feature = rows.first().feature,
            startedAtMs = start,
            totalMs = end - start,
            roots = roots,
            hasBreak = spans.any { it.status == TraceStatus.RUNNING },
            hasError = spans.any { it.status == TraceStatus.ERROR },
        )
    }

    private fun inferParents(spans: List<io.github.mangi.eta.core.trace.TraceSpan>): Map<String, String> {
        val known = spans.mapTo(HashSet()) { it.spanId }
        val result = mutableMapOf<String, String>()
        // 显式声明的父子关系优先，不再参与时间推断。
        spans.forEach { span ->
            val declared = span.parentSpanId
            if (declared != null && declared in known && declared != span.spanId) {
                result[span.spanId] = declared
            }
        }
        val candidates = spans.filter { it.parentSpanId == null && it.spanId !in result }
        for (span in candidates) {
            val spanEnd = span.endedAtMs ?: span.startedAtMs
            val spanSpan = spanEnd - span.startedAtMs
            val parent = candidates
                .filter { it.spanId != span.spanId }
                .filter { candidate ->
                    val candidateEnd = candidate.endedAtMs ?: Long.MAX_VALUE
                    candidate.startedAtMs <= span.startedAtMs &&
                        candidateEnd >= spanEnd &&
                        candidateEnd - candidate.startedAtMs > spanSpan
                }
                .minByOrNull { (it.endedAtMs ?: Long.MAX_VALUE) - it.startedAtMs }
            if (parent != null) result[span.spanId] = parent.spanId
        }
        return result
    }

    /**
     * 学到一条黄金路径：只接受完整跑完、没有断口也没有错误的 trace；
     * 已有更完整的路径时不会被覆盖。
     */
    suspend fun learnGoldenPath(traceId: String, feature: String) {
        val spans = dao.spansByTrace(traceId)
        if (spans.isEmpty()) return
        if (spans.any { it.status == TraceStatus.RUNNING.wireValue || it.status == TraceStatus.ERROR.wireValue }) {
            return
        }
        val names = spans.sortedBy { it.startedAtMs }.map { it.name }.distinct()
        val existing = dao.goldenPath(feature)
        val existingSize = existing?.let { decodeTracePath(it.spanNamesJson).size } ?: 0
        if (names.size < existingSize) return
        dao.upsertGoldenPath(
            TraceGoldenPathEntity(
                feature = feature,
                spanNamesJson = TracePathJson.encodeToString(names),
                updatedAtMs = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun compareWithGolden(traceId: String): TracePathDiff? {
        val spans = dao.spansByTrace(traceId)
        if (spans.isEmpty()) return null
        val golden = dao.goldenPath(spans.first().feature) ?: return null
        val expected = decodeTracePath(golden.spanNamesJson)
        val actual = spans.sortedBy { it.startedAtMs }.map { it.name }.distinct()
        return TracePathDiff(
            expected = expected,
            actual = actual,
            missing = expected.filterNot { it in actual },
            extra = actual.filterNot { it in expected },
        )
    }

    /** 进程被杀后留下的 running 记录，启动时收成断口。 */
    suspend fun settleStale(
        now: Long = System.currentTimeMillis(),
        staleAfterMs: Long = TimeUnit.MINUTES.toMillis(5),
    ) {
        dao.staleRunningSpans(now - staleAfterMs).forEach { span ->
            dao.upsertSpan(
                span.copy(
                    status = TraceStatus.ABANDONED.wireValue,
                    endedAtMs = now,
                ),
            )
        }
    }

    /**
     * 导入 Hook 跨进程留下的事件。Hook 不能直接写 Room，
     * 只把"哪个进程的哪个入口执行过"压进共享偏好，这里读一次就清空。
     */
    suspend fun importHookRecords(preferences: android.content.SharedPreferences?): Int {
        val raw = preferences?.getString("hook_trace_pending", null) ?: return 0
        val array = runCatching { org.json.JSONArray(raw) }.getOrNull() ?: return 0
        val now = System.currentTimeMillis()
        val spans = (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val time = item.optLong("t", now)
            val process = item.optString("p", "unknown")
            val name = item.optString("n", "event")
            TraceSpanEntity(
                spanId = "hook-$process-$time-$index",
                traceId = "hook-$process",
                parentSpanId = null,
                name = "hook.$name",
                feature = TraceFeature.SYSTEM,
                startedAtMs = time,
                endedAtMs = time,
                status = TraceStatus.OK.wireValue,
                attributesJson = encodeTraceAttributes(
                    buildMap {
                        put("process", process)
                        item.optString("d", "").takeIf { it.isNotBlank() }?.let { put("detail", it) }
                    },
                ),
            )
        }
        preferences.edit().remove("hook_trace_pending").apply()
        if (spans.isNotEmpty()) dao.upsertSpans(spans)
        return spans.size
    }

    suspend fun prune(
        now: Long = System.currentTimeMillis(),
        retentionDays: Long = 30,
    ) {
        dao.deleteBefore(now - TimeUnit.DAYS.toMillis(retentionDays))
    }

    suspend fun clear() {
        dao.deleteAll()
    }

    private fun TraceSpanEntity.toSpan() = io.github.mangi.eta.core.trace.TraceSpan(
        traceId = traceId,
        spanId = spanId,
        parentSpanId = parentSpanId,
        name = name,
        feature = feature,
        startedAtMs = startedAtMs,
        endedAtMs = endedAtMs,
        status = TraceStatus.entries.firstOrNull { it.wireValue == status } ?: TraceStatus.RUNNING,
        attributes = toSpanAttributes(),
    )

    private fun decodeTracePath(raw: String): List<String> =
        runCatching { TracePathJson.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
}
