package io.github.mangi.eta.agent.model

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.AgentModelFailure
import io.github.mangi.eta.agent.model.provider.AgentProviderClient
import io.github.mangi.eta.agent.model.provider.AssistantStopReason
import io.github.mangi.eta.agent.model.provider.EndpointKind
import io.github.mangi.eta.agent.model.provider.ProviderCapabilities
import io.github.mangi.eta.agent.model.provider.ProviderEvent
import io.github.mangi.eta.agent.model.provider.ProviderRequest
import io.github.mangi.eta.agent.model.provider.ProviderRequestPurpose
import io.github.mangi.eta.agent.model.provider.ProviderResponse
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.runtime.AgentTokenUsage
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentContextOverflowRecoveryTest {

    private val config = AgentModelClient.ModelConfig(
        baseUrl = "https://example.invalid",
        apiKey = "fixture",
        model = "fixture",
        systemPrompt = "固定约束",
        contextWindow = 50_000,
    )

    private fun history() = (1..8).flatMap { turn ->
        listOf(
            AgentModelClient.ConversationMessage("user", "第 $turn 轮"),
            AgentModelClient.ConversationMessage("assistant", "回答 $turn ".repeat(2200)),
        )
    }

    private fun response(text: String) = ProviderResponse(
        AgentMessage.assistant(
            content = text,
            stopReason = AssistantStopReason.fromWireValue("stop"),
            rawStopReason = "stop",
        ),
    )

    private fun provider(block: (ProviderRequest, (ProviderEvent) -> Unit) -> ProviderResponse) =
        object : AgentProviderClient {
            override val id = "fixture"
            override val capabilities = ProviderCapabilities(EndpointKind.CHAT_COMPLETIONS, toolResultImages = true)
            override fun complete(
                request: ProviderRequest,
                runController: AgentRunController,
                onEvent: (ProviderEvent) -> Unit,
            ): ProviderResponse = block(request, onEvent)
        }

    @Test
    fun configuredTriggerRatioMovesTheCompactionThreshold() {
        // 窗口 50_000 × 0.6 = 30_000；usage 32_000 在默认 0.85 下不会触发，改低后会触发。
        val lowered = config.copy(compactionTriggerRatio = 0.6)
        val events = mutableListOf<AgentEvent>()
        AgentModelClient.complete(
            lowered,
            "继续",
            AgentModelClient.ToolExecutor { error("不应执行工具") },
            history = history(),
            onEvent = events::add,
            provider = provider { request, emit ->
                if (request.purpose == ProviderRequestPurpose.COMPACTION) return@provider response("短摘要")
                emit(ProviderEvent.Usage(AgentTokenUsage(inputTokens = 32_000)))
                response("完成")
            },
        )
        val completed = events.filterIsInstance<AgentEvent.ContextCompaction>()
            .singleOrNull { it.phase == AgentEvent.ContextCompaction.PHASE_COMPLETED }
        val required = checkNotNull(completed)
        assertEquals("provider_threshold", required.trigger)
    }

    @Test
    fun overflowTriggersOneBoundedForcedCompactionAndRetriesTheRequest() {
        var chatCalls = 0
        var compactedRequestSeen = false
        val events = mutableListOf<AgentEvent>()
        val result = AgentModelClient.complete(
            config,
            "继续",
            AgentModelClient.ToolExecutor { error("不应执行工具") },
            history = history(),
            onEvent = events::add,
            provider = provider { request, _ ->
                if (request.purpose == ProviderRequestPurpose.COMPACTION) return@provider response("前面几轮的摘要")
                chatCalls++
                if (chatCalls == 1) {
                    throw AgentModelFailure("CONTEXT_OVERFLOW", false, "too long")
                }
                compactedRequestSeen = request.messages.toString().contains("Eta 上下文摘要")
                response("好了")
            },
        )
        assertEquals("只应恢复一次", 2, chatCalls)
        assertTrue("恢复后发出的请求应当已经是压缩过的", compactedRequestSeen)
        val completed = events.filterIsInstance<AgentEvent.ContextCompaction>()
            .single { it.phase == AgentEvent.ContextCompaction.PHASE_COMPLETED }
        assertEquals("overflow_recovery", completed.trigger)
        assertTrue(result.content.contains("好了"))
    }

    @Test
    fun overflowIsNotRecoveredTwice() {
        var chatCalls = 0
        val wrapped = runCatching {
            AgentModelClient.complete(
                config,
                "继续",
                AgentModelClient.ToolExecutor { error("不应执行工具") },
                history = history(),
                provider = provider { request, _ ->
                    if (request.purpose == ProviderRequestPurpose.COMPACTION) return@provider response("摘要")
                    chatCalls++
                    throw AgentModelFailure("CONTEXT_OVERFLOW", false, "too long")
                },
            )
        }.exceptionOrNull()
        val failure = wrapped?.cause as? AgentModelFailure
        assertEquals("CONTEXT_OVERFLOW", failure?.code)
        assertEquals("有界：只重发一次", 2, chatCalls)
    }

    @Test
    fun noReductionRetriesOnceThenSucceeds() {
        var compactionCalls = 0
        val events = mutableListOf<AgentEvent>()
        // 窗口调小、历史很短：摘要虽然合法（<12000 字符）却比原文还长，才会触到 CONTEXT_NO_REDUCTION。
        val smallWindow = config.copy(contextWindow = 1_000)
        val smallHistory = (1..8).flatMap { turn ->
            listOf(
                AgentModelClient.ConversationMessage("user", "第${turn}轮"),
                AgentModelClient.ConversationMessage("assistant", "答${turn}"),
            )
        }
        val result = AgentModelClient.complete(
            smallWindow,
            "继续",
            AgentModelClient.ToolExecutor { error("不应执行工具") },
            history = smallHistory,
            onEvent = events::add,
            provider = provider { request, emit ->
                if (request.purpose == ProviderRequestPurpose.COMPACTION) {
                    compactionCalls++
                    return@provider if (compactionCalls == 1) {
                        response("摘要".repeat(2_000))
                    } else {
                        response("短摘要")
                    }
                }
                emit(ProviderEvent.Usage(AgentTokenUsage(inputTokens = 900)))
                response("完成")
            },
        )
        assertEquals("摘要不缩时应有界重试一次", 2, compactionCalls)
        val completed = events.filterIsInstance<AgentEvent.ContextCompaction>()
            .single { it.phase == AgentEvent.ContextCompaction.PHASE_COMPLETED }
        assertEquals(1, completed.retries)
        assertTrue(result.content.contains("完成"))
    }
}
