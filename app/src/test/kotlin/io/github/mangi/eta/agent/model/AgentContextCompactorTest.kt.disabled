package io.github.mangi.eta.agent.model

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.AgentModelFailure
import io.github.mangi.eta.agent.model.provider.AgentProviderClient
import io.github.mangi.eta.agent.model.provider.EndpointKind
import io.github.mangi.eta.agent.model.provider.ProviderCapabilities
import io.github.mangi.eta.agent.model.provider.ProviderEvent
import io.github.mangi.eta.agent.model.provider.ProviderRequest
import io.github.mangi.eta.agent.model.provider.ProviderResponse
import io.github.mangi.eta.agent.runtime.AgentRunController
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** 切点、尾部保留、约束钉住与重试。纯 JVM 逻辑，不依赖 Android。 */
class AgentContextCompactorTest {

    private val config = AgentModelClient.ModelConfig(
        baseUrl = "https://example.invalid",
        apiKey = "fixture",
        model = "fixture",
        systemPrompt = "固定约束",
        contextWindow = 128_000,
    )

    @Test
    fun keepsRecentTwoTurnsRawAfterCompaction() {
        val messages = messages(
            *turn(1, "事实一 ".repeat(400)),
            *turn(2, "事实二 ".repeat(400)),
            *turn(3, "事实三 ".repeat(400)),
            *turn(4, "事实四 ".repeat(400)),
        )
        val compacted = compact(messages) { "早期历史摘要。" }
        val users = userTexts(compacted)
        assertEquals(listOf("问题 3", "问题 4"), users)
        assertTrue(compacted.toString().contains("事实四"))
    }

    @Test
    fun constraintSurvivesCompactionAndIsInheritedVerbatim() {
        val first = messages(
            *turn(1, "事实一 ".repeat(300)).also { it[0] = user("先别删文件，等我确认再动") },
            *turn(2, "事实二 ".repeat(300)),
            *turn(3, "事实三 ".repeat(300)),
        )
        val compacted = compact(first) { "第一段摘要。" }
        val summary = summaryMessage(compacted)
        assertTrue(summary.optString("content").contains("先别删文件"))
        val pinned = summary.optJSONArray("_eta_pinned_constraints")
        assertNotNull(pinned)
        assertEquals(1, pinned!!.length())
        assertEquals("先别删文件，等我确认再动", pinned.getJSONObject(0).optString("text"))

        // 二次压缩：约束从字段继承，逐字不变、不重复。
        val second = JSONArray()
        for (index in 0 until compacted.length()) second.put(compacted.getJSONObject(index))
        listOf(
            user("问题 5"), assistant("事实五 ".repeat(300)),
            user("问题 6"), assistant("事实六 ".repeat(300)),
        ).forEach(second::put)
        val recompacted = compact(second) { "第二段摘要。" }
        val carried = summaryMessage(recompacted).optJSONArray("_eta_pinned_constraints")
        assertEquals(1, carried!!.length())
        assertEquals("先别删文件，等我确认再动", carried.getJSONObject(0).optString("text"))
    }

    @Test
    fun cancellationRemovesPinnedConstraint() {
        val messages = messages(
            JSONObject().put("role", "user").put("content", "先别删文件，等我确认。"),
            assistant("事实一 ".repeat(300)),
            user("现在可以删了。"),
            assistant("事实二 ".repeat(300)),
            *turn(3, "事实三 ".repeat(300)),
            *turn(4, "事实四 ".repeat(300)),
        )
        val compacted = compact(messages) { "摘要。" }
        val pinned = summaryMessage(compacted).optJSONArray("_eta_pinned_constraints")
        assertTrue(pinned == null || pinned.length() == 0)
        assertFalse(summaryMessage(compacted).optString("content").contains("先别删文件"))
    }

    @Test
    fun ruleConstraintsFromMemoryArePinned() {
        val messages = messages(*turn(1, "事实一 ".repeat(300)), *turn(2, "事实二 ".repeat(200)))
        val compacted = AgentContextCompactor(
            config = config,
            provider = provider { _, _ -> response("摘要。") },
            controller = AgentRunController(),
            ruleConstraints = { listOf("一律用中文回答") },
        ).compact(messages, 1, emptySet())
        val pinned = summaryMessage(compacted).optJSONArray("_eta_pinned_constraints")
        assertEquals(1, pinned!!.length())
        assertEquals("一律用中文回答", pinned.getJSONObject(0).optString("text"))
    }

    @Test
    fun summaryThatDoesNotShrinkRetriesWithSmallerTail() {
        val messages = messages(
            *turn(1, "事实一 ".repeat(200)),
            *turn(2, "事实二 ".repeat(200)),
            *turn(3, "事实三 ".repeat(200)),
            *turn(4, "事实四 ".repeat(200)),
        )
        var attempts = 0
        val compactor = AgentContextCompactor(
            config = config,
            provider = provider { _, _ ->
                attempts++
                if (attempts == 1) response("超长摘要 ".repeat(2_400)) else response("短摘要。")
            },
            controller = AgentRunController(),
        )
        val outcome = compactor.compactWithOutcome(messages, 1, emptySet())
        assertEquals(2, attempts)
        assertEquals("fold-1", outcome.archiveId)
    }

    @Test
    fun compactionFailsWhenEverySplitKeepsGrowing() {
        val messages = messages(
            *turn(1, "事实一 ".repeat(200)),
            *turn(2, "事实二 ".repeat(200)),
            *turn(3, "事实三 ".repeat(200)),
        )
        val compactor = AgentContextCompactor(
            config = config,
            provider = provider { _, _ -> response("超长摘要 ".repeat(2_400)) },
            controller = AgentRunController(),
        )
        val failure = runCatching { compactor.compactWithOutcome(messages, 1, emptySet()) }
            .exceptionOrNull()
        assertTrue(failure is AgentModelFailure)
        assertEquals("CONTEXT_NO_REDUCTION", (failure as AgentModelFailure).code)
    }

