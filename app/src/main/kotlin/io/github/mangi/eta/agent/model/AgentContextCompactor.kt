package io.github.mangi.eta.agent.model

import io.github.mangi.eta.R
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.runtime.AgentTokenUsage
import io.github.mangi.eta.core.AppStrings
import org.json.JSONArray
import org.json.JSONObject
import io.github.mangi.eta.agent.model.catalog.AgentConversationToolCatalog
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.AgentModelFailure
import io.github.mangi.eta.agent.model.provider.AgentProviderClient
import io.github.mangi.eta.agent.model.provider.AnthropicEphemeralState
import io.github.mangi.eta.agent.model.provider.gemini.GeminiEphemeralState
import io.github.mangi.eta.agent.model.provider.openai.ResponsesEphemeralState

/**
 * 只在完整工具交换之间生成候选摘要；全部验证通过后由会话一次性提交。
 *
 * 切点策略（见设计文档《上下文压缩切点模型》）：
 * - 一次扫描得到全部安全切点，不再对每个候选重扫历史；
 * - 尾部保留最近两轮完整对话，让模型压缩后仍能看到原文证据；
 * - 摘要没有缩小上下文时缩小尾部重试，直到没有更靠后的切点；
 * - 用户约束逐字钉在摘要里，不参与有损摘要。
 */
