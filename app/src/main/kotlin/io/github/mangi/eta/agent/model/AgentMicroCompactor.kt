package io.github.mangi.eta.agent.model

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import java.util.Locale
import org.json.JSONObject

/**
 * 微压缩：一次性把历史里"已经消费完"的大型工具结果换成结构化占位符。
 *
 * 它和完整压缩的区别：
 * - 不发模型请求，纯本地改写，耗时可忽略。
 * - 不改变语义结构，只清字节；工具名、参数摘要、tool_call_id 全部保留。
 * - 直接改运行中的 messages，不写持久 transcript。
 *
 * 测量口径是 token（CJK 按 1 字 1 token，其余按 4 字符 1 token），与触发条件同单位。
 *
 * 关键约束：前缀缓存按字节匹配，任何早期消息的修改都会从改点开始让缓存失效。
 * 所以动手前先算账：省下的 token 必须大于"切点之后全部内容重写"的代价。
 *
 * 两条保护规则来自长会话的失败经验：
 * - 被后续 edit_file / write_file 引用过的 Read 结果不清：模型下一步的 old_text
 *   要靠它做精确匹配，清掉会逼模型改用 shell 绕路。
 * - 同一路径的旧读取换成 supersede 标记：内容已过期，但要让模型知道是哪个文件。
 */
internal object AgentMicroCompactor {

    data class Result(
        val changed: Boolean,
        val reclaimedChars: Int,
        val reclaimedTokens: Int,
        val cutoff: Int,
        val reason: String,
    )

    /** 使用率低于这个比例不看。 */
    private const val MIN_USAGE_RATIO = 0.30

    /** 绝对触发阈值：大窗口下也在这里开始收敛，避免"窗口 1M 就永不压缩"。 */
    private const val ABSOLUTE_TRIGGER_TOKENS = 64_000

    /** 最近多少条消息永不处理。 */
    private const val KEEP_RECENT_MESSAGES = 20

    /** 近期窗口的 token 预算；超出后切点向尾部移动，避免几个巨型结果顶住切点。 */
    private const val KEEP_RECENT_TOKENS = 40_000

    /** 只处理超过这个长度的内容。 */
    private const val MIN_CONTENT_TOKENS = 100

    /** 至少能省这么多 token 才值得动手。 */
    private const val MIN_RECLAIM_TOKENS = 20_000

    /** 断缓存的惩罚系数：命中约 0.1x，重写约 1.25x。 */
    private const val CACHE_BREAK_COST = 1.15

    /** 被编辑引用过的最新 Read 结果，最多保护几条。 */
    private const val READS_IN_USE_KEPT = 3

    /** 超过这个体积的 Read 结果即使被引用也照常清掉：它本身就不适合靠上下文记住。 */
    private const val READ_IN_USE_MAX_TOKENS = 6_000

    /** 单张图片的 token 估值：占位后的节省按它计，避免 base64 字符数把账算成负数。 */
    private const val IMAGE_TOKENS = 1_500

    private const val DATA_URL_PREFIX = "data:image/"

    private const val READ_TOOL = "read_file"
    private val EDIT_TOOL_NAMES = setOf("edit_file", "write_file")

    fun prune(
        messages: MutableList<AgentMessage>,
        systemCount: Int,
        usedTokens: Int?,
        contextWindow: Int,
    ): Result {
        if (usedTokens == null) return Result(false, 0, 0, 0, "no_usage")
        if (messages.size <= systemCount) return Result(false, 0, 0, 0, "no_history")

        val triggerAt = minOf((contextWindow * MIN_USAGE_RATIO).toInt(), ABSOLUTE_TRIGGER_TOKENS)
        if (usedTokens < triggerAt) return Result(false, 0, 0, 0, "below_trigger")

        val history = messages.subList(systemCount, messages.size).toList()
        val cutoff = findCutoff(history)
        if (cutoff <= 0) return Result(false, 0, 0, cutoff, "no_safe_cutoff")

        val calls = toolCallsById(history)
        val inUse = findReadsInUse(history, cutoff)
        val superseded = findSupersededPaths(history, cutoff)
        val replacements = mutableListOf<Pair<Int, String>>()
        var reclaimedChars = 0
        var reclaimedTokens = 0

        for (index in 0 until cutoff) {
            val message = history[index]
            val toolResult = message as? AgentMessage.ToolResult
            val isTool = toolResult != null
            val toolCallId = toolResult?.toolCallId.orEmpty()
            val hasImage = contentHasImage(message)
            if (!isTool && !hasImage) continue

            // 模型正在拿它做精确编辑：清掉等于把下一步逼去 shell 试探。
            if (isTool && toolCallId.isNotEmpty() && toolCallId in inUse) continue

            val textTokens = estimateTokens(contentText(message))
            val toolTokens = if (isTool) textTokens + argumentsTokens(calls[toolCallId]) else 0
            val placeholder = when {
                isTool && toolTokens >= MIN_CONTENT_TOKENS ->
                    toolPlaceholder(calls[toolCallId], toolCallId, superseded[toolCallId], contentChars(message))
                hasImage -> "[截图已省略 · 需要时重新截图]"
                else -> null
            } ?: continue

            val savedTokens = if (hasImage && toolTokens < MIN_CONTENT_TOKENS) {
                IMAGE_TOKENS
            } else {
                (toolTokens - estimateTokens(placeholder)).coerceAtLeast(0)
            }
            reclaimedChars += contentChars(message) - placeholder.length
            reclaimedTokens += savedTokens
            replacements += (systemCount + index) to placeholder
        }

        if (replacements.isEmpty()) return Result(false, 0, 0, cutoff, "not_worth_it")
        if (reclaimedTokens < MIN_RECLAIM_TOKENS) return Result(false, 0, 0, cutoff, "not_worth_it")

        // 切点之后的内容会失去缓存，按写入价重算一遍；省不回这笔钱就不动。
        val suffixTokens = (cutoff until history.size).sumOf { estimateTokens(history[it].toString()) }
        if (suffixTokens * CACHE_BREAK_COST > reclaimedTokens) {
            return Result(false, reclaimedChars, reclaimedTokens, cutoff, "not_worth_it")
        }

        for ((messageIndex, placeholder) in replacements) {
            messages[messageIndex] = withPlaceholder(messages[messageIndex], placeholder)
        }
        return Result(true, reclaimedChars, reclaimedTokens, cutoff, "applied")
    }

