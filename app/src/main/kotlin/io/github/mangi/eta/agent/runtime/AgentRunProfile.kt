package io.github.mangi.eta.agent.runtime

import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeWire
import io.github.mangi.eta.agent.voice.AssistantConversation

/**
 * 一次 run 的产品策略。
 *
 * 三条入口（App 聊天、语音助理、定时任务）共用同一套执行内核，差异只在这里：
 * 上下文怎么压、记忆存哪、给哪些工具、什么人格。
 *
 * 分叉只发生在 [resolve] 一处，其余代码路径唯一。字段先与原硬编码值保持一致，
 * 阶段 2 起逐步让助理线偏离。
 */
internal class AgentRunProfile(
    /** 稳定标识，用于日志与轨迹。 */
    val id: String,
    /** 上下文策略标识，阶段 4 由 AgentAssistantContextPolicy 接管。 */
    val contextProfile: String,
    /** 记忆作用域，阶段 2 用于选择独立的记忆文件。 */
    val memoryScope: String,
    /** 工具集标识，阶段 3 用于选择精简 catalog。 */
    val toolProfile: String,
) {
    companion object {
        /** App 聊天：多会话、全量工具、共用记忆，行为与现状一致。 */
        val CHAT = AgentRunProfile(
            id = "chat",
            contextProfile = "chat",
            memoryScope = "main",
            toolProfile = "full",
        )

        /** 语音助理：单窗口，后续按单对话架构演进。 */
        val ASSISTANT = AgentRunProfile(
            id = "assistant",
            contextProfile = "assistant",
            memoryScope = "assistant",
            toolProfile = "assistant",
        )

        /** 定时任务：无人值守，行为与现状一致。 */
        val TASK = AgentRunProfile(
            id = "task",
            contextProfile = "chat",
            memoryScope = "main",
            toolProfile = "full",
        )

        /**
         * 唯一的按来源分叉点。
         *
         * 除了语音交接，**固定 id 的助理会话也算助理线**——之前只认语音，
         * 侧栏那个助理对话里打字全被当成普通聊天，人格那条链整条没跑过。
         *
         * 未知来源一律按聊天处理：宁可沿用既有行为，也不要因为协议缺字段
         * 掉进一个没配置过的策略。
         */
        fun resolve(source: String?, conversationId: String? = null): AgentRunProfile = when {
            source == AgentRuntimeWire.ETA_VOICE_HANDOFF_SOURCE -> ASSISTANT
            source == AgentRuntimeWire.SCHEDULED_TASK_HANDOFF_SOURCE -> TASK
            conversationId == null -> CHAT
            conversationId == AssistantConversation.ID -> ASSISTANT
            conversationId.startsWith(AssistantConversation.ID) -> ASSISTANT
            else -> CHAT
        }
    }
}
