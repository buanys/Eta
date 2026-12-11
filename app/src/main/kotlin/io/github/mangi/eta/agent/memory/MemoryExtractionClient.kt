package io.github.mangi.eta.agent.memory

import io.github.mangi.eta.agent.model.AgentMessage
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.AgentProviderClient
import io.github.mangi.eta.agent.model.provider.AssistantBlockKind
import io.github.mangi.eta.agent.model.provider.AssistantStopReason
import io.github.mangi.eta.agent.model.provider.ProviderClientFactory
import io.github.mangi.eta.agent.model.provider.ProviderEvent
import io.github.mangi.eta.agent.model.provider.ProviderRequest
import io.github.mangi.eta.agent.model.provider.ProviderRequestPurpose
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.data.repository.RuntimeConfigRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/**
 * 记忆抽取用的单次模型调用。
 *
 * 结构照抄 [io.github.mangi.eta.agent.model.ConversationTitleGenerator]：
 * 拿配置 → 建请求 → 阻塞在 IO 上 → 超时中止。
 *
 * 和标题生成的区别只有两点：提示词由 memlocal 给（`EXTRACTION_SYSTEM`），
 * 输出是 JSON；超时给得更宽，因为要抽一整段对话。
 */
internal class MemoryExtractionClient(
    private val loadConfig: suspend (String?) -> AgentModelClient.ModelConfig? =
        RuntimeConfigRepository::titleGeneratorConfig,
    private val providerFor: (AgentModelClient.ModelConfig) -> AgentProviderClient =
        ProviderClientFactory::getClient,
    private val timeoutMs: Long = TIMEOUT_MS,
) {

    suspend fun complete(system: String, user: String): String? = coroutineScope {
        val config = loadConfig(null) ?: return@coroutineScope null
        val controller = AgentRunController()
        val messages = listOf(
            AgentMessage.system(system),
            AgentMessage.userText(user),
        )
        // 抽取是纯文本任务，模型不该有机会调工具
        val work = async(Dispatchers.IO) {
            val response = providerFor(config).complete(
                ProviderRequest(
                    config = config,
                    messages = messages,
                    // 非 CHAT 的 purpose 才禁用工具；这里借 TRANSCRIPT_REFINE
                    purpose = ProviderRequestPurpose.TRANSCRIPT_REFINE,
                ),
                controller,
            ) { event ->
                if (event is ProviderEvent.HostedToolStarted ||
                    (event is ProviderEvent.BlockStart && event.kind == AssistantBlockKind.TOOL_CALL)
                ) {
                    throw IllegalStateException("memory_extraction_tool_call_rejected")
                }
            }
            if (response.stopReason != AssistantStopReason.END_TURN) return@async null
            response.assistantMessage.textContent
        }
        try {
            work.await()
        } catch (cancelled: CancellationException) {
            controller.cancel()
            throw cancelled
        }
    }

    /**
     * 给 JNI 回调用的同步入口。
     *
     * **调用方必须在后台线程**——它会阻塞到模型返回。JNI 回调就发生在 Rust 调
     * `executeTool` 的那条线程上，主线程调用会直接卡住界面。
     */
    fun completeBlocking(system: String, user: String): String? = runBlocking {
        runCatching { withTimeout(timeoutMs) { complete(system, user) } }
            .getOrElse { error ->
                if (error is CancellationException) throw error
                null
            }
    }

    internal companion object {
        /** 抽取整段对话比生成标题慢得多，给足时间。 */
        const val TIMEOUT_MS = 90_000L
    }
}
