package io.github.mangi.eta.agent.memory

import io.github.mangi.eta.data.model.MemoryEntry
import io.github.mangi.eta.data.model.MemoryKind
import io.github.mangi.eta.data.model.MemorySource
import io.github.mangi.eta.data.repository.MemoryRepository

/** 一次注入的结果：文本上下文 + 本次真正用到的条目（用于回写命中记录）。 */
internal data class MemoryInjection(
    val context: AgentMemoryContext,
    val hitIds: List<String>,
)

/**
 * 把条目化的记忆组装成注入系统提示的文本。
 *
 * 三段：授权与约束 / 关于用户 / 当前相关。
 * - 前两段是长期背景，始终注入（它们是规矩和身份，不随对话变化）。
 * - 第三段按当前意图召回，只在相关时出现。
 *
 * `taboo` 不展示：它不是知识，是闸。展示出来等于把「不许提的事」写进正文。
 */
internal object MemoryInjectionBuilder {

    private const val RECENT_HIT_DAYS = 7L
    private const val RECENT_HIT_LIMIT = 20
    private const val FTS_LIMIT = 20
    private const val DAY_MS = 86_400_000.0

    suspend fun build(
        repository: MemoryRepository,
        contextWindow: Int?,
        query: String? = null,
    ): MemoryInjection {
        val active = runCatching { repository.active() }.getOrNull().orEmpty()
        if (active.isEmpty()) {
            return MemoryInjection(AgentMemoryContextBuilder.empty(contextWindow), emptyList())
        }
        // taboo 不只是「自己不被展示」，它要挡掉相关内容：
        // 读取流程 ① 取禁忌构建过滤集合，④ 用它过滤召回结果。
        val taboos = active.filter { it.kind == MemoryKind.TABOO }
        val all = active
            .filterNot { it.kind == MemoryKind.TABOO }
            .filterNot { blockedByTaboo(it, taboos) }

        val budget = AgentMemoryContextBuilder.coreBudgetChars(contextWindow)
        val now = System.currentTimeMillis()

        // 三路召回，按 id 去重。
        val recalled = LinkedHashMap<String, MemoryEntry>()
        if (!query.isNullOrBlank()) {
            // A. subject 精确：条目主题词出现在当前输入里
            all.filter { subjectMatches(it, query) }.forEach { recalled[it.id] = it }
            // B. 全文：FTS5 MATCH
            runCatching { repository.search(query, FTS_LIMIT) }
                .getOrNull()
                .orEmpty()
                .filterNot { it.kind == MemoryKind.TABOO }
                .forEach { recalled[it.id] = it }
        }
        // C. 最近命中：近 7 天被用过且置信度够
        runCatching {
            repository.recentlyHit(now - (RECENT_HIT_DAYS * 86_400_000L), RECENT_HIT_LIMIT)
        }.getOrNull().orEmpty().forEach { recalled[it.id] = it }

        // 长期背景：规矩与身份，始终注入。
        val rules = all.filter { it.kind == MemoryKind.AUTHORIZATION || it.kind == MemoryKind.CONSTRAINT }
        val aboutUser = all.filter { isAboutUser(it) }
        // 当前相关：召回到的、且不属于上面两段的。
        val background = (rules + aboutUser).mapTo(mutableSetOf()) { it.id }
        val relevant = recalled.values
            .filter { it.id !in background }
            .sortedByDescending { score(it, now) }

        val body = StringBuilder()
        var truncated = false
        val included = mutableListOf<String>()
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
                included += entry.id
            }
        }
        appendGroup("授权与约束", rules.sortedByDescending { score(it, now) })
        appendGroup("关于用户", aboutUser.sortedByDescending { score(it, now) })
        appendGroup("当前相关", relevant)

        val content = body.toString().trim()
        if (content.isBlank()) {
            return MemoryInjection(AgentMemoryContextBuilder.empty(contextWindow), emptyList())
        }
        return MemoryInjection(
            context = AgentMemoryContext(
                enabled = true,
                revision = revisionOf(all),
                byteSize = content.length * 2,
                coreContent = content,
                coreTruncated = truncated,
                headingIndex = "",
                coreBudgetChars = budget,
            ),
            hitIds = included,
        )
    }

    /**
     * 召回打分：来源 0.5 + 置信度 0.3 + 时效 0.2。
     * 用户亲口说的比模型推的重，越新越靠前。
     */
    internal fun score(entry: MemoryEntry, now: Long): Double {
        val days = ((now - entry.updatedAt).coerceAtLeast(0)) / DAY_MS
        val recency = 1.0 / (1.0 + days / 30.0)
        return 0.5 * sourceWeight(entry.source) + 0.3 * entry.confidence + 0.2 * recency
    }

    private fun sourceWeight(source: MemorySource): Double = when (source) {
        MemorySource.USER -> 1.0
        MemorySource.TOOL -> 0.9
        MemorySource.IMPORT -> 0.8
        MemorySource.MODEL -> 0.6
    }

    /** 命中禁忌主题或禁忌内容的条目，读取时整体剔除。 */
    private fun blockedByTaboo(entry: MemoryEntry, taboos: List<MemoryEntry>): Boolean =
        taboos.any { taboo ->
            val topic = taboo.subject.substringAfter(':', "").trim()
            val hitTopic = topic.isNotBlank() &&
                (entry.subject.contains(topic) || entry.content.contains(topic))
            val hitContent = taboo.content.isNotBlank() && entry.content.contains(taboo.content)
            hitTopic || hitContent
        }

    /** subject 的冒号后半段出现在当前输入里，就算相关（app:微信 → 输入含「微信」）。 */
    private fun subjectMatches(entry: MemoryEntry, query: String): Boolean {
        val key = entry.subject.substringAfter(':', "").trim()
        return key.isNotBlank() && query.contains(key, ignoreCase = true)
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
