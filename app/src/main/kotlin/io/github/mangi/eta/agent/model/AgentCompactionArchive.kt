package io.github.mangi.eta.agent.model

/**
 * 一次压缩折叠的归档描述：只带来源指针和摘要，不带原文。
 *
 * 由 `AgentContextSession` 在压缩提交成功、活动投影已替换之后发出，
 * 持久化失败不得影响已经成功的回答。
 */
internal data class AgentCompactionArchive(
    val archiveId: String,
    val summary: String,
    val cursorStart: Int,
    val cursorEnd: Int,
    val coveredUserTurns: Int,
    val sourceMessageCount: Int,
    /** 折叠源里第一条/最后一条带 id 的消息；没有 id 时留空，不编造。 */
    val sourceFirstMessageId: String = "",
    val sourceLastMessageId: String = "",
    /** 摘要器/格式版本，便于以后重建或核对。 */
    val generatorVersion: Int = 1,
    /** 折叠覆盖的用户轮次消息 id（逗号分隔）。 */
    val coveredTurnIds: String = "",
)
