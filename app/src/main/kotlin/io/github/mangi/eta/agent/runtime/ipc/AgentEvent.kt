package io.github.mangi.eta.agent.runtime.ipc

import io.github.mangi.eta.core.toSafeLogToken
import io.github.mangi.eta.agent.model.format.CitationSource
import io.github.mangi.eta.agent.runtime.AgentTokenUsage
import io.github.mangi.eta.agent.runtime.GuiControlStatus

internal sealed interface AgentEvent {
    fun toLogLine(): String

    enum class AssistantBlockKind {
        TEXT,
        THINKING,
        TOOL_CALL,
    }

    data class GuiControlChanged(val status: GuiControlStatus) : AgentEvent {
        override fun toLogLine(): String = "gui_control_changed status=${status.wireValue}"
    }

    data class ContextCompaction(
        val operationId: String,
        val phase: String,
        val tokensBefore: Int? = null,
        val tokensAfter: Int? = null,
        val reasonCode: String = "",
        val usage: AgentTokenUsage? = null,
        val archiveId: String = "",
        val summaryText: String = "",
        val coveredUserTurns: Int = 0,
        /** 触发来源：manual / provider_threshold / checkpoint_only / unknown。 */
        val trigger: String = "",
        /** provider 声明的上下文窗口；null 表示未知，不参与预算判断。 */
        val windowTokens: Int? = null,
        /** 窗口来源：config / unknown。绝不把默认估算写成 provider 声明。 */
        val windowSource: String = "",
        /** before 值的来源：provider / estimate / unknown。 */
        val beforeSource: String = "",
        /** after 值的来源：provider / estimate / unknown；无法测量即 unknown，不猜。 */
        val afterSource: String = "",
        /** 折叠前缀在活动历史中的结束下标（切点），-1 表示未确定。 */
        val cutIndex: Int = -1,
        /** 本次折入摘要的活动消息条数。 */
        val foldedMessages: Int = 0,
        /** 切点之后原样保留的消息条数。 */
        val retainedMessages: Int = 0,
        /** 压缩时按窗口扣掉预留/余量/工具开销后的可用 token；null 表示窗口未知。 */
        val usableTokens: Int? = null,
        /** 模型声明的输出预留 token；null 表示未声明。 */
        val outputReserveTokens: Int? = null,
        /** 本地估算的安全余量 token；null 表示窗口未知。 */
        val safetyMarginTokens: Int? = null,
        /** 本地估算的工具 schema 开销 token；null 表示没有工具。 */
        val toolOverheadTokens: Int? = null,
        /** 折叠前缀的成分归因，如 "user=3,assistant=3,tool=2,summary=1"。 */
        val sourceAttribution: String = "",
        /** 因摘要未产生净缩减而重试的次数。 */
        val retries: Int = 0,
        /** 提交前确定性核对的结果摘要，如 "net_reduction=ok,pending_tools=none,constraints=ok"。 */
        val checks: String = "",
        /** 失败时携带受控错误文案（仅来自内部错误类型，不进入日志），自动压缩失败也可直接展示具体原因。 */
        val errorDetail: String = "",
    ) : AgentEvent {
        val displayMessage: String get() = when (phase) {
            PHASE_STARTED -> RUNNING_DETAIL
            PHASE_COMPLETED -> {
                val archiveTag = archiveId.takeIf { it.isNotBlank() }?.let { "（$it）" }.orEmpty()
                "上下文已压缩$archiveTag，用量将在下一次模型响应后更新。"
            }
            else -> errorDetail.takeIf(String::isNotBlank) ?: "上下文压缩失败，原始上下文已保留。"
        }
        override fun toLogLine(): String = buildString {
            append("context_compaction phase=").append(phase.toSafeLogToken())
            append(", before=").append(tokensBefore)
            append(", after=").append(tokensAfter)
            append(", code=").append(reasonCode.toSafeLogToken())
            if (archiveId.isNotBlank()) append(", archive_id=").append(archiveId.toSafeLogToken())
            if (coveredUserTurns > 0) append(", covered=").append(coveredUserTurns)
            if (trigger.isNotBlank()) append(", trigger=").append(trigger.toSafeLogToken())
            append(", window=").append(windowTokens)
            if (windowSource.isNotBlank()) append(", window_src=").append(windowSource.toSafeLogToken())
            if (beforeSource.isNotBlank()) append(", before_src=").append(beforeSource.toSafeLogToken())
            if (afterSource.isNotBlank()) append(", after_src=").append(afterSource.toSafeLogToken())
            if (cutIndex >= 0) append(", cut=").append(cutIndex)
            if (foldedMessages > 0) append(", folded=").append(foldedMessages)
            if (retainedMessages > 0) append(", retained=").append(retainedMessages)
            if (usableTokens != null) append(", usable=").append(usableTokens)
            if (outputReserveTokens != null) append(", output_reserve=").append(outputReserveTokens)
            if (safetyMarginTokens != null) append(", margin=").append(safetyMarginTokens)
            if (toolOverheadTokens != null) append(", tool_overhead=").append(toolOverheadTokens)
            if (sourceAttribution.isNotBlank()) append(", sources=").append(sourceAttribution.toSafeLogToken())
            if (retries > 0) append(", retries=").append(retries)
            if (checks.isNotBlank()) append(", checks=").append(checks.toSafeLogToken())
            usage?.let { u ->
                append(", in=").append(u.inputTokens)
                append(", cache=").append(u.cachedTokens)
                append(", cache_write=").append(u.cacheWriteTokens)
                append(", out=").append(u.outputTokens)
            }
        }

        companion object {
            const val PHASE_STARTED = "started"
            const val PHASE_COMPLETED = "completed"
            const val PHASE_FAILED = "failed"
            /** 进行中的展示文案同时是 UI 判定运行态的依据，改动必须与 UI 侧同步。 */
            const val RUNNING_DETAIL = "正在压缩上下文…"
        }
    }

