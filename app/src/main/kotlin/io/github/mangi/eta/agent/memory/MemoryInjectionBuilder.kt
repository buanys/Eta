package io.github.mangi.eta.agent.memory

import io.github.mangi.eta.data.model.MemoryEntry
import io.github.mangi.eta.data.model.MemoryKind
import io.github.mangi.eta.data.model.MemorySource
import io.github.mangi.eta.data.repository.MemoryRepository

/**
 * 把条目化的记忆组装成注入系统提示的文本。
 *
 * 三段：授权与约束 / 关于用户 / 当前相关。分组的理由不是好看，是用途不同——
 * 前两段是长期背景，第三段随对话变化，混在一起模型分不清哪些是规矩、哪些是线索。
 *
 * `taboo` 不展示：它不是知识，是闸。展示出来等于把「不许提的事」写进正文。
 */
internal object MemoryInjectionBuilder {

    suspend fun build(repository: MemoryRepository, contextWindow: Int?): AgentMemoryContext {
        val entries = runCatching { repository.active().filterNot { it.kind == MemoryKind.TABOO } }
            .getOrNull()
            .orEmpty()
        if (entries.isEmpty()) return AgentMemoryContextBuilder.empty(contextWindow)

        val budget = AgentMemoryContextBuilder.coreBudgetChars(contextWindow)
        val ordered = entries.sortedWith(
            compareByDescending<MemoryEntry> { it.confidence }.thenByDescending { it.updatedAt },
        )

        val rules = ordered.filter { it.kind == MemoryKind.AUTHORIZATION || it.kind == MemoryKind.CONSTRAINT }
        val aboutUser = ordered.filter { isAboutUser(it) }
        val relevant = ordered.filter { it !in rules && it !in aboutUser }

        val body = StringBuilder()
        var truncated = false
        fun appendGroup(title: String, group: List<MemoryEntry>) {
            if (group.isEmpty() || body.length >= budget) return
            body.append("## ").append(title).append('\n')
            for (entry in group) {
                // 按「将要追加的长度」判断，否则单条长内容会把总量顶出预算。
                val cost = entry.content.length + 4
                if (body.length + cost > budget) {
                    truncated = true
                    break
                }
                body.append("- ").append(entry.content)
                if (entry.kind == MemoryKind.INFERENCE) body.append("（推断）")
                body.append('\n')
            }
        }
        appendGroup("授权与约束", rules)
        appendGroup("关于用户", aboutUser)
        appendGroup("当前相关", relevant)

        val content = body.toString().trim()
        if (content.isBlank()) return AgentMemoryContextBuilder.empty(contextWindow)

        return AgentMemoryContext(
            enabled = true,
            revision = revisionOf(entries),
            byteSize = content.length * 2,
            coreContent = content,
            coreTruncated = truncated,
            headingIndex = "",
            coreBudgetChars = budget,
        )
    }

    /** 关于人的事实与偏好进「关于用户」，其他（app / place / topic）归「当前相关」。 */
    private fun isAboutUser(entry: MemoryEntry): Boolean {
        if (entry.kind != MemoryKind.FACT && entry.kind != MemoryKind.PREFERENCE) return false
        val subject = entry.subject
        return subject == "user" || subject == "device" || subject.startsWith("person:")
    }

    /** 任一事实变了就换 revision，避免注入内容被旧的 pin 缓存挡住。 */
    private fun revisionOf(entries: List<MemoryEntry>): String {
        val latest = entries.maxOfOrNull { it.updatedAt } ?: 0L
        val sum = entries.sumOf { it.revision }
        return "entries-${entries.size}-$latest-$sum"
    }
}
