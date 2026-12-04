package io.github.mangi.eta.data.trace

import io.github.mangi.eta.core.trace.TraceSink
import io.github.mangi.eta.core.trace.TraceSpan
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.db.TraceSpanEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val TraceAttributesJson = Json { encodeDefaults = false }

/**
 * 轨迹落点。写入走单消费者通道，避免并发事务；
 * 失败静默丢弃——记录轨迹不能影响主流程。
 */
internal class RoomTraceSink(
    private val database: EtaDatabase,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : TraceSink {
    private val pending = Channel<TraceSpan>(capacity = Channel.UNLIMITED)

    init {
        scope.launch {
            for (span in pending) {
                runCatching { database.traceDao().upsertSpan(span.toEntity()) }
            }
        }
    }

    override fun record(span: TraceSpan) {
        pending.trySend(span)
    }
}

internal fun TraceSpan.toEntity(): TraceSpanEntity = TraceSpanEntity(
    spanId = spanId,
    traceId = traceId,
    parentSpanId = parentSpanId,
    name = name,
    feature = feature,
    startedAtMs = startedAtMs,
    endedAtMs = endedAtMs,
    status = status.wireValue,
    attributesJson = encodeTraceAttributes(attributes),
)

internal fun TraceSpanEntity.toSpanAttributes(): Map<String, String> =
    decodeTraceAttributes(attributesJson)

internal fun encodeTraceAttributes(attributes: Map<String, String>): String =
    if (attributes.isEmpty()) "{}" else TraceAttributesJson.encodeToString(attributes)

internal fun decodeTraceAttributes(raw: String): Map<String, String> =
    runCatching { TraceAttributesJson.decodeFromString<Map<String, String>>(raw) }
        .getOrDefault(emptyMap())