    data class RunStarted(
        val initialImages: Int,
        val initialImageBytes: Int,
        val toolCount: Int,
        val terminalTools: Boolean
    ) : AgentEvent {
        override fun toLogLine(): String =
            "run_started images=$initialImages, image_bytes=$initialImageBytes, tools=$toolCount, terminal=$terminalTools"
    }

    data class RoundStarted(
        val round: Int,
        val messageCount: Int,
        /** 本地前缀指纹（tools 段）；只作本地比较，不代表 provider 缓存命中。 */
        val toolsHash: String = "",
        /** 本地前缀指纹（system 段）。 */
        val systemHash: String = "",
        /** 本地前缀指纹（历史段）。 */
        val historyHash: String = "",
        /** 本地前缀指纹（不含本次最后一条的历史头部）。 */
        val historyHeadHash: String = "",
    ) : AgentEvent {
        override fun toLogLine(): String = buildString {
            append("round_started round=$round, messages=$messageCount")
            if (toolsHash.isNotBlank()) append(", tools=").append(toolsHash)
            if (systemHash.isNotBlank()) append(", system=").append(systemHash)
            if (historyHash.isNotBlank()) append(", history=").append(historyHash)
            if (historyHeadHash.isNotBlank()) append(", history_head=").append(historyHeadHash)
        }
    }

    data class ModelRetryScheduled(
        val round: Int,
        val attempt: Int,
        val maxAttempts: Int,
        val delayMs: Int,
        val reasonCode: String,
    ) : AgentEvent {
        val displayMessage: String
            get() = "模型请求暂时中断，${delayMs / 1000} 秒后重试（$attempt/$maxAttempts）；此前工具结果已保留。"

        override fun toLogLine(): String =
            "model_retry_scheduled round=$round, attempt=$attempt, delay_ms=$delayMs, code=${reasonCode.toSafeLogToken()}"
    }

    data class ProviderRequestStarted(
        val round: Int
    ) : AgentEvent {
        override fun toLogLine(): String =
            "provider_request_started round=$round"
    }

    data class ProviderResponseStarted(
        val round: Int,
        val httpCode: Int
    ) : AgentEvent {
        override fun toLogLine(): String =
            "provider_response_started round=$round, http_code=$httpCode"
    }

    data class AssistantBlockStart(
        val round: Int,
        val kind: AssistantBlockKind,
        val index: Int,
        val blockId: String? = null,
        val name: String? = null,
        val startedAtEpochMs: Long? = null,
    ) : AgentEvent {
        override fun toLogLine(): String =
            "assistant_block_start round=$round, kind=$kind, index=$index, " +
                "name=${name.toSafeLogToken()}"
    }

    data class AssistantBlockDelta(
        val round: Int,
        val kind: AssistantBlockKind,
        val index: Int,
        val deltaChars: Int,
        val delta: String,
    ) : AgentEvent {
        override fun toLogLine(): String =
            "assistant_block_delta round=$round, kind=$kind, index=$index, chars=$deltaChars"
    }

    data class AssistantBlockEnd(
        val round: Int,
        val kind: AssistantBlockKind,
        val index: Int,
        val blockId: String? = null,
        val name: String? = null,
        val contentChars: Int,
        val replacementContent: String? = null,
        val elapsedMs: Long? = null,
        val sources: List<CitationSource> = emptyList(),
    ) : AgentEvent {
        override fun toLogLine(): String =
            "assistant_block_end round=$round, kind=$kind, index=$index, " +
                "name=${name.toSafeLogToken()}, chars=$contentChars" +
                if (sources.isNotEmpty()) ", sources=${sources.size}" else ""
    }

    data class AssistantReceived(
        val round: Int,
        val contentChars: Int,
        val reasoningContent: String,
        val toolNames: List<String>
    ) : AgentEvent {
        override fun toLogLine(): String =
            "assistant_received round=$round, content_chars=$contentChars, " +
                "reasoning_chars=${reasoningContent.length}, tool_count=${toolNames.size}, " +
                "tools=${toolNames.take(MAX_LOGGED_TOOL_NAMES).map { it.toSafeLogToken() }}"
    }

