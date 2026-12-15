package io.github.mangi.eta.agent.model

import io.github.mangi.eta.R
import io.github.mangi.eta.agent.model.catalog.AgentConversationToolCatalog
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.AgentModelFailure
import io.github.mangi.eta.agent.model.provider.AgentProviderClient
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.runtime.AgentTokenUsage
import io.github.mangi.eta.core.AppStrings
import org.json.JSONArray
import org.json.JSONTokener

/** 只在完整工具交换之间生成候选摘要；全部验证通过后由会话一次性提交。 */
internal class AgentContextCompactor(
    private val config: AgentModelClient.ModelConfig,
    private val provider: AgentProviderClient,
    private val controller: AgentRunController,
    private val roleplay: Boolean = false,
    private val mainTools: List<AgentToolDefinition>? = null,
    private val mainSessionId: String? = null,
    private val messageProjector: ((List<AgentMessage>) -> List<AgentMessage>)? = null,
    private val enableCacheReuse: Boolean = false,
    private val subagentsDigestProvider: (() -> String)? = null,
) {
    data class CompactionOutcome(
        val messages: List<AgentMessage>,
        val archiveId: String,
        val coveredUserTurns: Int,
        val summaryText: String,
        val usage: AgentTokenUsage?,
        val llmMs: Long,
        /** 活动历史内的切点（不含 system 前缀）；切点之前的消息全部折入摘要。 */
        val sourceEndIndex: Int,
        /** 折入摘要的活动消息条数。 */
        val foldedMessages: Int,
        /** 切点之后原样保留的活动消息条数（含被保护的最新用户请求）。 */
        val retainedMessages: Int,
        val summaryThroughUserTurn: Int,
        /** 折叠前缀的成分归因：各类消息各有多少条。 */
        val sourceAttribution: String,
        /** 本次压缩因摘要不缩而重试了几次（0 表示一次成功）。 */
        val retries: Int = 0,
        /** 折叠源里首尾两条带 messageId 的消息。 */
        val sourceFirstMessageId: String = "",
        val sourceLastMessageId: String = "",
        /** 摘要格式/生成器版本。 */
        val generatorVersion: Int = GENERATOR_VERSION,
        /** 折叠前缀里真实用户轮次的消息 id（逗号分隔），作为 turn 身份。 */
        val coveredTurnIds: String = "",
    )

    fun compact(
        messages: List<AgentMessage>,
        systemCount: Int,
    ): List<AgentMessage> = compactWithOutcome(messages, systemCount).messages

    fun compactWithOutcome(
        messages: List<AgentMessage>,
        systemCount: Int,
    ): CompactionOutcome {
        controller.throwIfCancelled()
        if (SignedToolContext.hasPendingResponse(messages)) {
            throw SignedToolContext.compactionFailure(messages)
        }
        val history = messages.subList(systemCount, messages.size)
        val latestUser = history.indexOfLast {
            it is AgentMessage.User && !it.isTransientObservation
        }
        // 最新用户请求及其后尚在进行的工具链必须可以继续；长任务允许压缩该请求之后的已完成批次。
        val end = (history.size downTo 1).firstOrNull { canSplit(history, it) }
            ?: throw failure(
                "CONTEXT_NOT_COMPACTABLE",
                AppStrings.get(R.string.compactor_err_no_complete_batch, "没有可安全压缩的完整历史批次。"),
            )
        val protectedUser = history.getOrNull(latestUser)?.takeIf { latestUser < end }
        val foldedSlice = history.take(end)
        val source = foldedSlice.filterNot { it === protectedUser }
        val durable = AgentConversationCodec.transcript(source, 0)
        if (durable.isEmpty()) {
            throw failure(
                "CONTEXT_NOT_COMPACTABLE",
                AppStrings.get(R.string.compactor_err_no_history, "没有可压缩的历史内容。"),
            )
        }
        val safe = durable.map { message ->
            val text = if (message.contentJson.isNotBlank()) {
                val parsed = runCatching { JSONTokener(message.contentJson).nextValue() }.getOrNull()
                if (parsed is JSONArray) {
                    buildString {
                        for (index in 0 until parsed.length()) {
                            val part = parsed.optJSONObject(index) ?: continue
                            if (part.optString("type") in setOf("text", "input_text")) {
                                append(part.optString("text"))
                            } else {
                                append("[图片观察已省略]")
                            }
                        }
                    }
                } else {
                    message.content
                }
            } else {
                message.content
            }
            message.copy(content = text, contentJson = "", reasoningContent = "")
        }

        // 沿用当前会话前缀与工具目录发起摘要请求以复用缓存；不投影屏幕上下文与待消费截图。
        val mainPrefixMessages = if (enableCacheReuse) {
            val rawPrefix = buildList {
                for (index in 0 until systemCount) {
                    add(stripScreenContext(messages[index]))
                }
                for (index in 0 until end) {
                    val item = history[index]
                    if (item is AgentMessage.User && item.isTransientObservation) continue
                    add(stripScreenContext(item))
                }
            }
            messageProjector?.invoke(rawPrefix) ?: rawPrefix
        } else {
            null
        }

        var attempts = 0
        var lastFailure: AgentModelFailure? = null
        while (true) {
            attempts++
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

        val previousSummaries = foldedSlice.mapNotNull { (it as? AgentMessage.Assistant)?.summaryMeta }
        val maxExistingArchiveSeq = previousSummaries.maxOfOrNull { meta ->
            ARCHIVE_ID_REGEX.find(meta.archiveId)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        } ?: 0
        val nextArchiveSeq = maxOf(maxExistingArchiveSeq, previousSummaries.size) + 1
        val archiveId = "fold-$nextArchiveSeq"
        val previousCovered = previousSummaries.sumOf { it.compactedUserTurns }
        val covered = safe.sumOf { it.compactedUserTurns + if (it.role == "user") 1 else 0 }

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

        val subagentsBlock = subagentsDigestProvider?.invoke()?.trim().orEmpty()
        val combinedSummaryContent = buildString {
            append(archiveHeader)
            append(summaryResult.summary)
            if (subagentsBlock.isNotEmpty()) {
                append("\n\n[当前会话已持久化的子智能体索引（可通过 subagent 的 resume 参数按 ID 续接）：]\n")
                append(subagentsBlock)
            }
        }

        val summaryThroughUserTurn = covered + if (protectedUser != null) 1 else 0
        val result = buildList {
            for (index in 0 until systemCount) add(messages[index])
            add(
                AgentMessage.assistant(
                    content = combinedSummaryContent,
                    summaryMeta = AgentCompactionSummaryMeta(
                        archiveId = archiveId,
                        compactedUserTurns = covered,
                        summaryThroughUserTurn = summaryThroughUserTurn,
                    ),
                ),
            )
            protectedUser?.let(::add)
            history.drop(end).forEach { message ->
                // 新摘要改变了前缀；旧原生回放项与思考签名不再代表同一份 Provider 上下文。
                add(
                    when (message) {
                        is AgentMessage.Assistant -> message.withoutReplayState()
                        is AgentMessage.User -> if (message.isRunStart) message.copy(isRunStart = false) else message
                        is AgentMessage.System,
                        is AgentMessage.ToolResult,
                        -> message
                    },
                )
            }
        }

        if (estimatedContextSize(result) >= estimatedContextSize(messages)) {
            // 有界重试：换一份摘要再试一次；仍不缩就失败，绝不无限循环。
            lastFailure = failure(
                "CONTEXT_NO_REDUCTION",
                AppStrings.get(R.string.compactor_err_no_reduction, "摘要未能缩小上下文，原始上下文已保留。"),
            )
            if (attempts < MAX_COMPACTION_ATTEMPTS) continue
            throw lastFailure
        }
        return CompactionOutcome(
            messages = result,
            archiveId = archiveId,
            coveredUserTurns = covered,
            summaryText = summaryResult.summary,
            usage = summaryResult.usage,
            llmMs = summaryResult.llmMs,
            sourceEndIndex = end,
            foldedMessages = source.size,
            retainedMessages = history.size - end + if (protectedUser != null) 1 else 0,
            summaryThroughUserTurn = summaryThroughUserTurn,
            sourceAttribution = sourceAttribution(foldedSlice),
            retries = attempts - 1,
            sourceFirstMessageId = source.mapNotNull { it.messageId.ifBlank { null } }.firstOrNull().orEmpty(),
            sourceLastMessageId = source.mapNotNull { it.messageId.ifBlank { null } }.lastOrNull().orEmpty(),
            generatorVersion = GENERATOR_VERSION,
            coveredTurnIds = coveredTurnIds(foldedSlice),
        )
        }
    }

    /** 被折叠前缀覆盖的真实用户消息 id，按出现顺序。 */
    private fun coveredTurnIds(folded: List<AgentMessage>): String =
        folded.filterIsInstance<AgentMessage.User>()
            .filterNot { it.isTransientObservation }
            .mapNotNull { it.messageId.ifBlank { null } }
            .joinToString(",")

    /** 折叠前缀的成分归因，只数活动消息，不含 system 前缀。 */
    private fun sourceAttribution(folded: List<AgentMessage>): String {
        var user = 0
        var assistant = 0
        var summary = 0
        var tool = 0
        var system = 0
        var transient = 0
        folded.forEach { message ->
            when (message) {
                is AgentMessage.User -> if (message.isTransientObservation) transient++ else user++
                is AgentMessage.Assistant -> if (message.summaryMeta != null) summary++ else assistant++
                is AgentMessage.ToolResult -> tool++
                is AgentMessage.System -> system++
            }
        }
        return buildString {
            append("user=").append(user)
            append(",assistant=").append(assistant)
            append(",summary=").append(summary)
            append(",tool=").append(tool)
            if (system > 0) append(",system=").append(system)
            if (transient > 0) append(",transient=").append(transient)
        }
    }

    private fun stripScreenContext(message: AgentMessage): AgentMessage =
        if (message is AgentMessage.User && message.screenContext.isNotEmpty()) {
            message.copy(screenContext = "")
        } else {
            message
        }

    private fun estimatedContextSize(messages: List<AgentMessage>): Int =
        AgentConversationCodec.encodedSize(AgentConversationCodec.transcript(messages, 0))

    companion object {
        private val ARCHIVE_ID_REGEX = Regex("^fold-(\\d+)$")

        fun canSplit(history: List<AgentMessage>, end: Int): Boolean {
            if (end <= 0 || end > history.size) return false
            val last = history[end - 1]
            if (last is AgentMessage.User || history.getOrNull(end) is AgentMessage.ToolResult) return false
            val open = linkedSetOf<String>()
            history.take(end).forEach { message ->
                when (message) {
                    is AgentMessage.Assistant -> message.toolCalls.forEach { open += it.id }
                    is AgentMessage.ToolResult -> open.remove(message.toolCallId)
                    is AgentMessage.System,
                    is AgentMessage.User,
                    -> Unit
                }
            }
            return open.isEmpty()
        }

        fun failure(code: String, message: String) = AgentModelFailure(code, false, message)

        /** 摘要未产生净缩减时最多尝试几次（含首次）。 */
        const val MAX_COMPACTION_ATTEMPTS = 2

        /** 摘要格式/生成器版本；改摘要格式时递增。 */
        const val GENERATOR_VERSION = 1
    }
}
