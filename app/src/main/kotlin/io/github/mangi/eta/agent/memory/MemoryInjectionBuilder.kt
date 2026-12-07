package io.github.mangi.eta.agent.memory

import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.data.model.MemoryClass
import io.github.mangi.eta.data.model.MemoryEntry
import io.github.mangi.eta.data.model.MemoryKind
import io.github.mangi.eta.data.model.MemorySource
import io.github.mangi.eta.data.model.memoryClass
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
    /**
     * 本轮入选条目的归一化融合分（0..1）。
     *
     * 不是给展示用的，是赫布边的输入：这一轮一起被想起来的两条，
     * 之间该长一条边。归一化之后「两条都很重要」才等价于「乘积够大」。
     */
    val activations: Map<String, Double> = emptyMap(),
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

    /** 图臂：词法前 18 条作种子，2 跳，单节点扇出截到 200。 */
    private const val GRAPH_SEEDS = 18
    private const val GRAPH_HOPS = 2
    private const val GRAPH_MAX_DEGREE = 200

    /** 融合后的召回上限。到不了预算那一步再截，MMR 也算得动。 */
    private const val RELEVANT_LIMIT = 40

    /** MMR 去冗余：λ 越大越看分数，阈值以上的近似重复直接丢。 */
    private const val MMR_LAMBDA = 0.7
    private const val MMR_THRESHOLD = 0.85

    /** 融合权重：词法/图 0.55 + 激活 0.30 + 留存 0.15。 */
    private const val SOURCE_WEIGHT = 0.55
    private const val ACT_WEIGHT = 0.30
    private const val RETENTION_WEIGHT = 0.15

    /** 画像条数：身份与稳定偏好恒定置顶 3 条，再多就会挤掉真正相关的召回。 */
    private const val PROFILE_TOP = 3

    /** 跟随用户消息的补丁上限：它是每轮未缓存的字节，越短越省。 */
    private const val RUNTIME_BUDGET_CHARS = 2_000
    private const val DAY_MS = 86_400_000.0

    /**
     * 取数，凑齐四臂。
     *
     * - 词法：[MemoryRepository.search] 的顺序就是分数，第 0 条 1.0，最后一条 1/size。
     * - 图：词法前 [GRAPH_SEEDS] 条作种子，沿边扩散 [GRAPH_HOPS] 跳。
     * - 激活与画像：[assemble] 里算，前者靠 `importance × 留存率`，后者按 kind。
     *
     * `recentlyHit` 与 subject 匹配没有词法分，按 0 处理——它们是「顺带想起」，
     * 不是「这次问到的」。历史上它们排在召回前面，现在只加分不抢位。
     */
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
        var sourceScores: Map<String, Double> = emptyMap()
        if (!query.isNullOrBlank()) {
            val lexical = runCatching { repository.search(query, FTS_LIMIT) }
                .getOrNull().orEmpty()
                .filterNot { it.kind == MemoryKind.TABOO }
            candidates += lexical
            val lexicalScores = orderedScores(lexical)
            // 图臂挂了不影响召回：没有种子或没有边时它本来就是空的。
            val spread = runCatching { graphSpread(repository, lexical, lexicalScores) }
                .getOrNull().orEmpty()
            if (spread.isNotEmpty()) {
                val byId = active.associateBy { it.id }
                spread.keys.mapNotNullTo(candidates) { byId[it] }
            }
            sourceScores = mergeScores(lexicalScores, spread)
        }
        runCatching {
            repository.recentlyHit(now - (RECENT_HIT_DAYS * 86_400_000L), RECENT_HIT_LIMIT)
        }.getOrNull().orEmpty().let { candidates += it }
        val injection = assemble(active, candidates, contextWindow, now, query, sourceScores)
        recordCoactivation(repository, injection, active)
        return injection
    }

    /**
     * 本轮一起入选的条目之间长赫布边。
     *
     * 规矩类不参与：它每轮都在系统提示里，等于每轮都被激活，连出来只会是
     * 「所有规矩两两相连」的噪声，不说明任何联想关系。
     *
     * 边写失败不能把注入带下水——少一条联想远好过这一轮没有记忆。
     */
    private suspend fun recordCoactivation(
        repository: MemoryRepository,
        injection: MemoryInjection,
        active: List<MemoryEntry>,
    ) {
        if (injection.activations.size < 2) return
        val kindOf = active.associate { it.id to it.kind }
        val activations = injection.activations
            .filterKeys { kindOf[it]?.memoryClass != MemoryClass.RULE }
        runCatching { repository.recordCoactivation(activations) }
            .onFailure(::logEdgeFailure)
    }

    /** 日志本身也不能抛：纯 JVM 单测里 `android.util.Log` 是未实现的桩。 */
    private fun logEdgeFailure(error: Throwable) {
        runCatching { AndroidAgentLogger.warn("记忆共激活写边失败：${error.message}") }
    }

    /**
     * 纯函数：条目 + 本次检索命中的候选 → 注入结果。
     *
     * `candidates` 是词法臂与「最近使用」的结果，A 路（subject 命中）在这里自己算，
     * 各臂按 id 去重。
     *
     * [sourceScores] 是「来源臂分」：词法顺序分与图扩散分取大者。传 null 表示
     * 调用方没算（只有直接调本函数的测试会这样），此时按候选顺序给分。
     */
    internal fun assemble(
        active: List<MemoryEntry>,
        candidates: List<MemoryEntry>,
        contextWindow: Int?,
        now: Long,
        query: String? = null,
        sourceScores: Map<String, Double>? = null,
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
        // 四臂改造不碰这里——规矩的排序逻辑一行没动。
        val rules = all
            .filter { it.kind == MemoryKind.AUTHORIZATION || it.kind == MemoryKind.CONSTRAINT }
            .sortedWith(compareBy({ kindRank(it.kind) }, { it.createdAt }, { it.id }))
        val profile = all.filter { isAboutUser(it) }
            .sortedByDescending { score(it, now) }
            .take(PROFILE_TOP)
        val background = profile.mapTo(mutableSetOf()) { it.id }
        val visible = all.mapTo(HashSet()) { it.id }

        // 融合只在「被召回到的条目」之间比：画像和规矩另有自己的位置，
        // 让它们参与排序会把召回结果整体压下去。
        val scores = sourceScores ?: orderedScores(candidates)
        val pool = recalled.values
            .filter { it.id in visible }
            .filter { it.id !in background }
        val maxSource = pool.maxOfOrNull { scores[it.id] ?: 0.0 } ?: 0.0
        val maxActivation = pool.maxOfOrNull { activation(it, now) } ?: 0.0
        val fused = pool.associate { it.id to fuse(it, scores[it.id] ?: 0.0, now, maxSource, maxActivation) }
        val poolById = pool.associateBy { it.id }
        // MMR 去冗余只作用于召回段：同一件事的两种说法留一条就够了，
        // 画像条目本来就该常驻，不能被相似度挤掉。
        val relevant = MemoryEdgeMath.mmrSelect(
            candidates = pool
                .sortedWith(compareByDescending<MemoryEntry> { fused[it.id] ?: 0.0 }.thenBy { it.id })
                .map { Scored(it.id, it.content, fused[it.id] ?: 0.0) },
            limit = RELEVANT_LIMIT,
            lambda = MMR_LAMBDA,
            threshold = MMR_THRESHOLD,
        ).mapNotNull { poolById[it.id] }

        val included = mutableListOf<MemoryInjectionItem>()
        var rulesTruncated = false
        val rulesBody = StringBuilder()
        appendGroup(rulesBody, rules, budget, included) { rulesTruncated = true }

        val runtimeBody = StringBuilder()
        var runtimeTruncated = false
        // 画像段固定在最前：这 3 条是「关于用户」的常驻背景，先占位再填召回，
        // 预算不够时被截掉的是召回结果而不是身份。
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
            activations = activationsOf(included, all, scores, now, maxSource, maxActivation),
        )
    }

    /**
     * 入选条目的归一化融合分，按本轮最高分归一到 0..1。
     *
     * 规矩与画像也在这个表里：它们同样是本轮被激活的记忆。
     * 该不该连边由调用方按 [MemoryClass] 判断，不在这里提前砍。
     */
    private fun activationsOf(
        included: List<MemoryInjectionItem>,
        all: List<MemoryEntry>,
        scores: Map<String, Double>,
        now: Long,
        maxSource: Double,
        maxActivation: Double,
    ): Map<String, Double> {
        if (included.isEmpty()) return emptyMap()
        val byId = all.associateBy { it.id }
        val fused = included.mapNotNull { item ->
            byId[item.id]?.let {
                item.id to fuse(it, scores[item.id] ?: 0.0, now, maxSource, maxActivation)
            }
        }
        val peak = fused.maxOfOrNull { it.second } ?: 0.0
        if (peak <= 0.0) return fused.associate { (id, _) -> id to 0.0 }
        return fused.associate { (id, value) -> id to (value / peak).coerceIn(0.0, 1.0) }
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

    /**
     * 图臂：以词法前 [GRAPH_SEEDS] 条为种子，沿边扩散 [GRAPH_HOPS] 跳。
     *
     * 分数 `父分 × 边权 × γ^hop`，同一节点被多条路径走过只留最高的那条。
     * 单节点扇出超过 [GRAPH_MAX_DEGREE] 只走权重最高的那些——枢纽节点
     * （比如「用户」）连着半个库，不截断的话一次扩散就是全量扫描。
     */
    private suspend fun graphSpread(
        repository: MemoryRepository,
        lexical: List<MemoryEntry>,
        lexicalScores: Map<String, Double>,
    ): Map<String, Double> {
        var frontier: Map<String, Double> = lexical.take(GRAPH_SEEDS)
            .mapNotNull { entry -> lexicalScores[entry.id]?.let { entry.id to it } }
            .toMap()
        if (frontier.isEmpty()) return emptyMap()
        val spread = mutableMapOf<String, Double>()
        for (hop in 1..GRAPH_HOPS) {
            val edges = runCatching { repository.edgesTouching(frontier.keys.toList()) }
                .getOrNull().orEmpty()
            if (edges.isEmpty()) break
            // 边是无向单行，两个方向都要能走
            val adjacency = mutableMapOf<String, MutableList<Pair<String, Double>>>()
            edges.forEach { edge ->
                adjacency.getOrPut(edge.a) { mutableListOf() } += edge.b to edge.weight
                adjacency.getOrPut(edge.b) { mutableListOf() } += edge.a to edge.weight
            }
            val next = mutableMapOf<String, Double>()
            frontier.forEach { (id, parentScore) ->
                adjacency[id].orEmpty()
                    .sortedByDescending { it.second }
                    .take(GRAPH_MAX_DEGREE)
                    .forEach { (other, weight) ->
                        val score = MemoryEdgeMath.spreadScore(parentScore, weight, hop)
                        if (score > (next[other] ?: 0.0)) next[other] = score
                    }
            }
            if (next.isEmpty()) break
            next.forEach { (id, score) ->
                if (score > (spread[id] ?: 0.0)) spread[id] = score
            }
            frontier = next
        }
        return spread
    }

    /** 顺序即分数：第 0 条 1.0，最后一条 1/size。同一条目重复出现只留第一次。 */
    private fun orderedScores(entries: List<MemoryEntry>): Map<String, Double> {
        if (entries.isEmpty()) return emptyMap()
        val scores = LinkedHashMap<String, Double>(entries.size)
        entries.forEachIndexed { index, entry ->
            scores.putIfAbsent(entry.id, 1.0 - index.toDouble() / entries.size)
        }
        return scores
    }

    /** 两臂都指向同一节点时取高分：一条被词法命中的条目不该因为图分低而掉下去。 */
    private fun mergeScores(
        lexical: Map<String, Double>,
        spread: Map<String, Double>,
    ): Map<String, Double> {
        if (spread.isEmpty()) return lexical
        val merged = lexical.toMutableMap()
        spread.forEach { (id, score) -> merged[id] = maxOf(merged[id] ?: 0.0, score) }
        return merged
    }

    /** 激活量：重要性 × 留存率。两者都是 0..1，乘起来天然可比。 */
    private fun activation(entry: MemoryEntry, now: Long): Double =
        entry.importance * retention(entry, now)

    /** 留存率 R，归一 0..1。规矩不衰减，恒为 1。 */
    private fun retention(entry: MemoryEntry, now: Long): Double =
        MemoryStrength.current(entry, now).coerceIn(0.0, 1.0)

    /**
     * 融合：`0.55 × 来源分 + 0.30 × 激活 + 0.15 × 留存`。
     *
     * 来源分与激活量各自按本轮最大值归一——不然两个作用域之间没法比：
     * 一边全是 0.9 重要性的条目，另一边全是 0.4，绝对值会差一倍。
     * 留存率本身就在 0..1，直接用。
     */
    private fun fuse(
        entry: MemoryEntry,
        sourceScore: Double,
        now: Long,
        maxSource: Double,
        maxActivation: Double,
    ): Double {
        val keep = retention(entry, now)
        val source = if (maxSource > 0.0) (sourceScore / maxSource).coerceIn(0.0, 1.0) else 0.0
        val act = activation(entry, now)
        val actNorm = if (maxActivation > 0.0) (act / maxActivation).coerceIn(0.0, 1.0) else 0.0
        return SOURCE_WEIGHT * source + ACT_WEIGHT * actNorm + RETENTION_WEIGHT * keep
    }

    private fun sourceWeight(source: MemorySource): Double = when (source) {
        MemorySource.USER -> 1.0
        MemorySource.TOOL -> 0.9
        MemorySource.SELF -> 0.85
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