    /**
     * 补齐内容占位符：工具结果只换文本并丢掉随附图片，图片消息整体塌成一条纯文本，
     * 其余字段（tool_call_id、messageId、屏幕上下文）一概不动。
     */
    private fun withPlaceholder(message: AgentMessage, placeholder: String): AgentMessage = when (message) {
        is AgentMessage.ToolResult -> message.copy(content = placeholder, images = emptyList())
        is AgentMessage.User -> message.copy(
            parts = listOf(AgentUserContentPart.Text(placeholder)),
            structuredContent = false,
        )
        is AgentMessage.Assistant,
        is AgentMessage.System,
        -> message
    }

    /** 工具结果占位符：保留工具名与丢失的规模，Read 额外带上文件路径。 */
    private fun toolPlaceholder(
        call: AgentModelClient.ToolCall?,
        toolCallId: String,
        supersededPaths: List<String>?,
        chars: Int,
    ): String = when {
        !supersededPaths.isNullOrEmpty() ->
            "[旧读取已被后续读取取代 · ${supersededPaths.joinToString(", ")}]"
        call?.name == READ_TOOL -> {
            val paths = call.paths()
            if (paths.isEmpty()) {
                "[旧读取已省略 · ${formatChars(chars)} 字符 · 修改前请重新读取]"
            } else {
                "[旧读取已省略 · ${paths.joinToString(", ")} · 修改前请重新读取]"
            }
        }
        else -> {
            val name = call?.name ?: toolCallId.ifBlank { "unknown" }
            "[工具结果已省略 · $name · ${formatChars(chars)} 字符 · 需要时重新调用]"
        }
    }

    /**
     * 从后往前保留最近窗口，再在窗口之前找最近的安全切点。
     * 找不到切点（会切断工具链或切在 user 之后）就不压缩。
     */
    private fun findCutoff(history: List<AgentMessage>): Int {
        var keptTokens = 0
        var kept = 0
        var index = history.size - 1
        while (index >= 0) {
            val size = estimateTokens(history[index].toString())
            if (kept >= KEEP_RECENT_MESSAGES && keptTokens + size > KEEP_RECENT_TOKENS) break
            kept += 1
            keptTokens += size
            index -= 1
        }
        val windowStart = index + 1
        for (candidate in windowStart downTo 1) {
            if (AgentContextCompactor.canSplit(history, candidate)) return candidate
        }
        return 0
    }

    /**
     * 仍在使用中的读取结果：同一路径的最新一次 read_file，且之后有 edit_file /
     * write_file 指向它，并且切点落在两者之间。按读取位置从新到旧最多保护
     * [READS_IN_USE_KEPT] 条，单条超过 [READ_IN_USE_MAX_TOKENS] 不保护。
     */
    private fun findReadsInUse(history: List<AgentMessage>, cutoff: Int): Set<String> {
        val latestRead = LinkedHashMap<String, ReadRef>()
        val editedAfter = mutableMapOf<String, Int>()
        history.forEachIndexed { index, message ->
            val assistant = message as? AgentMessage.Assistant ?: return@forEachIndexed
            assistant.toolCalls.forEach { call ->
                val paths = pathsOf(call.name, call.argumentsJson)
                if (paths.isEmpty()) return@forEach
                when (call.name) {
                    READ_TOOL -> paths.forEach { latestRead[it] = ReadRef(call.id, index) }
                    in EDIT_TOOL_NAMES -> paths.forEach { editedAfter[it] = index }
                }
            }
        }
        val candidates = latestRead.entries
            .filter { (path, read) -> read.index < cutoff && (editedAfter[path] ?: -1) > read.index }
            .sortedByDescending { it.value.index }
        val kept = mutableSetOf<String>()
        for ((_, read) in candidates) {
            if (kept.size >= READS_IN_USE_KEPT) break
            val result = history.firstOrNull {
                it is AgentMessage.ToolResult && it.toolCallId == read.toolCallId
            } ?: continue
            if (estimateTokens(result.toString()) <= READ_IN_USE_MAX_TOKENS) kept += read.toolCallId
        }
        return kept
    }

