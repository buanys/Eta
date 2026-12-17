package io.github.mangi.eta.agent.model.provider

import io.github.mangi.eta.agent.model.AgentMessage
import io.github.mangi.eta.core.trace.PrefixFingerprint
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.agent.runtime.AgentRunController

/** 重试只包围模型请求；完整响应返回前不提交历史或执行本地工具。 */
internal class AgentModelRetry(
    private val maxRetries: Int = MAX_RETRIES,
    private val waitBeforeRetry: (AgentRunController, Long) -> Unit = { controller, delay ->
        controller.awaitRetryDelay(delay)
    },
) {
    data class Result(val round: Int, val response: ProviderResponse)

    fun complete(
        initialRound: Int,
        request: ProviderRequest,
        provider: AgentProviderClient,
        controller: AgentRunController,
        onEvent: (AgentEvent) -> Unit,
        onProviderEvent: (Int, ProviderEvent) -> Unit,
        discardAttemptReasoning: () -> Unit,
    ): Result {
        var round = initialRound
        var retries = 0
        while (true) {
            controller.throwIfCancelled()
            onEvent(roundStarted(round, request))
            var hostedToolStarted = false
            var callbackFailed = false
            try {
                val response = provider.complete(request, controller) { event ->
                    if (event is ProviderEvent.HostedToolStarted) hostedToolStarted = true
                    try {
                        onProviderEvent(round, event)
                    } catch (failure: Exception) {
                        callbackFailed = true
                        throw failure
                    }
                }
                return Result(round, response)
            } catch (failure: Exception) {
                controller.throwIfCancelled()
                if (callbackFailed || Thread.currentThread().isInterrupted) throw failure
                val classified = AgentModelFailure.transport(failure) ?: throw failure
                if (hostedToolStarted) throw AgentModelFailure(
                    classified.code, false, classified.message.orEmpty(), classified, noReplay = true,
                )
                if (!classified.retryable) throw classified
                val retryLimit = maxRetries.coerceAtLeast(0)
                if (retries == retryLimit) {
                    if (retryLimit == 0) throw classified
                    throw AgentModelFailure(
                        classified.code, false,
                        "${classified.message} 已重试 $retryLimit 次仍未恢复，已保留此前完成的工具结果。",
                        classified,
                    )
                }
                retries += 1
                val delayMs = minOf(BASE_DELAY_MS shl (retries - 1), MAX_DELAY_MS)
                onEvent(AgentEvent.ModelRetryScheduled(round, retries, retryLimit, delayMs.toInt(), classified.code))
                waitBeforeRetry(controller, delayMs)
                controller.throwIfCancelled()
                // 展示保留失败尝试，模型上下文与最终思考摘要只接纳成功尝试。
                discardAttemptReasoning()
                round += 1
            }
        }
    }

    /**
     * 每次请求前算一次本地前缀指纹，与 provider 报告的缓存命中分开记录：
     * 指纹只说明本地纳入哈希的字节是否相同，不能证明服务端命中了缓存。
     */
    private fun roundStarted(round: Int, request: ProviderRequest): AgentEvent.RoundStarted {
        val messages = request.messages
        val system = messages.filterIsInstance<AgentMessage.System>()
        val history = messages.filterNot { it is AgentMessage.System }
        val parts = PrefixFingerprint.ofText(
            toolsBlob = request.effectiveTools.joinToString("\n") { it.toOpenAiToolJson().toString() },
            systemBlob = system.joinToString("\n") { it.toString() },
            historyBlob = history.joinToString("\n") { it.toString() },
            historyHeadBlob = history.dropLast(1).joinToString("\n") { it.toString() },
            systemMessages = system.size,
            historyMessages = history.size,
            toolCount = request.effectiveTools.size,
        )
        return AgentEvent.RoundStarted(
            round = round,
            messageCount = messages.size,
            toolsHash = parts.tools,
            systemHash = parts.system,
            historyHash = parts.history,
            historyHeadHash = parts.historyHead,
        )
    }

    companion object {
        internal const val MAX_RETRIES = 8
        private const val BASE_DELAY_MS = 2_000L
        private const val MAX_DELAY_MS = 30_000L
    }
}
