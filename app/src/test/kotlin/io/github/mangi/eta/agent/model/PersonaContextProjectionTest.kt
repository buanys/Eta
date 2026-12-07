package io.github.mangi.eta.agent.model

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.AgentProviderClient
import io.github.mangi.eta.agent.model.provider.EndpointKind
import io.github.mangi.eta.agent.model.provider.ProviderCapabilities
import io.github.mangi.eta.agent.model.provider.ProviderEvent
import io.github.mangi.eta.agent.model.provider.ProviderRequest
import io.github.mangi.eta.agent.model.provider.ProviderResponse
import io.github.mangi.eta.agent.runtime.AgentRunController

/**
 * 人格状态提示必须真的进请求。
 *
 * 这里踩过一次：`attach` 只把内容挂成消息元数据，没有 `project` 就没人把它变成文本，
 * 于是状态算得再准模型也看不见，表现就是「三维和表达库都没生效」。
 */
class PersonaContextProjectionTest {

    private val hint = "（像朋友发微信：句子短；现在有点烦，回得更短）"

    @Test
    fun personaHintActuallyReachesTheProviderRequest() {
        var received = false
        val provider = object : AgentProviderClient {
            override val id = "fixture"
            override val capabilities = ProviderCapabilities(EndpointKind.CHAT_COMPLETIONS, true, true, true, true, false, false)
            override fun complete(
                request: ProviderRequest,
                runController: AgentRunController,
                onEvent: (ProviderEvent) -> Unit,
            ): ProviderResponse {
                received = true
                assertTrue(request.messages.toString().contains("现在有点烦"))
                assertFalse(request.messages.toString().contains("_eta_persona_context"))
                return ProviderResponse(
                    JSONObject().put("role", "assistant").put("content", "嗯").put("finish_reason", "stop"),
                )
            }
        }
        val result = AgentModelClient.complete(
            config = AgentModelClient.ModelConfig(
                baseUrl = "https://example.invalid",
                apiKey = "fixture",
                model = "fixture",
                contextWindow = 128_000,
                systemPrompt = "",
            ),
            prompt = "在吗",
            personaContext = hint,
            provider = provider,
            toolExecutor = AgentModelClient.ToolExecutor { error("不应执行工具") },
        )
        assertTrue(received)
        assertFalse(AgentConversationCodec.encodeTranscriptForStorage(result.transcript).contains("现在有点烦"))
    }

    @Test
    fun hintGoesIntoRequestContentButNotIntoThePersistentMessage() {
        val user = AgentConversationCodec.userTextMessage("在吗")
        PersonaContextProjection.attach(user, hint)
        val messages = JSONArray().put(user)
        val original = messages.toString()

        val projected = PersonaContextProjection.project(messages)

        assertTrue(projected.toString().contains("现在有点烦"))
        assertTrue(projected.toString().contains("不是用户的话"))
        assertFalse(projected.toString().contains("_eta_persona_context"))
        assertEquals(original, messages.toString())
        val history = AgentConversationCodec.transcript(messages, 0)
        assertEquals("在吗", history.single().content)
    }

    @Test
    fun personaLandsAfterTheUserTextAndSurvivesReprojection() {
        val user = AgentConversationCodec.userTextMessage("在吗")
        PersonaContextProjection.attach(user, hint)
        val messages = JSONArray().put(user)

        val first = PersonaContextProjection.project(messages)
        val content = first.getJSONObject(0).getJSONArray("content")
        assertEquals(2, content.length())
        assertEquals("在吗", content.getJSONObject(0).getString("text"))
        assertTrue(content.getJSONObject(1).getString("text").contains("现在有点烦"))

        val again = PersonaContextProjection.project(first)
        assertEquals(first.toString(), again.toString())
    }

    @Test
    fun screenContextAndPersonaCanShareOneMessage() {
        val user = AgentConversationCodec.userTextMessage("这页什么意思")
        AssistantScreenContextProjection.attach(user, "SCREEN_TEXT")
        PersonaContextProjection.attach(user, hint)
        val messages = JSONArray().put(user)

        val projected = PersonaContextProjection.project(AssistantScreenContextProjection.project(messages))

        val text = projected.toString()
        assertTrue(text.contains("SCREEN_TEXT"))
        assertTrue(text.contains("现在有点烦"))
        assertFalse(text.contains("_eta_persona_context"))
        assertFalse(text.contains("_eta_assistant_screen_context"))
    }

    @Test
    fun blankHintLeavesOrdinaryChatsUntouched() {
        val user = AgentConversationCodec.userTextMessage("你好")
        PersonaContextProjection.attach(user, "")
        val messages = JSONArray().put(user)
        assertSame(messages, PersonaContextProjection.project(messages))
    }
}
