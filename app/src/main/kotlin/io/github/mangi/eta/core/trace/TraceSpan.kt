package io.github.mangi.eta.core.trace

import java.util.UUID

/** 一次 span 的终态。RUNNING 只出现在还没闭合的记录里，读出来就是断口。 */
enum class TraceStatus(val wireValue: String) {
    RUNNING("running"),
    OK("ok"),
    ERROR("error"),
    ABANDONED("abandoned"),
}

/**
 * 执行轨迹里的一个阶段。
 *
 * 树关系由 [traceId] + [spanId] + [parentSpanId] 还原；
 * [endedAtMs] 为空表示这个阶段开始了但没有结束，是判断"半成品"的核心信号。
 */
data class TraceSpan(
    val traceId: String,
    val spanId: String,
    val parentSpanId: String?,
    val name: String,
    val feature: String,
    val startedAtMs: Long,
    val endedAtMs: Long? = null,
    val status: TraceStatus = TraceStatus.RUNNING,
    val attributes: Map<String, String> = emptyMap(),
) {
    val durationMs: Long?
        get() = endedAtMs?.let { it - startedAtMs }
}

/** 稳定的阶段名。埋点只认这里的常量，避免字符串散落。 */
object TraceSpanName {
    const val UI_SEND = "ui.send"
    const val UI_RESULT = "ui.result"
    const val IPC_REQUEST = "ipc.request"
    const val RUNTIME_ADMIT = "runtime.admit"
    const val RUN_EXECUTE = "run.execute"
    const val CONTEXT_BUILD = "context.build"
    const val MODEL_REQUEST = "model.request"
    const val TOOL_EXECUTE = "tool.execute"
    const val PERSIST_SAVE = "persist.save"
    const val RUN_COMMIT = "run.commit"
    const val RUN_STARTED = "event.run_started"
    const val ROUND_STARTED = "event.round_started"
    const val CONTEXT_COMPACTION = "event.compaction"
    const val RUN_FINISHED = "event.run_finished"
    const val RUN_FAILED = "event.run_failed"
    const val MODEL_PREFIX = "model.prefix"
    const val CONTEXT_PRUNED = "context.prune"
    const val USAGE_RECEIVED = "event.usage"
    const val MODEL_RETRY = "event.model_retry"
}

/** 功能标识，用于黄金路径分组。 */
object TraceFeature {
    const val CHAT = "chat"
    const val SCHEDULED = "scheduled"
    const val SUBAGENT = "subagent"
    const val SYSTEM = "system"
}

internal fun newTraceId(): String = UUID.randomUUID().toString()

internal fun newSpanId(): String = UUID.randomUUID().toString()
