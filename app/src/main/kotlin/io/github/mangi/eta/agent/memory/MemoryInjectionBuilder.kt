package io.github.mangi.eta.agent.memory

import io.github.mangi.eta.data.model.MemoryEntry
import io.github.mangi.eta.data.model.MemoryKind
import io.github.mangi.eta.data.model.MemorySource
import io.github.mangi.eta.data.repository.MemoryRepository

/** 一条被注入进上下文的记忆，留着 run 结束后判定「有没有真的用到」。 */
internal data class MemoryInjectionItem(
    val id: String,
    val content: String,
)

/** 一次注入的结果：文本上下文 + 本次注入了哪些条目。 */
internal data class MemoryInjection(
    val context: AgentMemoryContext,
    val items: List<MemoryInjectionItem>,
)

/**
 * 把条目化的记忆组装成注入系统提示的文本。
 *
 * 分两段：`build` 负责取数（查库），`assemble` 是纯函数——
 * 它只依赖传入的条目和当前时间，不碰数据库、不碰 Android API。
 * 拆开是为了评测集能在纯 JVM 单测里跑（这台机器上 Robolectric 跑不了）。
 *
 * 三段：授权与约束 / 关于用户 / 当前相关。
 * `taboo` 不展示：它不是知识，是闸。展示出来等于把「不许提的事」写进正文。
 *
 * 这里只负责「注入什么」。命中记在 run 结束后由 [MemoryUsageJudge] 判定，
 * 注入本身不算使用。
 */
internal object MemoryInjectionBuilder {

    /** C 路「最近使用」的窗口，与第八节的衰减常数一致。 */
    private const val RECENT_HIT_DAYS = 30L
    private const val RECENT_HIT_LIMIT = 20
    private const val FTS_LIMIT = 20

    /** 「关于用户」的条数上限：身份要常驻，但不能把预算吃光。 */
    private const val PROFILE_LIMIT = 12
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
        val now = System.currentTimeMillis()
        val candidates = mutableListOf<MemoryEntry>()
        if (!query.isNullOrBlank()) {
            runCatching { repository.search(query, FTS_LIMIT) }
                .getOrNull().orEmpty()
                .filterNot { it.kind == MemoryKind.TABOO }
                .let { candidates += it }
        }
        runCatching {
            repository.recentlyHit(now - (RECENT_HIT_DAYS * 86_400_000L), RECENT_HIT_LIMIT)
        }.getOrNull().orEmpty().let { candidates += it }
        return assemble(active, candidates, contextWindow, now, query)
    }

    /**
     * 纯函数：条目 + 本次检索命中的候选 → 注入文本。
     *
     * `candidates` 是 B / C 两路的结果（全文检索、最近使用），A 路（subject
     * 命中）在这里自己算。三条路按 id 去重。
     */
    internal fun assemble(
        active: List<MemoryEntry>,
        candidates: List<MemoryEntry>,
        contextWindow: Int?,
        now: Long,
        query: String? = null,
    ): MemoryInjection {
        if (active.isEmpty()) {
            return MemoryInjection(AgentMemoryContextBuilder.empty(contextWindow), emptyList())
        }
        // taboo 不只是「自己不被展示」，它要挡掉相关内容：
        // 读取流程 ① 取禁忌构建过滤集合，④ 用它过滤召回结果。
        val taboos = active.filter { it.kind == MemoryKind.TABOO }
        val all = active
            .filterNot { it.kind == MemoryKind.TABOO }
            .filterNot { blockedByTaboo(it, taboos) }
            // 到期失效与逻辑遗忘：不再主动出现，但条目还在，问到仍能搜到。
            .filterNot { it.expiredAt(now) }
            .filterNot { MemoryStrength.forgotten(it, now) }

        val budget = AgentMemoryContextBuilder.coreBudgetChars(contextWindow)
        val recalled = LinkedHashMap<String, MemoryEntry>()
        if (!query.isNullOrBlank()) {
            // A. subject 精确：条目主题词出现在当前输入里
            all.filter { subjectMatches(it, query) }.forEach { recalled[it.id] = it }
        }
        candidates.forEach { recalled[it.id] = it }

        // 长期背景：规矩与身份，始终注入。身份段要封顶——不封的话
        // 事实与偏好一多就把预算吃光，「当前相关」永远轮不到。
        val rules = all.filter { it.kind == MemoryKind.AUTHORIZATION || it.kind == MemoryKind.CONSTRAINT }
        val aboutUser = all.filter { isAboutUser(it) }
            .sortedByDescending { score(it, now) }
            .take(PROFILE_LIMIT)
        // 当前相关：召回到的、且不属于上面两段的。
        // 必须再过一遍 all：检索是直接查库的，没经过「过期 / 逻辑遗忘」的过滤。
        val visible = all.mapTo(HashSet()) { it.id }
        val background = (rules + aboutUser).mapTo(mutableSetOf()) { it.id }
        val relevant = recalled.values
            .filter { it.id in visible }
            .filter { it.id !in background }
            .sortedByDescending { score(it, now) }

        val body = StringBuilder()
        var truncated = false
        val included = mutableListOf<MemoryInjectionItem>()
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
                included += MemoryInjectionItem(entry.id, entry.content)
            }
        }
        appendGroup("授权与约束", rules.sortedByDescending { score(it, now) })
        appendGroup("关于用户", aboutUser)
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
            items = included,
        )
    }

    /**
     * 召回打分：来源 0.35 + 置信度 0.25 + 重要性 0.20 + 强度 0.10 + 时效 0.10。
     * 用户亲口说的比模型推的重，久不用的自然沉底。
     */
    internal fun score(entry: MemoryEntry, now: Long): Double {
        val days = ((now - entry.updatedAt).coerceAtLeast(0)) / DAY_MS
        val recency = 1.0 / (1.0 + days / 30.0)
        // 强度上限是 2.0（被反复用到），归一化到 0–1，免得压过其他项。
        val strength = MemoryStrength.current(entry, now).coerceIn(0.0, 1.0)
        return 0.35 * sourceWeight(entry.source) +
            0.25 * entry.confidence +
            0.20 * entry.importance +
            0.10 * strength +
            0.10 * recency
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