    @Test
    fun summaryThroughUserTurnDoesNotRegress() {
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", "固定规则"))
            .put(
                JSONObject().put("role", "assistant")
                    .put("content", "[Eta 上下文摘要 · 归档 fold-1]旧摘要")
                    .put("_eta_context_summary", true)
                    .put("_eta_compacted_users", 2)
                    .put("_eta_summary_through_user", 9)
                    .put("_eta_compaction_archive_id", "fold-1"),
            )
            .apply {
                turn(3, "事实三 ".repeat(200)).forEach(::put)
                turn(4, "事实四 ".repeat(200)).forEach(::put)
            }
        val compacted = compact(messages) { "新摘要。" }
        assertEquals(9, summaryMessage(compacted).optInt("_eta_summary_through_user"))
        assertEquals("fold-2", summaryMessage(compacted).optString("_eta_compaction_archive_id"))
    }

    @Test
    fun sensitiveToolResultInTailIsRedacted() {
        val messages = messages(
            *turn(1, "事实一 ".repeat(300)),
            *turn(2, "事实二 ".repeat(300)),
            user("问题 3"),
            JSONObject().put("role", "assistant").put("content", "").put(
                "tool_calls",
                JSONArray().put(
                    JSONObject().put("id", "s1").put("type", "function").put(
                        "function",
                        JSONObject().put("name", "read_sms_code").put("arguments", """{"slot":"x"}"""),
                    ),
                ),
            ),
            JSONObject().put("role", "tool").put("tool_call_id", "s1").put("content", "SECRET_CODE_123456"),
            assistant("已读取验证码。"),
        )
        val compacted = compact(messages) { "摘要。" }
        assertFalse(compacted.toString().contains("SECRET_CODE_123456"))
    }

    @Test
    fun observationMessagesStayVerbatimInTail() {
        val observation = JSONObject().put("role", "user").put("content", "屏幕上的瞬时观察")
            .put("_eta_observation", true)
        val messages = messages(
            *turn(1, "事实一 ".repeat(300)),
            *turn(2, "事实二 ".repeat(300)),
            *turn(3, "事实三 ".repeat(300)),
        ).apply { put(observation) }
        val compacted = compact(messages) { "摘要。" }
        val last = compacted.getJSONObject(compacted.length() - 1)
        assertEquals("屏幕上的瞬时观察", last.optString("content"))
        assertTrue(last.optBoolean("_eta_observation"))
    }

    @Test
    fun splitNeverBreaksToolExchangeOrUserRequest() {
        val messages = JSONArray()
            .put(user("问题 1"))
            .put(
                JSONObject().put("role", "assistant").put("content", "").put(
                    "tool_calls",
                    JSONArray().put(
                        JSONObject().put("id", "c1").put("type", "function").put(
                            "function",
                            JSONObject().put("name", "read_file").put("arguments", "{}"),
                        ),
                    ),
                ),
            )
        val history = listOf(messages.getJSONObject(0), messages.getJSONObject(1))
        // 切在用户消息之后或工具交换中间都不允许。
        assertFalse(AgentContextCompactor.canSplit(history, 1))
        messages.put(JSONObject().put("role", "tool").put("tool_call_id", "c1").put("content", "内容"))
        val closed = listOf(
            messages.getJSONObject(0), messages.getJSONObject(1), messages.getJSONObject(2),
        )
        assertTrue(AgentContextCompactor.canSplit(closed, 3))
        assertFalse(AgentContextCompactor.canSplit(closed, 2))
    }

    // region fixtures

    private fun compact(messages: JSONArray, summary: () -> String): JSONArray =
        AgentContextCompactor(
            config = config,
            provider = provider { _, _ -> response(summary()) },
            controller = AgentRunController(),
        ).compact(messages, 1, emptySet())

    private fun messages(vararg body: JSONObject): JSONArray =
        JSONArray().put(JSONObject().put("role", "system").put("content", "固定规则")).also { array ->
            body.forEach(array::put)
        }

    private fun turn(index: Int, fact: String): Array<JSONObject> = arrayOf(
        user("问题 $index"),
        assistant(fact),
    )

    private fun user(text: String): JSONObject = JSONObject().put("role", "user").put("content", text)

    private fun assistant(text: String): JSONObject = JSONObject().put("role", "assistant").put("content", text)

    private fun userTexts(messages: JSONArray): List<String> = buildList {
        for (index in 0 until messages.length()) {
            val message = messages.getJSONObject(index)
            if (message.optString("role") == "user" && !message.optBoolean("_eta_observation")) {
                add(message.optString("content"))
            }
        }
    }

    private fun summaryMessage(messages: JSONArray): JSONObject {
        for (index in 0 until messages.length()) {
            val message = messages.getJSONObject(index)
            if (message.optBoolean("_eta_context_summary")) return message
        }
        fail("没有生成上下文摘要消息")
        error("unreachable")
    }

    private fun response(text: String) = ProviderResponse(
        JSONObject().put("role", "assistant").put("content", text).put("finish_reason", "stop"),
    )

    private fun provider(block: (ProviderRequest, (ProviderEvent) -> Unit) -> ProviderResponse) =
        object : AgentProviderClient {
            override val id = "fixture"
            override val capabilities =
                ProviderCapabilities(EndpointKind.CHAT_COMPLETIONS, true, true, true, true, false, false)

            override fun complete(
                request: ProviderRequest,
                runController: AgentRunController,
                onEvent: (ProviderEvent) -> Unit,
            ): ProviderResponse = block(request, onEvent)
        }

    // endregion
}