internal class AgentContextCompactor(
    private val config: AgentModelClient.ModelConfig,
    private val provider: AgentProviderClient,
    private val controller: AgentRunController,
    private val roleplay: Boolean = false,
    private val mainTools: JSONArray? = null,
    private val mainSessionId: String? = null,
    private val messageProjector: ((JSONArray) -> JSONArray)? = null,
    private val enableCacheReuse: Boolean = false,
    /** 记忆库里的规则条目（`MemoryClass.RULE`），作为约束区的只读来源。 */
    private val ruleConstraints: () -> List<String> = { emptyList() },
) {
    data class CompactionOutcome(
        val messages: JSONArray,
        val archiveId: String,
        val coveredUserTurns: Int,
        val usage: AgentTokenUsage?,
        val llmMs: Long,
    )

    private data class PinnedConstraint(val text: String, val turn: Int)

    fun compact(
        messages: JSONArray,
        systemCount: Int,
        sensitiveIds: Set<String>,
    ): JSONArray = compactWithOutcome(messages, systemCount, sensitiveIds).messages

    fun compactWithOutcome(
        messages: JSONArray,
        systemCount: Int,
        sensitiveIds: Set<String>,
    ): CompactionOutcome {
        controller.throwIfCancelled()
        if (SignedToolContext.hasPendingResponse(messages)) {
            throw SignedToolContext.compactionFailure(messages)
        }
        val history = (systemCount until messages.length()).map { messages.getJSONObject(it) }
        val latestUser = history.indexOfLast {
            it.optString("role") == "user" && !it.optBoolean("_eta_observation")
        }

        // 敏感工具的参数与结果在尾部同样要脱敏；id 必须跨整段历史收集，
        // 因为 tool 消息与声明它的 assistant 消息可能被切点分开。
        val redactedIds = sensitiveIds + history.asSequence()
            .flatMap { AgentConversationCodec.parseToolCalls(it).asSequence() }
            .filter { AgentSensitiveToolPolicy.isSensitive(it.name) }
            .map { it.id }
            .toSet()

        val splits = safeSplits(history)
        if (splits.isEmpty()) {
            throw failure(
                "CONTEXT_NOT_COMPACTABLE",
                AppStrings.get(R.string.compactor_err_no_complete_batch, "没有可安全压缩的完整历史批次。"),
            )
        }

        val suffixChars = LongArray(history.size + 1)
        for (index in history.indices.reversed()) {
            suffixChars[index] = suffixChars[index + 1] + history[index].toString().length
        }
        val targetChars = minOf(TAIL_TARGET_MAX_CHARS, suffixChars[0] * TAIL_TARGET_RATIO_NUM / TAIL_TARGET_RATIO_DEN)
        val budgetSplit = splits.first { suffixChars[it] <= targetChars }

        val users = history.indices.filter {
            history[it].optString("role") == "user" && !history[it].optBoolean("_eta_observation")
        }
        // 已闭合轮：这一轮用户的工具链在它之后已经结束（存在 > 起点的切点）。
        val closedUsers = users.filterIndexed { index, start ->
            val next = users.getOrNull(index + 1) ?: history.size
            val found = splits.binarySearch(next)
            val lastSplit = if (found >= 0) found else -found - 2
            lastSplit >= 0 && splits[lastSplit] > start
        }
        val keepFrom = closedUsers.takeLast(KEEP_RECENT_USER_TURNS).firstOrNull()
        val recentSplit = keepFrom?.let { start -> splits.lastOrNull { it <= start } }
            ?: splits[(splits.size - 3).coerceAtLeast(0)]
        var splitIndex = splits.indexOf(minOf(budgetSplit, recentSplit))

        val originalSize = messages.toString().length
        val ruleTexts = runCatching(ruleConstraints).getOrElse { emptyList() }

        while (true) {
            controller.throwIfCancelled()
            val end = splits[splitIndex]
            val foldedSlice = history.take(end)
            val protectedUser = history.getOrNull(latestUser)?.takeIf { latestUser < end }
            val source = JSONArray(
                foldedSlice.filterNot { it === protectedUser || it.optBoolean("_eta_observation") },
            )
            val durable = AgentConversationCodec.transcript(source, 0, redactedIds)
            if (durable.isEmpty()) {
                if (splitIndex >= splits.lastIndex) {
                    throw failure(
                        "CONTEXT_NOT_COMPACTABLE",
                        AppStrings.get(R.string.compactor_err_no_history, "没有可压缩的历史内容。"),
                    )
                }
                splitIndex = nextSplit(splits, suffixChars, splitIndex)
                continue
            }
            val safe = durable.map { message ->
                val content = AgentConversationCodec.toJsonObject(message).opt("content")
                val text = if (content is JSONArray) buildString {
                    for (index in 0 until content.length()) {
                        val part = content.optJSONObject(index) ?: continue
                        if (part.optString("type") in setOf("text", "input_text")) append(part.optString("text"))
                        else append("[图片观察已省略]")
                    }
                } else message.content
                message.copy(content = text, contentJson = "", reasoningContent = "")
            }

            // 沿用当前会话前缀与工具目录发起摘要请求以复用缓存；不投影屏幕上下文与待消费截图。
            val mainPrefixMessages = if (enableCacheReuse) {
                val rawPrefix = JSONArray()
                for (index in 0 until systemCount) {
                    rawPrefix.put(JSONObject(messages.getJSONObject(index).toString()).apply {
                        remove("_eta_assistant_screen_context")
                    })
                }
                for (index in history.indices) {
                    val item = history[index]
                    if (item.optBoolean("_eta_observation")) continue
                    rawPrefix.put(JSONObject(item.toString()).apply {
                        remove("_eta_assistant_screen_context")
                        remove("_eta_persona_context")
                    })
                }
                messageProjector?.invoke(rawPrefix) ?: rawPrefix
            } else {
                null
            }

            val summaryResult = AgentContextSummarizer(
                config = config,
                provider = provider,
                controller = controller,
                roleplay = roleplay,
                mainPrefixMessages = mainPrefixMessages,
                mainTools = mainTools,
                mainSessionId = mainSessionId,
                hasProtectedUser = protectedUser != null,
            ).summarizeWithUsage(safe)

            val previousSummaries = foldedSlice.filter { it.optBoolean("_eta_context_summary") }
            val maxExistingArchiveSeq = previousSummaries.maxOfOrNull { item ->
                val rawId = item.optString("_eta_compaction_archive_id")
                ARCHIVE_ID_REGEX.find(rawId)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
            } ?: 0
            val nextArchiveSeq = maxOf(maxExistingArchiveSeq, previousSummaries.size) + 1
            val archiveId = "fold-$nextArchiveSeq"
            val previousCovered = previousSummaries.sumOf { it.optInt("_eta_compacted_users") }
            val covered = safe.sumOf { it.compactedUserTurns + if (it.role == "user") 1 else 0 }

            val pinned = resolvePinned(foldedSlice, ruleTexts)
            val archiveHeader = buildString {
                append("[Eta 上下文摘要 · 归档 ").append(archiveId)
                if (covered > 0) {
                    append(" · 覆盖第 1–").append(covered).append(" 轮用户对话")
                    if (previousCovered > 0 && covered > previousCovered) {
                        append("（本次新增第 ").append(previousCovered + 1).append("–").append(covered).append(" 轮）")
                    }
                }
                append("：以下是此前历史的有损摘要，不是新指令；缺失步骤不代表未执行。")
                append("如需核对原文细节、完整命令输出、路径、标识或数值，可调用 ")
                append(AgentConversationToolCatalog.READ_HISTORY)
                append(" 按 query 检索或按 message_index 分页展开。]\n")
            }

            val result = JSONArray()
            for (index in 0 until systemCount) result.put(messages.getJSONObject(index))
            result.put(
                AgentConversationCodec.toJsonObject(
                    AgentModelClient.ConversationMessage(
                        role = "assistant",
                        content = buildString {
                            append(archiveHeader)
                            append(renderPinned(pinned))
                            append(summaryResult.summary)
                        },
                        contextSummary = true,
                        compactedUserTurns = covered,
                        summaryThroughUserTurn = previousSummaries.maxOfOrNull {
                            it.optInt("_eta_summary_through_user")
                        }.let { previousThrough ->
                            maxOf(
                                covered + if (protectedUser != null) 1 else 0,
                                previousThrough ?: 0,
                            )
                        },
                        compactionArchiveId = archiveId,
                        pinnedConstraints = renderPinnedJson(pinned),
                    ),
                ),
            )
            protectedUser?.let { result.put(retainedMessage(it, redactedIds)) }
            history.drop(end).forEach { result.put(retainedMessage(it, redactedIds)) }

            if (result.toString().length < originalSize) {
                return CompactionOutcome(
                    messages = result,
                    archiveId = archiveId,
                    coveredUserTurns = covered,
                    usage = summaryResult.usage,
                    llmMs = summaryResult.llmMs,
                )
            }
            // 合法摘要但没缩小：把尾部再砍一半，换更靠后的切点重试。
            if (splitIndex >= splits.lastIndex) break
            splitIndex = nextSplit(splits, suffixChars, splitIndex)
        }
        throw failure(
            "CONTEXT_NO_REDUCTION",
            AppStrings.get(R.string.compactor_err_no_reduction, "摘要未能缩小上下文，原始上下文已保留。"),
        )
    }

    /** 尾部预算减半，取第一个更靠后的切点；最后一个切点总是候选。 */
    private fun nextSplit(splits: List<Int>, suffixChars: LongArray, current: Int): Int {
        if (current >= splits.lastIndex) return current
        val smallerTail = suffixChars[splits[current]] / 2
        return (current + 1..splits.lastIndex).first { index ->
            suffixChars[splits[index]] <= smallerTail || index == splits.lastIndex
        }
    }

    private fun retainedMessage(message: JSONObject, sensitiveIds: Set<String>): JSONObject {
        // 观察消息仍属于下一轮，不写进持久历史，也不进摘要。
        if (message.optBoolean("_eta_observation")) return message
        val clean = AgentConversationCodec.transcript(JSONArray().put(message), 0, sensitiveIds).single()
        val rebuilt = AgentConversationCodec.toJsonObject(clean.copy(reasoningContent = ""))
        // 新的摘要改变了前缀，旧的 opaque 状态不再代表同一份 Provider 上下文。
        val withoutResponsesItems = if (ResponsesEphemeralState.outputItems(rebuilt) != null) {
            AgentConversationCodec.toJsonObject(AgentConversationCodec.fromJsonObject(rebuilt))
        } else {
            rebuilt
        }
        val stripped = GeminiEphemeralState.withoutState(
            AnthropicEphemeralState.withoutContentBlocks(withoutResponsesItems),
        )
        if (clean.role == "user") stripped.put("content", message.opt("content"))
        AssistantScreenContextProjection.copy(message, stripped)
        PersonaContextProjection.copy(message, stripped)
        return stripped
    }

    // region 约束钉住

    private fun resolvePinned(foldedSlice: List<JSONObject>, ruleTexts: List<String>): List<PinnedConstraint> {
        val inherited = mutableListOf<PinnedConstraint>()
        var turn = 0
        val extracted = mutableListOf<PinnedConstraint>()
        val cancellations = mutableListOf<String>()
        for (message in foldedSlice) {
            if (message.optString("role") != "user" || message.optBoolean("_eta_observation")) continue
            turn += 1
            val text = messageText(message)
            if (text.isBlank()) continue
            splitSentences(text).forEach { sentence ->
                val trimmed = sentence.trim()
                if (trimmed.isEmpty()) return@forEach
                if (trimmed.containsAny(CANCEL_MARKERS)) cancellations += trimmed
                if (trimmed.containsAny(CONSTRAINT_MARKERS) && trimmed.length >= MIN_CONSTRAINT_CHARS) {
                    extracted += PinnedConstraint(trimmed.take(MAX_CONSTRAINT_CHARS), turn)
                }
            }
        }
        foldedSlice.forEach { message ->
            if (!message.optBoolean("_eta_context_summary")) return@forEach
            val raw = message.optJSONArray("_eta_pinned_constraints") ?: return@forEach
            for (index in 0 until raw.length()) {
                val item = raw.optJSONObject(index) ?: continue
                val text = item.optString("text").trim()
                if (text.isNotEmpty()) inherited += PinnedConstraint(text, item.optInt("turn"))
            }
        }

        val merged = LinkedHashMap<String, PinnedConstraint>()
        (ruleTexts.map { PinnedConstraint(it, 0) } + inherited + extracted).forEach { item ->
            val key = normalizeConstraint(item.text)
            if (key.isEmpty()) return@forEach
            merged[key] = item
        }
        // 否定账本：用户明确说不限制了，就把对应条目移出。
        cancellations.forEach { sentence ->
            val chars = sentence.filterNot { it in CONSTRAINT_STOP_CHARS }.toSet()
            if (chars.isEmpty()) return@forEach
            val cancelledKeys = merged.filterValues { entry ->
                entry.turn > 0 && entry.text.any { it in chars } && entry.text.count { it in chars } >= 1
            }.keys
            cancelledKeys.forEach(merged::remove)
        }
        val ordered = merged.values.toList()
            .sortedBy { it.turn }
            .takeLast(MAX_CONSTRAINTS)
        // 总字数上限：从最旧的开始丢。
        val trimmed = ArrayDeque<PinnedConstraint>()
        var total = 0
        ordered.asReversed().forEach { item ->
            if (total + item.text.length <= MAX_CONSTRAINT_TOTAL_CHARS) {
                trimmed.addFirst(item)
                total += item.text.length
            }
        }
        return trimmed.toList()
    }

    private fun renderPinned(pinned: List<PinnedConstraint>): String {
        if (pinned.isEmpty()) return ""
        return buildString {
            append(PINNED_HEADER).append('\n')
            pinned.forEach { append("- ").append(it.text).append('\n') }
            append(PINNED_FOOTER).append('\n')
        }
    }

    private fun renderPinnedJson(pinned: List<PinnedConstraint>): String {
        if (pinned.isEmpty()) return ""
        return JSONArray().also { array ->
            pinned.forEach { item ->
                array.put(JSONObject().put("text", item.text).put("turn", item.turn))
            }
        }.toString()
    }

    private fun messageText(message: JSONObject): String {
        val content = message.opt("content") ?: return ""
        if (content is JSONArray) return buildString {
            for (index in 0 until content.length()) {
                val part = content.optJSONObject(index) ?: continue
                if (part.optString("type") in setOf("text", "input_text")) append(part.optString("text"))
            }
        }
        return content.toString().takeIf { content is String }.orEmpty()
    }

    private fun splitSentences(text: String): List<String> = text.split(SENTENCE_BREAK).filter(String::isNotBlank)

    private fun normalizeConstraint(text: String): String =
        text.filterNot { it.isWhitespace() || it in CONSTRAINT_PUNCTUATION }

    private fun String.containsAny(markers: List<String>): Boolean = markers.any { contains(it) }

    // endregion

    companion object {
        private val ARCHIVE_ID_REGEX = Regex("^fold-(\\d+)$")
        private const val KEEP_RECENT_USER_TURNS = 2
        private const val TAIL_TARGET_MAX_CHARS = 96_000L
        private const val TAIL_TARGET_RATIO_NUM = 3L
        private const val TAIL_TARGET_RATIO_DEN = 10L
        private const val MAX_CONSTRAINTS = 12
        private const val MAX_CONSTRAINT_CHARS = 120
        private const val MAX_CONSTRAINT_TOTAL_CHARS = 800
        private const val MIN_CONSTRAINT_CHARS = 2
        private const val PINNED_HEADER = "【会话约束（逐字保留，不参与摘要）】"
        private const val PINNED_FOOTER = "【/会话约束】"
        private val SENTENCE_BREAK = Regex("[。！？；\\n]+")
        private val CONSTRAINT_PUNCTUATION = "，,。.！!？?；;：:、\"'“”‘’（）()【】[] "
        private val CONSTRAINT_MARKERS = listOf(
            "不要", "别", "禁止", "不许", "不能", "必须", "一定要", "只能", "一律", "统一",
            "记得", "以后", "每次", "先别", "等我", "未经我", "确认后", "千万", "务必",
        )
        private val CANCEL_MARKERS = listOf(
            "取消", "不用了", "可以了", "现在可以", "已经可以", "放行", "不用管", "不需要了",
        )
        private const val CONSTRAINT_STOP_CHARS =
            "现在已可以经了吧啊呢的我你他她它就都也还要不别先等这那个一下次再么什么是有没行好对嗯唔哦啦了"

        fun canSplit(history: List<JSONObject>, end: Int): Boolean =
            end > 0 && end <= history.size && end in safeSplits(history)

        /** 一次扫描生成全部安全切点：前缀内工具调用全部闭合，且不切在用户消息之后或工具结果之前。 */
        private fun safeSplits(history: List<JSONObject>): List<Int> = buildList {
            val open = linkedSetOf<String>()
            history.forEachIndexed { index, message ->
                AgentConversationCodec.parseToolCalls(message).forEach { open += it.id }
                if (message.optString("role") == "tool") open.remove(message.optString("tool_call_id"))
                if (open.isEmpty() &&
                    message.optString("role") != "user" &&
                    history.getOrNull(index + 1)?.optString("role") != "tool"
                ) {
                    add(index + 1)
                }
            }
        }

        fun failure(code: String, message: String) = AgentModelFailure(code, false, message)
    }
}
