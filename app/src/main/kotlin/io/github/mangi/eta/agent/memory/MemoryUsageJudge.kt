package io.github.mangi.eta.agent.memory

/**
 * 判断一条已注入的记忆是不是真的被用到了。
 *
 * 「注入」和「使用」必须分开：常驻的授权与画像每一轮都在上下文里，
 * 如果注入就算命中，`last_hit_at` 永远新鲜，「最近使用」召回退化成全部，
 * 衰减也永远不会触发。
 *
 * 判据是最低成本的近似：本轮回复覆盖了条目内容的多少二元组。
 * 条目短、回复长，所以分母取条目——它回答的是「这句话被说出来了吗」。
 * 本地计算，不额外调模型。
 */
internal object MemoryUsageJudge {

    /** 覆盖率阈值。首版拍 0.5，用评测集调。 */
    const val USED_THRESHOLD = 0.5

    /** 条目内容被回复覆盖的比例，0–1。 */
    fun coverage(content: String, reply: String): Double {
        val entry = normalize(content)
        if (entry.length < 2) return if (entry.isNotEmpty() && reply.contains(entry)) 1.0 else 0.0
        val target = bigrams(entry)
        if (target.isEmpty()) return 0.0
        val seen = bigrams(normalize(reply))
        val hit = target.count { it in seen }
        return hit.toDouble() / target.size
    }

    /** 哪些条目算用到了。 */
    fun usedIds(items: List<MemoryInjectionItem>, reply: String): List<String> {
        if (reply.isBlank()) return emptyList()
        return items.filter { coverage(it.content, reply) >= USED_THRESHOLD }.map { it.id }
    }

    /** 去掉空白与标点：回复里的排版差异不该影响判定。 */
    private fun normalize(text: String): String = text.filter { it.isLetterOrDigit() }

    private fun bigrams(text: String): Set<String> {
        if (text.length < 2) return emptySet()
        val result = HashSet<String>(text.length)
        for (index in 0 until text.length - 1) {
            result += text.substring(index, index + 2)
        }
        return result
    }
}
