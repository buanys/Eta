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

/**
 * 一次注入的结果。
 *
 * 拆成两块是为了缓存：
 * - [context] 进系统提示，**只放规矩**（授权 / 约束）。它只在用户改规矩时变化，
 *   其余时间字节完全一致，前缀缓存才守得住。
 * - [runtime] 跟随本轮用户消息，放画像与召回结果。它本来就每轮不同，
 *   放在历史之后不破坏任何已缓存的前缀。
 *
 * 反过来放（全塞系统提示）的话，系统提示一变，它后面的技能、历史、本轮提问
 * 全部失配——等于每轮重算整段历史。
 */
internal data class MemoryInjection(
    val context: AgentMemoryContext,
    val items: List<MemoryInjectionItem>,
    val runtime: String = "",
) {
    /** 库里有没有东西可注入。决定要不要回落到 Markdown 快照。 */
    val hasContent: Boolean
        get() = context.coreContent.isNotBlank() || runtime.isNotBlank()
}

/**
 * 把条目化的记忆组装成注入文本。
 *
 * 分两段：`build` 负责取数（查库），`assemble` 是纯函数——
 * 它只依赖传入的条目和当前时间，不碰数据库、不碰 Android API。
 * 拆开是为了评测集能在纯 JVM 单测里跑（这台机器上 Robolectric 跑不了）。
 *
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

    /** 跟随用户消息的补丁上限：它是每轮未缓存的字节，越短越省。 */
    private const val RUNTIME_BUDGET_CHARS = 2_000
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
     * 纯函数：条目 + 本次检索命中的候选 → 注入结果。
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

        // 规矩段进系统提示，必须逐字节稳定：排序只依赖条目自身，
        // 不能用会随时间变化的分数，否则每轮排序变化都会废掉前缀缓存。
        val rules = all
            .filter { it.kind == MemoryKind.AUTHORIZATION || it.kind == MemoryKind.CONSTRAINT }
            .sortedWith(compareBy({ kindRank(it.kind) }, { it.createdAt }, { it.id }))
        val profile = all.filter { isAboutUser(it) }
            .sortedByDescending { score(it, now) }
            .take(PROFILE_LIMIT)
        val background = profile.mapTo(mutableSetOf()) { it.id }
        val visible = all.mapTo(HashSet()) { it.id }
        val relevant = recalled.values
            .filter { it.id in visible }
            .filter { it.id !in background }
            .sortedByDescending { score(it, now) }

        val included = mutableListOf<MemoryInjectionItem>()
        var rulesTruncated = false
        val rulesBody = StringBuilder()
        appendGroup(rulesBody, rules, budget, included) { rulesTruncated = true }

        val runtimeBody = StringBuilder()
        var runtimeTruncated = false
        appendGroup(runtimeBody, profile, RUNTIME_BUDGET_CHARS, included) { runtimeTruncated = true }
        appendGroup(runtimeBody, relevant, RUNTIME_BUDGET_CHARS, included) { runtimeTruncated = true }

        val runtime = runtimeBody.toString().trim()
        val core = rulesBody.toString().trim()
        if (core.isBlank() && runtime.isBlank()) {
            return MemoryInjection(AgentMemoryContextBuilder.empty(contextWindow), emptyList())
        }
        return MemoryInjection(
            context = AgentMemoryContext(
                enabled = true,
                revision = revisionOf(all),
                byteSize = core.length * 2,
                coreContent = core,
                coreTruncated = rulesTruncated,
                headingIndex = "",
                coreBudgetChars = budget,
            ),
            items = included,
            runtime = buildString {
                if (runtime.isNotBlank()) {
                    appendLine("<memory_context>")
                    appendLine(runtime)
                    if (runtimeTruncated) appendLine("[记忆超出补丁预算，按需调用 memory_search 检索]")
                    append("</memory_context>")
                }
            },
        )
    }

    /**
     * 追加一组条目。超过预算就停，并把「被截断」告诉调用方。
     *
     * 按「将要追加的长度」判断，否则单条长内容会把总量顶出预算。
     */
    private inline fun appendGroup(
        target: StringBuilder,
        group: List<MemoryEntry>,
        budget: Int,
        included: MutableList<MemoryInjectionItem>,
        onTruncated: () -> Unit,
    ) {
        if (group.isEmpty()) return
        for (entry in group) {
            val cost = entry.content.length + 4
            if (target.length + cost > budget) {
                onTruncated()
                break
            }
            target.append("- ").append(entry.content)
            if (entry.kind == MemoryKind.INFERENCE) target.append("（推断）")
            target.append('\n')
            included += MemoryInjectionItem(entry.id, entry.content)
        }
    }

    /** 规矩段的排序权重：授权在前、约束在后，同 kind 按创建时间。 */
    private fun kindRank(kind: MemoryKind): Int = when (kind) {
        MemoryKind.AUTHORIZATION -> 0
        MemoryKind.CONSTRAINT -> 1
        else -> 2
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

    /** 关于人的事实与偏好进画像段，其他（app / place / topic）归「当前相关」。 */
    private fun isAboutUser(entry: MemoryEntry): Boolean {
        if (entry.kind != MemoryKind.FACT && entry.kind != MemoryKind.PREFERENCE) return false
        val subject = entry.subject
        return subject == "user" || subject == "device" || subject.startsWith("person:")
    }

    /** 任一事实变了就换 revision，便于排查「注入没刷新」。 */
    private fun revisionOf(entries: List<MemoryEntry>): String {
        val latest = entries.maxOfOrNull { it.updatedAt } ?: 0L
        val sum = entries.sumOf { it.revision }
        return "entries-${entries.size}-$latest-$sum"
    }
}
