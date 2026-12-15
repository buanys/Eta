package io.github.mangi.eta.agent.context

import io.github.mangi.eta.agent.model.AgentMessage
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.AgentModelFailure
import io.github.mangi.eta.agent.model.provider.AgentProviderClient
import io.github.mangi.eta.agent.model.provider.AssistantStopReason
import io.github.mangi.eta.agent.model.provider.EndpointKind
import io.github.mangi.eta.agent.model.provider.ProviderCapabilities
import io.github.mangi.eta.agent.model.provider.ProviderEvent
import io.github.mangi.eta.agent.model.provider.ProviderRequest
import io.github.mangi.eta.agent.model.provider.ProviderResponse
import io.github.mangi.eta.agent.runtime.AgentRunController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextConstraintProjectionTest {

    private val config = AgentModelClient.ModelConfig(
        baseUrl = "https://example.invalid",
        apiKey = "fixture",
        model = "fixture",
        systemPrompt = "系统",
        contextWindow = 50_000,
    )

    @Test
    fun renderAndPrependPutConstraintsBeforeThePrompt() {
        val block = ContextConstraintProjection.render(listOf("不要删数据", "回答用中文"))
        assertTrue(block.startsWith(ContextConstraintProjection.BLOCK_OPEN))
        assertTrue(block.contains("- 不要删数据"))
        assertTrue(block.contains("- 回答用中文"))
        val combined = ContextConstraintProjection.prepend("用户的问题", listOf("不要删数据"))
        assertTrue(combined.endsWith("用户的问题"))
        assertTrue(combined.indexOf("不要删数据") < combined.indexOf("用户的问题"))
    }

    @Test
    fun emptyListProjectsNothing() {
        assertEquals("", ContextConstraintProjection.render(emptyList()))
        assertEquals("用户的问题", ContextConstraintProjection.prepend("用户的问题", emptyList()))
    }

    @Test
    fun missingInFindsDroppedConstraintVerbatim() {
        val kept = AgentMessage.userText(
            "<explicit_constraints>\n- 不要删数据\n</explicit_constraints>\n\n改一下配置",
        )
        val summary = AgentMessage.assistant("之前的对话摘要")
        assertTrue(ContextConstraintProjection.missingIn(listOf(kept, summary), listOf("不要删数据")).isEmpty())
        assertEquals(
            listOf("不要删数据"),
            ContextConstraintProjection.missingIn(listOf(summary), listOf("不要删数据")),
        )
    }

    @Test
    fun constraintLostRejectsTheCompactionCandidate() {
        val constraints = listOf("不要删数据")
        val history = (1..8).flatMap { turn ->
            listOf(
                AgentModelClient.ConversationMessage("user", "第 $turn 轮"),
                AgentModelClient.ConversationMessage("assistant", "回答 $turn ".repeat(2200)),
            )
        }
        val events = mutableListOf<io.github.mangi.eta.agent.runtime.ipc.AgentEvent>()
        runCatching {
            AgentModelClient.complete(
                config,
                "改一下配置",
                AgentModelClient.ToolExecutor { error("不应执行工具") },
                history = history,
                constraints = constraints,
                onEvent = events::add,
                provider = object : AgentProviderClient {
                    override val id = "fixture"
                    override val capabilities = ProviderCapabilities(EndpointKind.CHAT_COMPLETIONS, toolResultImages = true)
                    override fun complete(
                        request: ProviderRequest,
                        runController: AgentRunController,
                        onEvent: (ProviderEvent) -> Unit,
                    ): ProviderResponse {
                        if (request.purpose == io.github.mangi.eta.agent.model.provider.ProviderRequestPurpose.COMPACTION) {
                            return ProviderResponse(
                                AgentMessage.assistant(
                                    content = "只做了摘要",
                                    stopReason = AssistantStopReason.fromWireValue("stop"),
                                    rawStopReason = "stop",
                                ),
                            )
                        }
                        onEvent(
                            ProviderEvent.Usage(
                                io.github.mangi.eta.agent.runtime.AgentTokenUsage(inputTokens = 45_000),
                            ),
                        )
                        return ProviderResponse(
                            AgentMessage.assistant(
                                content = "完成",
                                stopReason = AssistantStopReason.fromWireValue("stop"),
                                rawStopReason = "stop",
                            ),
                        )
                    }
                },
            )
        }
        val failed = events.filterIsInstance<io.github.mangi.eta.agent.runtime.ipc.AgentEvent.ContextCompaction>()
            .singleOrNull { it.phase == "failed" }
        assertEquals(
            "丢失约束时必须拒绝提交",
            "CONTEXT_CONSTRAINT_LOST",
            failed?.reasonCode,
        )
    }
}
