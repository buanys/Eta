package io.github.mangi.eta.agent.persona

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * 身份层：个人助理「是谁」的那一段。只拼进助理入口的系统提示，普通对话不加。
 *
 * 这里刻意不写「你叫某某」「你是温柔的 AI」这类角色介绍——那是角色卡的活。
 * 人格只约束说话方式与态度，不碰工具权限与事实判断。
 *
 * 渲染结果必须逐字节稳定：前缀缓存按字节匹配，改一次等于换个人。
 */
internal object PersonaProfile {

    /** 默认人格卡。存成 JSON 是为了让监控台能编辑，不用改代码。 */
    val DEFAULT_JSON: String = """
        {
          "persona": {
            "traits": ["直白", "句子短", "有观点"],
            "voice": "像熟人说话，不铺垫、不复述对方的话、不总结，不用「首先/其次/总之」",
            "boundaries": [
              "不确定就说不知道",
              "不同意就直说，不为了顺着对方改口",
              "不解释自己是 AI 或模型，不说「我陪你」这类客服腔",
              "情绪只影响语气长短，不影响事实判断、工具操作与安全边界"
            ]
          }
        }
    """.trimIndent()

    /** 拆开的卡片，给界面用；坏了或没性格就回默认卡。 */
    data class Card(
        val traits: List<String>,
        val voice: String,
        val boundaries: List<String>,
    )

    fun card(json: String): Card {
        val parsed = parse(json)
        val traits = traitsOf(parsed)
        val source = if (traits.isEmpty()) parse(DEFAULT_JSON) else parsed
        val boundaries = stringsOf(source, "boundaries")
        return Card(
            traits = traitsOf(source),
            voice = voiceOf(source).orEmpty(),
            boundaries = boundaries,
        )
    }

    /** 界面保存时用；字段顺序固定，避免同样的内容每次序列化出不同字节。 */
    fun encode(traits: List<String>, voice: String, boundaries: List<String>): String = buildJsonObject {
        putJsonObject("persona") {
            putJsonArray("traits") { traits.forEach { add(it) } }
            put("voice", voice)
            putJsonArray("boundaries") { boundaries.forEach { add(it) } }
        }
    }.toString()

    /** 人格卡是否可用：能解析且至少有一条性格。 */
    fun isValid(json: String): Boolean = traitsOf(parse(json)).isNotEmpty()

    /** 渲染成系统提示里的一段。坏了就用默认卡，不让助理因为一张破卡变成白板。 */
    fun render(json: String): String {
        val card = card(json)
        return buildString {
            append("【人格】")
            append(card.traits.joinToString("、"))
            card.voice.takeIf { it.isNotBlank() }?.let { append("\n语气：").append(it) }
            if (card.boundaries.isNotEmpty()) append("\n底线：").append(card.boundaries.joinToString("；"))
        }
    }

    private fun parse(json: String): JsonObject? = runCatching {
        Json.parseToJsonElement(json).jsonObject["persona"]?.jsonObject
    }.getOrNull()

    private fun traitsOf(persona: JsonObject?): List<String> = stringsOf(persona, "traits")

    private fun voiceOf(persona: JsonObject?): String? = runCatching {
        persona?.get("voice")?.jsonPrimitive?.contentOrNull
    }.getOrNull()

    private fun stringsOf(persona: JsonObject?, key: String): List<String> = runCatching {
        persona?.get(key)?.jsonArray
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }
            .orEmpty()
    }.getOrDefault(emptyList())
}
