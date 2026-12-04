package io.github.mangi.eta.core.trace

/** 轨迹落点。Runtime 只认这个接口，真实实现由 App 启动时注入。 */
interface TraceSink {
    /** 第一次写入用 RUNNING，闭合时用同名 spanId 覆盖。 */
    fun record(span: TraceSpan)
}

object NoopTraceSink : TraceSink {
    override fun record(span: TraceSpan) = Unit
}

/**
 * 全局落点。默认 Noop，[io.github.mangi.eta.AppContainer] 在启动时替换为真实实现。
 * Runtime 侧不直接依赖 Room，只通过这里上报。
 */
object TraceSinks {
    @Volatile
    var current: TraceSink = NoopTraceSink
}

/**
 * 一个已开始的 span。必须在离开作用域前 [finish] 或 [fail]，
 * 否则记录会停在 RUNNING，轨迹页会把它标成断口。
 */
class TraceScope internal constructor(
    private val sink: TraceSink,
    private val traceId: String,
    private val parentSpanId: String?,
    private val name: String,
    private val feature: String,
    private val startedAtMs: Long,
    initialAttributes: Map<String, String>,
) {
    val spanId: String = newSpanId()

    private var attributes: Map<String, String> = initialAttributes
    private var recorded = false

    init {
        // 开始就先落一条 RUNNING：进程被杀时，这条记录就是断口证据。
        sink.record(
            TraceSpan(
                traceId = traceId,
                spanId = spanId,
                parentSpanId = parentSpanId,
                name = name,
                feature = feature,
                startedAtMs = startedAtMs,
                endedAtMs = null,
                status = TraceStatus.RUNNING,
                attributes = initialAttributes,
            ),
        )
    }

    fun set(key: String, value: String) {
        attributes = attributes + (key to value)
    }

    fun finish(status: TraceStatus = TraceStatus.OK, extra: Map<String, String> = emptyMap()) {
        if (recorded) return
        recorded = true
        sink.record(
            TraceSpan(
                traceId = traceId,
                spanId = spanId,
                parentSpanId = parentSpanId,
                name = name,
                feature = feature,
                startedAtMs = startedAtMs,
                endedAtMs = System.currentTimeMillis(),
                status = status,
                attributes = attributes + extra,
            ),
        )
    }

    fun fail(code: String, extra: Map<String, String> = emptyMap()) {
        finish(TraceStatus.ERROR, extra + ("code" to code))
    }
}

fun startTraceSpan(
    name: String,
    feature: String,
    traceId: String = newTraceId(),
    parentSpanId: String? = null,
    attributes: Map<String, String> = emptyMap(),
    sink: TraceSink = TraceSinks.current,
): TraceScope = TraceScope(
    sink = sink,
    traceId = traceId,
    parentSpanId = parentSpanId,
    name = name,
    feature = feature,
    startedAtMs = System.currentTimeMillis(),
    initialAttributes = attributes,
)

/** 包一段同步逻辑，成功记 OK，异常记 ERROR 后原样抛出。 */
inline fun <T> TraceScope.run(block: () -> T): T = try {
    block().also { finish() }
} catch (failure: Throwable) {
    fail(failure.javaClass.simpleName)
    throw failure
}
