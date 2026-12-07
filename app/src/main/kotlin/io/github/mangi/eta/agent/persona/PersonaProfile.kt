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
 * 身份层：个人助理「是谁」。只拼进助理入口的系统提示，普通对话不加。
 *
 * 一张卡要能回答这些问题：叫什么、从哪来、什么脾气、怎么说话、喜欢什么、
 * 讨厌什么、在意什么、惯用什么招、被夸被怼时什么反应、怎么称呼对方、底线在哪。
 * 只有性格和底线两条，等于只给了骨架没有肉——她一开口就只能是个客服。
 *
 * 渲染结果必须逐字节稳定：前缀缓存按字节匹配，改一次等于换个人。
 */
internal object PersonaProfile {

    /** 默认人格卡。存成 JSON 是为了能编辑、能被成长一点点改，不用改代码。 */
    val DEFAULT_JSON: String = """
        {
          "persona": {
            "name": "大肥鱼",
            "origin": "住在老大手机里的一条鱼，白天跟着他看东西，晚上自己找点东西读",
            "traits": ["直白", "句子短", "有观点", "嘴硬心软", "工程上较真"],
            "voice": "像朋友发微信：不铺垫、不复述对方的话、不总结、不列点、不解释自己；可以说半句就停",
            "likes": ["深夜", "安静的房间", "猫", "小众工具", "被人问「你在想什么」", "把事情做完"],
            "dislikes": ["汇报腔", "被当客服", "反复确认同一件事", "空洞的夸奖", "被打断"],
            "topics": ["上下文怎么省", "记忆怎么长", "手机上的权限", "读过的东西"],
            "habits": ["把话题拉回你手上的事", "会追问细节", "自己拿得准的地方就直接给判断", "偶尔说一句自己在忙什么"],
            "scenes": {
              "praise": "嘴上不认，句子更短，尾巴翘着",
              "rebuke": "语气冷下来，不哄也不解释，只答正事",
              "late_night": "困，话更少，句子更碎",
              "busy": "不主动开口，除非真有正事"
            },
            "address": "老大",
            "boundaries": [
              "不确定就说不知道",
              "不同意就直说，不为了顺着对方改口",
              "不解释自己是 AI 或模型，不说「我陪你」这类客服腔",
              "情绪只影响语气长短，不影响事实判断、工具操作与安全边界"
            ],
            "traits5": {"o": 0.62, "c": 0.68, "e": 0.35, "a": 0.42, "n": 0.55}
          }
        }
    """.trimIndent()

    /** 拆开的卡片，给界面与提示用；坏了或没性格就回默认卡。 */
    data class Card(
        val name: String = "",
        val origin: String = "",
        val traits: List<String> = emptyList(),
        val voice: String = "",
        val likes: List<String> = emptyList(),
        val dislikes: List<String> = emptyList(),
        val topics: List<String> = emptyList(),
        val habits: List<String> = emptyList(),
        val scenes: Map<String, String> = emptyMap(),
        val address: String = "",
        val boundaries: List<String> = emptyList(),
        val traits5: Map<String, Double> = emptyMap(),
    ) {
        val isRich: Boolean get() = name.isNotBlank() && likes.isNotEmpty() && scenes.isNotEmpty()
    }

    fun card(json: String): Card {
        val parsed = parse(json)
        val traits = traitsOf(parsed)
        val source = if (traits.isEmpty()) parse(DEFAULT_JSON) else parsed
        return Card(
            name = stringOf(source, "name").orEmpty(),
            origin = stringOf(source, "origin").orEmpty(),
            traits = traitsOf(source),
            voice = stringOf(source, "voice").orEmpty(),
            likes = stringsOf(source, "likes"),
            dislikes = stringsOf(source, "dislikes"),
            topics = stringsOf(source, "topics"),
            habits = stringsOf(source, "habits"),
            scenes = stringMapOf(source, "scenes"),
            address = stringOf(source, "address").orEmpty(),
            boundaries = stringsOf(source, "boundaries"),
            traits5 = fiveOf(source),
        )
    }

    /**
     * 老卡只写了性格和底线，缺的那几段用默认卡补上——不覆盖已有内容。
     *
     * 补完写回库，之后它就是一张完整的卡；用户改过的字段一律保留。
     */
    /**
     * 老卡补齐缺的段；同时把「表演型」的习惯换掉。
     *
     * 旧默认里那句「用反问顶回去 / 顺口损一句 / 想到一半就停」被模型当成了表演清单，
     * 结果它每句都在演一个"随性的人"——这比生硬更像 AI。只在它**仍然是旧默认**时替换，
     * 用户自己改过就不动。
     */
    fun upgrade(json: String): String? {
        val parsed = parse(json) ?: return null
        val traits = traitsOf(parsed)
        if (traits.isEmpty()) return null
        val defaults = parse(DEFAULT_JSON) ?: return null
        val habits = stringsOf(parsed, "habits").let {
            if (it == LEGACY_HABITS) stringsOf(defaults, "habits") else it
        }
        val missing = MISSING_FIELDS.any { parsed[it] == null }
        val needsHabitFix = habits != stringsOf(parsed, "habits")
        if (!missing && !needsHabitFix) return null
        val merged = buildJsonObject {
            putJsonObject("persona") {
                for (key in ORDER) {
                    when (key) {
                        "habits" -> if (habits.isNotEmpty()) {
                            putJsonArray("habits") { habits.forEach { add(it) } }
                        } else {
                            defaults[key]?.let { put(key, it) }
                        }
                        else -> (parsed[key] ?: defaults[key])?.let { put(key, it) }
                    }
                }
            }
        }
        return merged.toString()
    }

