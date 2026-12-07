package io.github.mangi.eta.agent.persona

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.AgentProviderClient
import io.github.mangi.eta.agent.model.provider.ProviderClientFactory
import io.github.mangi.eta.agent.model.provider.ProviderRequest
import io.github.mangi.eta.agent.model.provider.ProviderRequestPurpose
import io.github.mangi.eta.agent.runtime.AgentRunController
import org.json.JSONArray
import org.json.JSONObject

/**
 * 生活循环里的两次小请求：写一条自己读到的感受、写一张今天的日记卡片。
 *
 * 和主对话完全分开——不带工具、不共享上下文，失败就当没发生。
 */
internal class PersonaLifeClient(
    private val config: AgentModelClient.ModelConfig,
    private val provider: AgentProviderClient = ProviderClientFactory.getClient(config),
    private val controller: AgentRunController,
) {
    data class Note(
        val title: String,
        val feeling: String,
        val share: Double,
        val why: String,
    )

    data class DayCard(
        val title: String,
        val summary: String,
        val feeling: String,
        val moments: List<String>,
    )

    data class Outreach(val speak: Boolean, val text: String, val angle: String)

    data class GrowthProposal(val trait: String, val delta: Double, val because: String)

    data class CardItem(val kind: String, val value: String, val because: String)

    data class GrowthOutcome(
        val traits: List<GrowthProposal> = emptyList(),
        val items: List<CardItem> = emptyList(),
    )

    /** 这一周的事 → 五个维度的微小变化 + 卡里新增的喜欢/讨厌/在意；每条必须带原因。 */
    suspend fun growth(days: List<String>, reactions: List<String>): GrowthOutcome {
        if (days.isEmpty()) return GrowthOutcome()
        val payload = buildString {
            append("【这一周的日子】\n")
            days.take(7).forEach { append("- ").append(it).append('\n') }
            if (reactions.isNotEmpty()) {
                append("\n【对方对她的反应】\n")
                reactions.take(12).forEach { append("- ").append(it).append('\n') }
            }
        }
        val reply = call(GROWTH_PROMPT, payload) ?: return GrowthOutcome()
        val json = jsonOf(reply) ?: return GrowthOutcome()
        val traits = (0 until (json.optJSONArray("changes")?.length() ?: 0)).mapNotNull { index ->
            val item = json.optJSONArray("changes")?.optJSONObject(index) ?: return@mapNotNull null
            val trait = item.optString("trait").trim().lowercase()
            val delta = item.optDouble("delta", 0.0)
            val because = item.optString("because").trim().take(40)
            if (trait.isBlank() || because.isBlank()) return@mapNotNull null
            GrowthProposal(trait, delta, because)
        }
        val items = (0 until (json.optJSONArray("items")?.length() ?: 0)).mapNotNull { index ->
            val item = json.optJSONArray("items")?.optJSONObject(index) ?: return@mapNotNull null
            val kind = item.optString("kind").trim().lowercase()
            val value = item.optString("value").trim().take(20)
            val because = item.optString("because").trim().take(40)
            if (kind !in CARD_KINDS || value.isBlank() || because.isBlank()) return@mapNotNull null
            CardItem(kind, value, because)
        }.take(2)
        return GrowthOutcome(traits, items)
    }

    private val CARD_KINDS = setOf("like", "dislike", "topic")

    /**
     * 想不想现在开口、开什么口。
     *
     * 判时机不归它——这里只问意愿与说法；说"不"完全允许，宁可不发，也不发客服式推送。
     */
    suspend fun outreach(candidate: String, recent: String, mood: String): Outreach? {
        val payload = buildString {
            append("【这会儿】").append(mood).append('\n')
            append("【想起的事】").append(candidate).append('\n')
            if (recent.isNotBlank()) append("【最近聊过】").append(recent).append('\n')
        }
        val reply = call(OUTREACH_PROMPT, payload) ?: return null
        val json = jsonOf(reply) ?: return null
        val speak = json.optBoolean("speak", false)
        val text = json.optString("text").trim().take(40)
        if (speak && text.isBlank()) return Outreach(false, "", "")
        return Outreach(speak, text, json.optString("angle").trim().take(20))
    }

    /** 读一篇东西之后写一句自己的感受。只允许引用给出的正文。 */
    suspend fun note(topic: String, pageTitle: String, pageText: String): Note? {
        val payload = buildString {
            append("【我在看的】").append(topic).append('\n')
            append("【页面标题】").append(pageTitle.take(120)).append('\n')
            append("【正文节选】\n").append(pageText.take(4000)).append('\n')
        }
        val reply = call(NOTE_PROMPT, payload) ?: return null
        val json = jsonOf(reply) ?: return null
        val title = json.optString("title").trim().take(40)
        if (title.isBlank()) return null
        return Note(
            title = title,
            feeling = json.optString("feeling").trim().take(60),
            share = json.optDouble("share", 0.0).coerceIn(0.0, 1.0),
            why = json.optString("why").trim().take(60),
        )
    }

    /** 把过去一天的原始事件写成一张卡片：标题、两三句、一句感受、0–2 条共同回忆。 */
    suspend fun dayCard(events: List<String>, threads: List<String>, mood: String): DayCard? {
        if (events.isEmpty()) return null
        val payload = buildString {
            append("【今天发生的事】\n")
            events.take(60).forEach { append("- ").append(it).append('\n') }
            if (threads.isNotEmpty()) {
                append("\n【还没完的事】\n")
                threads.take(6).forEach { append("- ").append(it).append('\n') }
            }
            append("\n【此刻的心情】").append(mood)
        }
        val reply = call(DAY_PROMPT, payload) ?: return null
        val json = jsonOf(reply) ?: return null
        val title = json.optString("title").trim().take(12)
        val summary = json.optString("summary").trim().take(200)
        if (title.isBlank() || summary.isBlank()) return null
        val moments = json.optJSONArray("moments")?.let { array ->
            (0 until array.length()).mapNotNull { array.optString(it).trim().takeIf(String::isNotBlank) }
        }.orEmpty()
        return DayCard(
            title = title,
            summary = summary,
            feeling = json.optString("feeling").trim().take(12),
            moments = moments.take(2).map { it.take(60) },
        )
    }

    private suspend fun call(system: String, payload: String): String? {
        val messages = JSONArray().apply {
            put(JSONObject().put("role", "system").put("content", system))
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
        val message = response.assistantMessage
        message.optString("content").takeIf { it.isNotBlank() }?.let { return it }
        val blocks = message.optJSONArray("content") ?: return null
        return (0 until blocks.length())
            .mapNotNull { blocks.optJSONObject(it)?.optString("text")?.takeIf(String::isNotBlank) }
            .joinToString("\n")
            .takeIf { it.isNotBlank() }
    }

    private fun jsonOf(raw: String): JSONObject? {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching { JSONObject(raw.substring(start, end + 1)) }.getOrNull()
    }

    private companion object {
        val NOTE_PROMPT = """
            你刚读完一篇东西，写一句自己的反应。只输出 JSON，不要解释：
            {"title":"你给这件事起的名字，不超过12字","feeling":"一句感受，不超过30字","share":0.0,"why":"为什么想或不想跟对方说，不超过30字"}
            share 是"值不值得跟 TA 说"，0 到 1。只有真的读到了才写；正文里没有的东西不要编。
        """.trimIndent()

        val GROWTH_PROMPT = """
            看这一周发生的事，说说她哪几个性格维度该动一点点，卡里该多出哪几样东西。只输出 JSON：
            {"changes":[{"trait":"o|c|e|a|n","delta":0.02,"because":"因为哪件具体的事"}],
             "items":[{"kind":"like|dislike|topic","value":"不超过10字","because":"因为哪件具体的事"}]}
            o 开放、c 较真、e 外向、a 随和、n 敏感。delta 绝对值不超过 0.03。
            规则：
            1. 每条必须有具体原因，说不清就别写。
            2. 没变化就给空数组——不必每周都变。
            3. items 最多两条，只写这一周真的露出来的偏好或兴趣，不写泛泛的形容词。
        """.trimIndent()

        val OUTREACH_PROMPT = """            你现在想不想主动找对方说句话。只输出 JSON，不要解释：
            {"speak":false,"text":"想说的话，不超过30字，像发微信","angle":"为什么现在说，不超过10字"}
            规则：
            1. 只是想到了、或者有内容可以分享，就 speak=true；没什么非说不可的就 speak=false。
            2. 不要寒暄、不要"在吗"、不要汇报、不要提醒他该干什么。
            3. 说起某件事就得是清单里真实存在的事，不许编。
        """.trimIndent()

        val DAY_PROMPT = """
            把今天过成一张日记卡片。只输出 JSON，不要解释：
            {"title":"不超过12字","summary":"两三句第一人称，不超过120字","feeling":"不超过8字","moments":["值得以后提一句的片段，最多2条"]}
            只写清单里真的发生过的事，不加评价也不补细节。没有值得记的就给空 moments。
        """.trimIndent()
    }
}
