package io.github.mangi.eta.agent.persona

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.AgentProviderClient
import io.github.mangi.eta.agent.model.provider.ProviderClientFactory
import io.github.mangi.eta.agent.model.provider.ProviderRequest
import io.github.mangi.eta.agent.model.provider.ProviderRequestPurpose
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.persona.life.PersonaLifeMath
import org.json.JSONArray
import org.json.JSONObject

/**
 * 每轮结束后的一次轻量抽取。
 *
 * 只问一件事：这轮对话对她意味着什么、要不要记、有没有开新的事。
 * 用一次独立的小请求，不占主对话的上下文，也不带工具。
 */
internal class PersonaDigestClient(
    private val config: AgentModelClient.ModelConfig,
    private val provider: AgentProviderClient = ProviderClientFactory.getClient(config),
    private val controller: AgentRunController,
) {
    suspend fun extract(
        userText: String,
        assistantText: String,
        activeThreads: List<String>,
        knownMemories: List<String> = emptyList(),
    ): PersonaDigest.Ops? {
        if (assistantText.isBlank()) return null
        val payload = buildString {
            append("【这轮对话】\n")
            append("TA：").append(userText.take(600)).append('\n')
            append("你：").append(assistantText.take(600)).append('\n')
            if (activeThreads.isNotEmpty()) {
                append("\n【手上还没完的事】\n")
                activeThreads.take(8).forEach { append("- ").append(it).append('\n') }
            }
            if (knownMemories.isNotEmpty()) {
                append("\n【你已经记得的】\n")
                knownMemories.take(10).forEach { append("- ").append(it).append('\n') }
            }
        }
        val messages = JSONArray().apply {
            put(JSONObject().put("role", "system").put("content", SYSTEM_PROMPT))
            put(JSONObject().put("role", "user").put("content", payload))
        }
        val response = provider.complete(
            ProviderRequest(
                config = config.copy(systemPrompt = "", companionPrompt = false),
                messages = messages,
                tools = JSONArray(),
                purpose = ProviderRequestPurpose.TRANSCRIPT_REFINE,
            ),
            controller,
        ) {}
        return PersonaDigest.parse(contentOf(response.assistantMessage) ?: return null)
    }

    private fun contentOf(message: JSONObject): String? {
        message.optString("content").takeIf { it.isNotBlank() }?.let { return it }
        val blocks = message.optJSONArray("content") ?: return null
        return (0 until blocks.length())
            .mapNotNull { blocks.optJSONObject(it)?.optString("text")?.takeIf(String::isNotBlank) }
            .joinToString("\n")
            .takeIf { it.isNotBlank() }
    }

    private companion object {
        val SYSTEM_PROMPT = """
            你是在替一个人格助理做记忆抽取。只看这轮对话，输出一个 JSON 对象，不要解释，不要代码块。

            字段（都可以省略，没有就给空数组）：
            {
              "appraisals": [{"kind": "praise|warmth|share|seek_comfort|apology|offense|insult|neglect|reunion", "intensity": 0..1, "reason": "不超过20字", "feeling": "不超过4字"}],
              "memories": [{"op": "add|update|invalidate|seal", "kind": "fact|preference|event|promise|moment|self|opinion", "content": "一句话", "source": "confirmed|inferred|self", "importance": 0..1}],
              "threads": [{"op": "open|update|close", "title": "不超过15字", "stage": "当前进展", "owner": "user|self", "checkInHours": 1..720}],
              "reaction": -1,
              "phrases": ["TA 的口头话，不超过15字"],
              "reminder": "下一轮想提的一句，不超过40字"
            }

            规则：
            1. 只记真的说出口的事，不猜、不补全。
            2. "不养猫了""改主意了" 这类用 invalidate；"别提了" 用 seal。
            3. 它自己读到、做过的事用 kind=self、source=self；它自己的判断用 kind=opinion。
            4. 说好要做、有时间的用 kind=promise。
            5. threads 只在对方说了有「后来呢」的事时才开；一次最多开一条。
            6. reaction 是 TA 对上一句回复的反应：喜欢 1、没反应 0、不喜欢 -1。
            7. 宁缺勿滥：没东西可记就输出 {}。
        """.trimIndent()
    }
}