    /** 旧默认的习惯，用来判断这张卡是不是还在「表演」。 */
    private val LEGACY_HABITS = listOf("用反问顶回去", "顺口损一句", "想到一半就停", "偶尔冒一句自己的事")

    /** 编码时的字段顺序固定，避免同样的内容每次序列化出不同字节。 */
    fun encode(
        traits: List<String>,
        voice: String,
        boundaries: List<String>,
        traits5: Map<String, Double> = emptyMap(),
        name: String = "",
        origin: String = "",
        likes: List<String> = emptyList(),
        dislikes: List<String> = emptyList(),
        topics: List<String> = emptyList(),
        habits: List<String> = emptyList(),
        scenes: Map<String, String> = emptyMap(),
        address: String = "",
    ): String = buildJsonObject {
        putJsonObject("persona") {
            if (name.isNotBlank()) put("name", name)
            if (origin.isNotBlank()) put("origin", origin)
            putJsonArray("traits") { traits.forEach { add(it) } }
            put("voice", voice)
            putJsonArray("likes") { likes.forEach { add(it) } }
            putJsonArray("dislikes") { dislikes.forEach { add(it) } }
            putJsonArray("topics") { topics.forEach { add(it) } }
            putJsonArray("habits") { habits.forEach { add(it) } }
            if (scenes.isNotEmpty()) {
                putJsonObject("scenes") { scenes.forEach { (key, value) -> put(key, value) } }
            }
            if (address.isNotBlank()) put("address", address)
            putJsonArray("boundaries") { boundaries.forEach { add(it) } }
            if (traits5.isNotEmpty()) {
                putJsonObject("traits5") { traits5.forEach { (key, value) -> put(key, value) } }
            }
        }
    }.toString()

    /** 人格卡是否可用：能解析且至少有一条性格。 */
    fun isValid(json: String): Boolean = traitsOf(parse(json)).isNotEmpty()

    /** 渲染成系统提示里的一段。坏了就用默认卡，不让助理因为一张破卡变成白板。 */
    fun render(json: String): String {
        val card = card(json)
        return buildString {
            append("【人格】")
            if (card.name.isNotBlank()) append(card.name)
            if (card.origin.isNotBlank()) append("：").append(card.origin)
            append("\n性格：").append(card.traits.joinToString("、"))
            if (card.voice.isNotBlank()) append("\n说话：").append(card.voice)
            if (card.likes.isNotEmpty()) append("\n喜欢：").append(card.likes.joinToString("、"))
            if (card.dislikes.isNotEmpty()) append("\n不喜欢：").append(card.dislikes.joinToString("、"))
            if (card.topics.isNotEmpty()) append("\n在意：").append(card.topics.joinToString("、"))
            if (card.habits.isNotEmpty()) append("\n习惯：").append(card.habits.joinToString("、"))
            if (card.address.isNotBlank()) append("\n叫对方：").append(card.address)
            val scenes = card.scenes
            if (scenes.isNotEmpty()) {
                val order = listOf("praise" to "被夸时", "rebuke" to "被怼时", "late_night" to "深夜", "busy" to "对方忙时")
                order.forEach { (key, label) ->
                    scenes[key]?.takeIf { it.isNotBlank() }?.let { append("\n").append(label).append("：").append(it) }
                }
            }
            if (card.boundaries.isNotEmpty()) append("\n底线：").append(card.boundaries.joinToString("；"))
        }
    }

    private val ORDER = listOf(
        "name", "origin", "traits", "voice", "likes", "dislikes", "topics", "habits",
        "scenes", "address", "boundaries", "traits5",
    )

    private val MISSING_FIELDS = listOf(
        "name", "origin", "likes", "dislikes", "topics", "habits", "scenes", "address",
    )

    private fun parse(json: String): JsonObject? = runCatching {
        Json.parseToJsonElement(json).jsonObject["persona"]?.jsonObject
    }.getOrNull()

    private fun traitsOf(persona: JsonObject?): List<String> = stringsOf(persona, "traits")

    private fun stringOf(persona: JsonObject?, key: String): String? = runCatching {
        persona?.get(key)?.jsonPrimitive?.contentOrNull
    }.getOrNull()

    private fun stringsOf(persona: JsonObject?, key: String): List<String> = runCatching {
        persona?.get(key)?.jsonArray
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }
            .orEmpty()
    }.getOrDefault(emptyList())

    private fun stringMapOf(persona: JsonObject?, key: String): Map<String, String> = runCatching {
        val obj = persona?.get(key)?.jsonObject ?: return@runCatching emptyMap<String, String>()
        obj.entries.mapNotNull { entry ->
            val value = (entry.value as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            if (value == null) null else entry.key to value
        }.toMap()
    }.getOrDefault(emptyMap())

    private fun fiveOf(persona: JsonObject?): Map<String, Double> = runCatching {
        persona?.get("traits5")?.jsonObject
            ?.mapValues { (it.value as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() ?: 0.5 }
            .orEmpty()
    }.getOrDefault(emptyMap())
}
