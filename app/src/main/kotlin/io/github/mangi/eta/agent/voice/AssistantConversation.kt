package io.github.mangi.eta.agent.voice

/**
 * 个人助理的固定会话。
 *
 * 浮层、通知与侧栏「特权对话」区共用同一条会话 id：从任何入口进来看到的都是同一份记录，
 * 不按来源哈希分家，也不会因为入口不同而分裂成两条历史。
 */
internal object AssistantConversation {
    const val ID = "eta_assistant"
}