    /** 同一路径被重复读取时，切点之前的那次读取已过期：toolCallId -> 覆盖的路径。 */
    private fun findSupersededPaths(history: List<AgentMessage>, cutoff: Int): Map<String, List<String>> {
        val latest = mutableMapOf<String, ReadRef>()
        val superseded = linkedMapOf<String, MutableList<String>>()
        history.forEachIndexed { index, message ->
            val assistant = message as? AgentMessage.Assistant ?: return@forEachIndexed
            assistant.toolCalls.forEach { call ->
                if (call.name != READ_TOOL) return@forEach
                pathsOf(call.name, call.argumentsJson).forEach { path ->
                    val previous = latest[path]
                    if (previous != null && previous.index < cutoff) {
                        val paths = superseded.getOrPut(previous.toolCallId) { mutableListOf() }
                        if (path !in paths) paths += path
                    }
                    latest[path] = ReadRef(call.id, index)
                }
            }
        }
        return superseded
    }

    private data class ReadRef(val toolCallId: String, val index: Int)

    private fun AgentModelClient.ToolCall.paths(): List<String> = pathsOf(name, argumentsJson)

    private fun toolCallsById(history: List<AgentMessage>): Map<String, AgentModelClient.ToolCall> {
        val calls = mutableMapOf<String, AgentModelClient.ToolCall>()
        history.forEach { message ->
            val assistant = message as? AgentMessage.Assistant ?: return@forEach
            assistant.toolCalls.forEach { calls[it.id] = it }
        }
        return calls
    }

    /** 解析工具调用里的路径参数；解析失败按无路径处理，不阻断压缩。 */
    private fun pathsOf(name: String, argumentsJson: String): List<String> {
        if (name != READ_TOOL && name !in EDIT_TOOL_NAMES) return emptyList()
        val arguments = runCatching { JSONObject(argumentsJson) }.getOrNull() ?: return emptyList()
        val path = arguments.optString("path")
        return if (path.isBlank()) emptyList() else listOf(path)
    }

    private fun argumentsTokens(call: AgentModelClient.ToolCall?): Int =
        if (call == null) 0 else estimateTokens(call.argumentsJson)

    private fun contentHasImage(message: AgentMessage): Boolean = when (message) {
        is AgentMessage.User -> message.parts.any { part ->
            when (part) {
                is AgentUserContentPart.Image -> true
                is AgentUserContentPart.Text -> part.text.contains(DATA_URL_PREFIX)
            }
        }
        is AgentMessage.ToolResult ->
            message.images.isNotEmpty() || message.content.contains(DATA_URL_PREFIX)
        is AgentMessage.Assistant,
        is AgentMessage.System,
        -> false
    }

    private fun contentChars(message: AgentMessage): Int = when (message) {
        is AgentMessage.User -> message.parts.sumOf { part ->
            when (part) {
                is AgentUserContentPart.Text -> part.text.length
                is AgentUserContentPart.Image -> part.reference.length
            }
        }
        is AgentMessage.ToolResult -> message.content.length
        is AgentMessage.Assistant -> message.textContent.length
        is AgentMessage.System -> message.content.length
    }

    private fun contentText(message: AgentMessage): String = when (message) {
        is AgentMessage.User -> buildString {
            message.parts.forEach { part ->
                when (part) {
                    is AgentUserContentPart.Text -> append(part.text)
                    is AgentUserContentPart.Image -> append(DATA_URL_PREFIX)
                }
            }
        }
        is AgentMessage.ToolResult -> message.content
        is AgentMessage.Assistant -> message.textContent
        is AgentMessage.System -> message.content
    }

    /**
     * token 估算：CJK 与全角标点按 1 字 1 token，其余按 4 字符 1 token。
     * 不追求精确，只要求同一套口径贯穿触发、窗口、账本三处。
     */
    internal fun estimateTokens(text: String): Int {
        var cjk = 0
        var other = 0
        for (char in text) {
            val code = char.code
            val wide = code in 0x2E80..0x9FFF || code in 0xF900..0xFAFF || code in 0xFF00..0xFFEF
            if (wide) cjk++ else other++
        }
        return cjk + (other + 3) / 4
    }

    private fun formatChars(value: Int): String = String.format(Locale.US, "%,d", value)
}
