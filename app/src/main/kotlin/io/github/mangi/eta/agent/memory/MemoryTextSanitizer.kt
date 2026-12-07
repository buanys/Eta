package io.github.mangi.eta.agent.memory

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * 清洗结果。
 *
 * [dropped] 为 true 时 [text] 是空串——调用方只需要看「能不能写」和「为什么不能写」。
 * [reason] 只在丢弃时有值，取值见 [MemoryTextSanitizer.REASON_EMPTY] /
 * [MemoryTextSanitizer.REASON_TOOL_PAYLOAD]。
 */
internal data class SanitizeResult(
    val text: String,
    val dropped: Boolean,
    val reason: String? = null,
)

/**
 * 写入前的文本清洗：剥思考段、丢工具原始返回、截断超长正文。
 *
 * 只做「整段丢弃」与「切掉前后」，不改写正文中间的部分——不折叠空格、不改标点。
 * 记忆的价值在于原话，顺手「润色」等于替用户改口供。
 *
 * 纯函数，不碰数据库与 Android API，可以直接放在 JVM 单测里跑。
 */
internal object MemoryTextSanitizer {

    /** 单条记忆的正文上限，超出截断并标注原长（模型文档第六节）。 */
    const val MAX_CHARS = 8_000

    const val REASON_EMPTY = "empty"
    const val REASON_TOOL_PAYLOAD = "tool_payload"

    /**
     * 推理模型常在正文里夹带思考过程。这几个标签后面的内容不是记忆，
     * 是模型的草稿，写进库只会在下次注入时占预算。
     */
    private const val THINK_NAMES = "think|thinking|thought|reasoning"

    /** 成对标签连同内容一起剥掉，可以出现多段。 */
    private val THINK_BLOCK = Regex(
        "<($THINK_NAMES)>.*?</\\1\\s*>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    /** 只有开标签没有闭标签：从开标签处截断，后面全是没写完的草稿。 */
    private val THINK_OPEN = Regex(
        "<($THINK_NAMES)>.*$",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    fun sanitize(raw: String): SanitizeResult {
        val stripped = stripThinking(raw).trim()
        if (stripped.isEmpty()) {
            return SanitizeResult(text = "", dropped = true, reason = REASON_EMPTY)
        }
        // 整段是合法 JSON 对象/数组的，基本可以断定是把工具返回值当记忆存了。
        // 只认最外层是对象或数组的：光一个数字或带引号的一句话照样可能是正文。
        if (looksLikeToolPayload(stripped)) {
            return SanitizeResult(text = "", dropped = true, reason = REASON_TOOL_PAYLOAD)
        }
        if (stripped.length <= MAX_CHARS) {
            return SanitizeResult(text = stripped, dropped = false)
        }
        return SanitizeResult(
            text = stripped.take(MAX_CHARS) + "…（原 ${raw.length} 字）",
            dropped = false,
        )
    }

    private fun stripThinking(raw: String): String =
        raw.replace(THINK_BLOCK, "").replace(THINK_OPEN, "")

    /**
     * 能不能整段解析成 JSON 对象或数组。
     *
     * 先看首字符再解析：绝大多数正文连 `{` / `[` 都不以之开头，
     * 不值当为它们跑一遍解析器。
     */
    private fun looksLikeToolPayload(text: String): Boolean {
        val head = text.firstOrNull() ?: return false
        if (head != '{' && head != '[') return false
        val element = runCatching { Json.parseToJsonElement(text) }.getOrNull() ?: return false
        return element is JsonObject || element is JsonArray
    }
}
