package io.github.mangi.eta.agent.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import io.github.mangi.eta.agent.model.provider.AgentModelClient

/** 上下文替换与 transcript 增量独立交付，摘要正文不进入事件流。 */
@Serializable
internal data class AgentContextSnapshot(
    val version: Int = 1,
    val operationId: String,
    val messages: List<AgentModelClient.ConversationMessage>,
    val coveredUserTurns: Int = 0,
    val consumedUserTurns: Int = 0,
    val consumedSupplementCount: Int = 0,
    val consumedTranscriptMessages: Int? = null,
    /**
     * 最近一次压缩的来源元数据。null 表示该快照没有经过压缩（或旧版本快照）。
     * 只是追溯信息，不是原始记录；源文本仍由 transcript/归档持有。
     */
    val compaction: AgentCompactionSourceMeta? = null,
) {
    fun encode(): String = codec.encodeToString(this)

    companion object {
        private val codec = Json { ignoreUnknownKeys = true; encodeDefaults = false }
        fun decode(raw: String?): AgentContextSnapshot? {
            if (raw.isNullOrBlank()) return null
            return codec.decodeFromString<AgentContextSnapshot>(raw).let { snapshot ->
                require(snapshot.version == 1 && snapshot.operationId.isNotBlank())
                // 坏来源元数据只丢元数据，不丢消息：旧快照与降级恢复都必须还能用。
                if (snapshot.compaction?.isValid == false) snapshot.copy(compaction = null) else snapshot
            }
        }
    }
}

/**
 * 一次压缩投影的可追溯来源。
 *
 * 故意保持窄：只记切点位置、折叠/保留条数与摘要版本，不复制消息内容。
 * 字段不自洽（版本越界、切点为负、折叠/保留数矛盾）时整块作废，消息本体照旧保留——
 * 宁可少一份追溯信息，也不要让坏元数据拦住可用快照。
 */
@Serializable
internal data class AgentCompactionSourceMeta(
    val archiveId: String = "",
    val sourceEndIndex: Int = 0,
    val foldedMessages: Int = 0,
    val retainedMessages: Int = 0,
    val coveredUserTurns: Int = 0,
    val summaryThroughUserTurn: Int = 0,
    val generatorVersion: Int = SOURCE_VERSION,
    /** 折叠源首尾消息 id；两者要么都有要么都没有。 */
    val sourceFirstMessageId: String = "",
    val sourceLastMessageId: String = "",
    /** 该摘要覆盖的用户轮次消息 id（逗号分隔）。 */
    val coveredTurnIds: String = "",
) {
    val isValid: Boolean
        get() = archiveId.isNotBlank() &&
            sourceEndIndex >= 0 &&
            foldedMessages >= 0 &&
            retainedMessages >= 0 &&
            coveredUserTurns >= 0 &&
            summaryThroughUserTurn >= coveredUserTurns &&
            generatorVersion in 1..SOURCE_VERSION &&
            (sourceFirstMessageId.isBlank() == sourceLastMessageId.isBlank())

    companion object {
        const val SOURCE_VERSION = 1
    }
}
