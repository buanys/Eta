package io.github.mangi.eta.agent.model

import io.github.mangi.eta.agent.context.ContextConstraintProjection
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.AgentModelFailure
import io.github.mangi.eta.agent.model.provider.AgentProviderClient
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent

/** 管理可替换的模型上下文；持久快照先提交，运行 transcript 始终追加。 */
internal class AgentContextSession(
    private val config: AgentModelClient.ModelConfig,
    private val messages: MutableList<AgentMessage>,
    private val systemCount: Int,
    private val operationId: String,
    private val provider: AgentProviderClient,
    private val runController: AgentRunController,
    private val onEvent: (AgentEvent) -> Unit,
    private val onContextSnapshot: (AgentContextSnapshot) -> Unit,
    private val transcriptSize: () -> Int = { 0 },
    private val roleplay: Boolean = false,
    private val mainToolsProvider: () -> List<AgentToolDefinition> = ::emptyList,
    private val mainSessionId: String = operationId,
    private val messageProjector: ((List<AgentMessage>) -> List<AgentMessage>)? = null,
    private val enableCacheReuse: Boolean = false,
    private val subagentsDigestProvider: (() -> String)? = null,
    /** 压缩提交成功后的归档回调；抛异常不影响已完成的回答。 */
    private val onArchive: ((AgentCompactionArchive) -> Unit)? = null,
    /** 显式约束原文：压缩候选提交前必须逐条还在，缺一条就拒绝提交。 */
    private val constraints: List<String> = emptyList(),
    private val summaryRetry: io.github.mangi.eta.agent.model.provider.AgentModelRetry =
        AgentContextSummarizer.defaultRetry(),
) {
    private val contextWindow = config.knownContextWindow
    private var inputTokens: Int? = null
    private var compacted = false
    private var consumedSupplementCount = 0
    private var consumedUserTurns = (systemCount until messages.size).sumOf { index ->
        when (val message = messages[index]) {
            is AgentMessage.User -> 1
            is AgentMessage.Assistant -> message.summaryMeta?.compactedUserTurns ?: 0
            is AgentMessage.System,
            is AgentMessage.ToolResult,
            -> 0
        }
    }
    private var committedSnapshot: AgentContextSnapshot? = null

    /** 最近一次成功提交的压缩来源；后续纯 checkpoint 写入沿用，避免追溯信息丢失。 */
    private var compactionSource: AgentCompactionSourceMeta? = null

    fun snapshot(): AgentContextSnapshot? = committedSnapshot

    fun observeInputTokens(tokens: Int?) {
        inputTokens = tokens?.takeIf { it >= 0 }
    }

    fun userAppended() {
        consumedUserTurns++
        consumedSupplementCount++
    }

    private fun publishSnapshot(candidate: List<AgentMessage> = messages) {
        if (!compacted) return
        val snapshot = createSnapshot(candidate)
        snapshot.encode()
        onContextSnapshot(snapshot)
        committedSnapshot = snapshot
    }

    private fun createSnapshot(candidate: List<AgentMessage>): AgentContextSnapshot {
        val history = durableHistory(candidate)
        return AgentContextSnapshot(
            operationId = operationId,
            messages = history,
            coveredUserTurns = history.sumOf { it.compactedUserTurns },
            consumedUserTurns = consumedUserTurns,
            consumedSupplementCount = consumedSupplementCount,
            consumedTranscriptMessages = transcriptSize(),
            compaction = compactionSource,
        )
    }

    fun compact(
        force: Boolean = false,
        final: Boolean = false,
        retainRecentTail: Boolean = true,
        triggerOverride: String? = null,
    ) {
        val before = inputTokens
        val window = contextWindow
        val beforeSource = if (before != null) SOURCE_PROVIDER else SOURCE_UNKNOWN
        val windowSource = if (window != null) SOURCE_CONFIG else SOURCE_UNKNOWN
        if (SignedToolContext.hasPendingResponse(messages)) {
            if (force) {
                throw SignedToolContext.compactionFailure(messages)
            }
            return
        }
        val triggerRatio = config.compactionTriggerRatio.coerceIn(0.5, 0.99)
        val thresholdReached = before != null && window != null && before >= window * triggerRatio
        if (!force && (!config.autoCompactionEnabled || !thresholdReached)) {
            try {
                publishSnapshot()
            } catch (failure: Exception) {
                runController.throwIfCancelled()
                if (!final) throw failure
                committedSnapshot = createSnapshot(messages)
                onEvent(
                    AgentEvent.ContextCompaction(
                        operationId = operationId,
                        phase = AgentEvent.ContextCompaction.PHASE_FAILED,
                        tokensBefore = before,
                        reasonCode = "CONTEXT_CHECKPOINT_FAILED",
                        trigger = TRIGGER_CHECKPOINT_ONLY,
                        windowTokens = window,
                        windowSource = windowSource,
                        beforeSource = beforeSource,
                        afterSource = SOURCE_UNKNOWN,
                    ),
                )
            }
            return
        }
        val trigger = triggerOverride ?: if (force) TRIGGER_MANUAL else TRIGGER_PROVIDER_THRESHOLD
        val budget = AgentContextBudget.compute(config, mainToolsProvider(), messages)
        val operation = java.util.UUID.randomUUID().toString()
        onEvent(
            AgentEvent.ContextCompaction(
                operationId = operation,
                phase = AgentEvent.ContextCompaction.PHASE_STARTED,
                tokensBefore = before,
                trigger = trigger,
                windowTokens = window,
                windowSource = windowSource,
                beforeSource = beforeSource,
            ),
        )
        try {
            val outcome = AgentContextCompactor(
                config = config,
                provider = provider,
                controller = runController,
                roleplay = roleplay,
                mainTools = mainToolsProvider(),
                mainSessionId = mainSessionId,
                messageProjector = messageProjector,
                enableCacheReuse = enableCacheReuse,
                subagentsDigestProvider = subagentsDigestProvider,
                summaryRetry = summaryRetry,
            ).compactWithOutcome(
                messages,
                systemCount,
                retainRecentTail = retainRecentTail,
            )
            val candidate = outcome.messages
            if (constraints.isNotEmpty()) {
                val missing = ContextConstraintProjection.missingIn(candidate, constraints)
                if (missing.isNotEmpty()) {
                    throw AgentModelFailure(
                        code = "CONTEXT_CONSTRAINT_LOST",
                        retryable = false,
                        message = "压缩候选丢了 ${missing.size} 条显式约束，拒绝提交",
                    )
                }
            }
            runController.throwIfCancelled()
            val wasCompacted = compacted
            val previousSource = compactionSource
            compacted = true
            compactionSource = AgentCompactionSourceMeta(
                archiveId = outcome.archiveId,
                sourceEndIndex = outcome.sourceEndIndex,
                foldedMessages = outcome.foldedMessages,
                retainedMessages = outcome.retainedMessages,
                coveredUserTurns = outcome.coveredUserTurns,
                summaryThroughUserTurn = outcome.summaryThroughUserTurn,
                sourceFirstMessageId = outcome.sourceFirstMessageId,
                sourceLastMessageId = outcome.sourceLastMessageId,
                generatorVersion = outcome.generatorVersion,
                coveredTurnIds = outcome.coveredTurnIds,
            )
            try {
                publishSnapshot(candidate)
            } catch (failure: Exception) {
                compacted = wasCompacted
                compactionSource = previousSource
                throw failure
            }
            messages.clear()
            messages.addAll(candidate)
            inputTokens = null
            // 归档写库失败不能反过来把已经成功的压缩和回答判死，所以吞掉异常，只留失败路径的观测。
            runCatching {
                onArchive?.invoke(
                    AgentCompactionArchive(
                        archiveId = outcome.archiveId,
                        summary = outcome.summaryText,
                        cursorStart = 0,
                        cursorEnd = outcome.sourceEndIndex,
                        coveredUserTurns = outcome.coveredUserTurns,
                        sourceMessageCount = outcome.foldedMessages,
                        sourceFirstMessageId = outcome.sourceFirstMessageId,
                        sourceLastMessageId = outcome.sourceLastMessageId,
                        generatorVersion = outcome.generatorVersion,
                        coveredTurnIds = outcome.coveredTurnIds,
                    ),
                )
            }
            onEvent(
                AgentEvent.ContextCompaction(
                    operationId = operation,
                    phase = AgentEvent.ContextCompaction.PHASE_COMPLETED,
                    tokensBefore = before,
                    usage = outcome.usage,
                    archiveId = outcome.archiveId,
                    summaryText = outcome.summaryText,
                    coveredUserTurns = outcome.coveredUserTurns,
                    trigger = trigger,
                    windowTokens = window,
                    windowSource = windowSource,
                    beforeSource = beforeSource,
                    // 压缩后的真实用量只有下一次 provider 响应才知道；这里不猜。
                    afterSource = SOURCE_UNKNOWN,
                    cutIndex = outcome.sourceEndIndex,
                    foldedMessages = outcome.foldedMessages,
                    retainedMessages = outcome.retainedMessages,
                    usableTokens = budget.usableTokens,
                    outputReserveTokens = budget.outputReserveTokens,
                    safetyMarginTokens = budget.safetyMarginTokens,
                    toolOverheadTokens = budget.toolOverheadTokens,
                    sourceAttribution = outcome.sourceAttribution,
                    retries = outcome.retries,
                    checks = buildString {
                        append("net_reduction=ok")
                        append(",pending_tools=none")
                        append(",constraints=").append(if (constraints.isEmpty()) "none" else "ok")
                    },
                ),
            )
        } catch (failure: Exception) {
            runController.throwIfCancelled()
            val modelFailure = failure as? AgentModelFailure
            onEvent(
                AgentEvent.ContextCompaction(
                    operation,
                    "failed",
                    before,
                    reasonCode = (failure as? AgentModelFailure)?.code ?: "CONTEXT_SUMMARY_FAILED",
                    trigger = trigger,
                    windowTokens = window,
                    windowSource = windowSource,
                    beforeSource = beforeSource,
                    afterSource = SOURCE_UNKNOWN,
                    checks = if ((failure as? AgentModelFailure)?.code == "CONTEXT_CONSTRAINT_LOST") {
                        "constraints=lost"
                    } else {
                        "constraints=" + if (constraints.isEmpty()) "none" else "unverified"
                    },
                    operationId = operation,
                    phase = AgentEvent.ContextCompaction.PHASE_FAILED,
                    tokensBefore = before,
                    reasonCode = modelFailure?.code ?: "CONTEXT_SUMMARY_FAILED",
                    errorDetail = modelFailure?.message.orEmpty(),
                ),
            )
            if (!final) throw failure
            // 已完成的回答仍成功交付；完整快照随终态 outbox 保存，不依赖先前检查点写入成功。
            committedSnapshot = createSnapshot(messages)
        }
    }

    private fun durableHistory(source: List<AgentMessage>): List<AgentModelClient.ConversationMessage> {
        val durable = source.subList(systemCount, source.size)
            .filterNot { it is AgentMessage.User && it.isTransientObservation }
        return AgentConversationCodec.transcript(durable, 0)
    }

    private companion object {
        const val TRIGGER_RATIO = 0.85
        const val TRIGGER_MANUAL = "manual"
        const val TRIGGER_PROVIDER_THRESHOLD = "provider_threshold"
        const val TRIGGER_CHECKPOINT_ONLY = "checkpoint_only"
        const val TRIGGER_OVERFLOW = "overflow_recovery"
        const val SOURCE_PROVIDER = "provider"
        const val SOURCE_CONFIG = "config"
        const val SOURCE_UNKNOWN = "unknown"
    }
}