    data class UsageReceived(
        val round: Int,
        val usage: AgentTokenUsage
    ) : AgentEvent {
        override fun toLogLine(): String =
            "usage_received round=$round, kind=${(usage.requestKind ?: AgentTokenUsage.REQUEST_KIND_CHAT).toSafeLogToken()}, " +
                "ctx=${usage.contextTokens}, in=${usage.inputTokens}, out=${usage.outputTokens}, " +
                "reasoning=${usage.reasoningTokens}, cache=${usage.cachedTokens}, cache_write=${usage.cacheWriteTokens}"
    }

    data class UserSupplementReceived(
        val index: Int,
        val text: String
    ) : AgentEvent {
        override fun toLogLine(): String =
            "user_supplement_received index=$index, chars=${text.length}"
    }

    data class ToolStarted(
        val round: Int,
        val toolCallId: String,
        val name: String,
        val argsPreview: String,
        val command: String? = null,
    ) : AgentEvent {
        override fun toLogLine(): String =
            "tool_started round=$round, name=${name.toSafeLogToken()}, " +
                "args_chars=${argsPreview.length}, command_chars=${command?.length ?: 0}"
    }

    data class ToolFinished(
        val round: Int,
        val toolCallId: String,
        val name: String,
        val resultSummary: String,
        val imageCount: Int,
        val imageBytes: Int,
        /** 可选：旧版本 Runtime 不发送，消费端缺省时回退到摘要文本判断。 */
        val success: Boolean? = null,
        val command: String? = null,
    ) : AgentEvent {
        override fun toLogLine(): String =
            "tool_finished round=$round, name=${name.toSafeLogToken()}, " +
                "${resultSummary.toSafeResultLogFields()}, images=$imageCount, image_bytes=$imageBytes"
    }

    data class SubagentProgress(
        val round: Int,
        val toolCallId: String,
        val subagentId: String,
        val subagentType: String,
        val snapshotJson: String,
    ) : AgentEvent {
        override fun toLogLine(): String =
            "subagent_progress round=$round, id=${subagentId.toSafeLogToken()}, " +
                "type=${subagentType.toSafeLogToken()}, chars=${snapshotJson.length}"
    }

    data class HostedToolStarted(
        val round: Int,
        val toolCallId: String,
        val name: String,
    ) : AgentEvent {
        override fun toLogLine(): String =
            "hosted_tool_started round=$round, name=${name.toSafeLogToken()}"
    }

    data class HostedToolFinished(
        val round: Int,
        val toolCallId: String,
        val name: String,
        val success: Boolean,
    ) : AgentEvent {
        override fun toLogLine(): String =
            "hosted_tool_finished round=$round, name=${name.toSafeLogToken()}, success=$success"
    }

    data class ToolImagesAttached(
        val round: Int,
        val toolName: String,
        val imageCount: Int,
        val imageBytes: Int
    ) : AgentEvent {
        override fun toLogLine(): String =
            "tool_images_attached round=$round, name=${toolName.toSafeLogToken()}, " +
                "images=$imageCount, image_bytes=$imageBytes"
    }

    data class RunFinished(
        val round: Int,
        val contentChars: Int
    ) : AgentEvent {
        override fun toLogLine(): String =
            "run_finished round=$round, content_chars=$contentChars"
    }

    data class RunFailed(
        val reason: String
    ) : AgentEvent {
        override fun toLogLine(): String =
            "run_failed reason_chars=${reason.length}"
    }
}

private const val MAX_LOGGED_TOOL_NAMES = 8
private const val RESULT_CODE_MARKER = "code="

/** 摘要字段分隔符：旧格式用逗号，人文化摘要用间隔号。 */
private val RESULT_FIELD_SEPARATORS = listOf(", ", " · ")

private fun String.toSafeResultLogFields(): String = buildString {
    append("summary_chars=").append(this@toSafeResultLogFields.length)
    extractResultCode()?.let { resultCode ->
        append(", code=").append(resultCode.toSafeLogToken())
    }
}

private fun String.extractResultCode(): String? {
    val fieldStart = when {
        startsWith(RESULT_CODE_MARKER) -> 0
        else -> RESULT_FIELD_SEPARATORS
            .mapNotNull { separator ->
                indexOf(separator + RESULT_CODE_MARKER)
                    .takeIf { it >= 0 }
                    ?.plus(separator.length)
            }
            .minOrNull() ?: return null
    }
    val valueStart = fieldStart + RESULT_CODE_MARKER.length
    val valueEnd = RESULT_FIELD_SEPARATORS
        .mapNotNull { separator ->
            indexOf(separator, startIndex = valueStart).takeIf { it >= 0 }
        }
        .minOrNull() ?: length
    return substring(valueStart, valueEnd)
}
