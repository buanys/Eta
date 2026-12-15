package io.github.mangi.eta.agent.context

import io.github.mangi.eta.agent.model.AgentMessage
import io.github.mangi.eta.agent.model.AgentUserContentPart

/**
 * 把显式约束投影进当前请求，并在压缩候选提交前核对它们还在。
 *
 * 投影放在用户消息正文之前（与记忆召回同一位置），不进系统前缀，避免破坏缓存。
 * 这里只做确定性字符串比对，不解释语义——模型里的要求是“验证有来源、能对得上”，
 * 不是“猜用户想说什么”。
 */
internal object ContextConstraintProjection {

    const val BLOCK_OPEN = "<explicit_constraints>"
    const val BLOCK_CLOSE = "</explicit_constraints>"

    /** 没有约束返回空串，调用方不用额外判断。 */
    fun render(constraints: List<String>): String {
        val items = constraints.map { it.trim() }.filter { it.isNotEmpty() }
        if (items.isEmpty()) return ""
        return buildString {
            append(BLOCK_OPEN).append('\n')
            items.forEach { append("- ").append(it).append('\n') }
            append(BLOCK_CLOSE).append("\n\n")
        }
    }

    fun prepend(prompt: String, constraints: List<String>): String {
        val block = render(constraints)
        return if (block.isEmpty()) prompt else block + prompt
    }

    /** 返回候选里已经找不到原文的约束（按出现顺序）。空列表表示全部保留。 */
    fun missingIn(messages: List<AgentMessage>, constraints: List<String>): List<String> {
        val items = constraints.map { it.trim() }.filter { it.isNotEmpty() }
        if (items.isEmpty()) return emptyList()
        val haystack = messages.joinToString("\n") { it.plainText() }
        return items.filterNot { haystack.contains(it) }
    }

    private fun AgentMessage.plainText(): String = when (this) {
        is AgentMessage.User -> plainText() +
            parts.filterIsInstance<AgentUserContentPart.Text>().joinToString(" ") { it.text }
        is AgentMessage.Assistant -> textContent
        is AgentMessage.ToolResult -> content
        is AgentMessage.System -> content
    }

    /** 约束在候选里是否逐字保留；missingIn 为空即通过。 */
    fun verify(messages: List<AgentMessage>, constraints: List<String>): Boolean =
        missingIn(messages, constraints).isEmpty()
}
