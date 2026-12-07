package io.github.mangi.eta.agent.persona

import io.github.mangi.eta.agent.persona.life.PersonaLifeMath
import org.json.JSONArray
import org.json.JSONObject

/**
 * 每轮对话结束后的一次抽取：这件事对她意味着什么、要不要记、有没有开新的事。
 *
 * 只有解析是纯函数；落库由 `PersonaDigestService` 负责。分开写是为了能单测——
 * 模型返回的 JSON 永远会有缺字段、包代码块、偶尔整段解释，解析器必须容错。
 */
internal object PersonaDigest {

    data class AppraisalOp(
        val kind: String,
        val intensity: Double,
        val reason: String,
        val feeling: String,
    )

    data class MemoryOp(
        /** add | update | invalidate | seal */
        val op: String,
        /** fact | preference | event | promise | moment | self | opinion */
        val kind: String,
        val content: String,
        /** confirmed | inferred | self */
        val source: String,
        val importance: Double,
    )

    data class ThreadOp(
        /** open | update | close */
        val op: String,
        val title: String,
        val stage: String,
        /** user | self */
        val owner: String,
        val checkInHours: Int,
    )

    data class Ops(
        val appraisals: List<AppraisalOp> = emptyList(),
        val memories: List<MemoryOp> = emptyList(),
        val threads: List<ThreadOp> = emptyList(),
        /** 对方对她上一条的反应：-1 不喜欢 / 0 没反应 / 1 喜欢 */
        val reaction: Int = 0,
        val phrases: List<String> = emptyList(),
        /** 下一轮要提一句的话，只生效一次。 */
        val reminder: String = "",
    ) {
        val isEmpty: Boolean
            get() = appraisals.isEmpty() && memories.isEmpty() && threads.isEmpty() &&
                reaction == 0 && phrases.isEmpty() && reminder.isBlank()
    }

    private val MEMORY_KINDS = setOf("fact", "preference", "event", "promise", "moment", "self", "opinion")
    private val MEMORY_OPS = setOf("add", "update", "invalidate", "seal")
    private val SOURCES = setOf("confirmed", "inferred", "self")
    private val THREAD_OPS = setOf("open", "update", "close")

    private const val MAX_MEMORIES = 6
    private const val MAX_THREADS = 2
    private const val MAX_APPRAISALS = 2
    private const val MAX_PHRASES = 4

    /** 解析模型返回；整体不可解析返回 null，其余情况尽量捞出能用的部分。 */
    fun parse(raw: String): Ops? {
        val json = extractJson(raw) ?: return null
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        return Ops(
            appraisals = root.optJSONArray("appraisals").objects()
                .mapNotNull(::appraisal)
                .take(MAX_APPRAISALS),
            memories = root.optJSONArray("memories").objects()
                .mapNotNull(::memory)
                .take(MAX_MEMORIES),
            threads = root.optJSONArray("threads").objects()
                .mapNotNull(::thread)
                .take(MAX_THREADS),
            reaction = root.optInt("reaction", 0).coerceIn(-1, 1),
            phrases = root.optJSONArray("phrases").strings().take(MAX_PHRASES),
            reminder = root.optString("reminder").trim().take(80),
        )
    }

    /** 模型爱包 ```json，也爱先讲两句；取第一段配平的 `{…}`。 */
    private fun extractJson(raw: String): String? {
        val start = raw.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escaped = false
        for (index in start until raw.length) {
            val char = raw[index]
            when {
                escaped -> escaped = false
                char == '\\' && inString -> escaped = true
                char == '"' -> inString = !inString
                inString -> Unit
                char == '{' -> depth++
                char == '}' -> {
                    depth--
                    if (depth == 0) return raw.substring(start, index + 1)
                }
            }
        }
        return null
    }

    private fun appraisal(source: JSONObject): AppraisalOp? {
        val kind = source.optString("kind").trim()
        if (kind !in PersonaLifeMath.APPRAISALS) return null
        return AppraisalOp(
            kind = kind,
            intensity = source.optDouble("intensity", 0.5).coerceIn(0.1, 1.0),
            reason = source.optString("reason").trim().take(40),
            feeling = source.optString("feeling").trim().take(8),
        )
    }

    private fun memory(source: JSONObject): MemoryOp? {
        val op = source.optString("op", "add").trim().lowercase().ifBlank { "add" }
        val content = source.optString("content").trim()
        if (op !in MEMORY_OPS || content.length < 2) return null
        val kind = source.optString("kind", "fact").trim().takeIf { it in MEMORY_KINDS } ?: "fact"
        val origin = source.optString("source", "confirmed").trim().takeIf { it in SOURCES } ?: "confirmed"
        return MemoryOp(
            op = op,
            kind = kind,
            content = content.take(200),
            source = origin,
            importance = source.optDouble("importance", 0.5).coerceIn(0.0, 1.0),
        )
    }

    private fun thread(source: JSONObject): ThreadOp? {
        val op = source.optString("op", "open").trim().lowercase().ifBlank { "open" }
        if (op !in THREAD_OPS) return null
        val title = source.optString("title").trim()
        if (op != "close" && title.isBlank()) return null
        return ThreadOp(
            op = op,
            title = title.take(40),
            stage = source.optString("stage").trim().take(80),
            owner = source.optString("owner", "user").trim().takeIf { it == "self" } ?: "user",
            checkInHours = source.optInt("checkInHours", 24).coerceIn(1, 24 * 30),
        )
    }

    private fun JSONArray?.objects(): List<JSONObject> {
        if (this == null) return emptyList()
        return (0 until length()).mapNotNull { optJSONObject(it) }
    }

    private fun JSONArray?.strings(): List<String> {
        if (this == null) return emptyList()
        return (0 until length())
            .mapNotNull { optString(it).trim().takeIf(String::isNotBlank) }
            .map { it.take(40) }
    }
}
