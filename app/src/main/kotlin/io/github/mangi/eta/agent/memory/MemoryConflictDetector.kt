package io.github.mangi.eta.agent.memory

/**
 * 谓词类。只收有限词表能覆盖的几类，覆盖不到的一律 [OTHER]。
 *
 * [OTHER] 不参与冲突判定——认不出谓词就说明这句话没看明白，不能拿它去废掉旧条目。
 */
internal enum class MemoryPredicate(val wire: String) {
    PREFERENCE("preference"),
    USAGE("usage"),
    LOCATION("location"),
    IDENTITY("identity"),
    OTHER("other"),
}

/**
 * 写入时的冲突判定：从两段正文里抽 `(主体, 谓词类, 极性)`，三条同时对上才算冲突。
 *
 * 设计原则是**宁可漏判，不可误判**：误判会静默把一条真记忆标成失效，
 * 而且用户看不出发生了什么；漏判只是两条都留着，下次写入还有机会纠正。
 * 所以这里没有任何语义理解——只有归一化、封闭词表和否定词。
 *
 * 判冲突的三个条件：
 * 1. 主体归一化后相同（去空白、去标点、全角转半角、小写，并去掉主语里的否定词与副词）
 * 2. 谓词类相同，且不是 [MemoryPredicate.OTHER]
 * 3. 极性相反（一边有否定词、一边没有）
 *
 * 纯函数，不碰数据库与 Android API。
 */
internal object MemoryConflictDetector {

    /**
     * 新条目 [new] 与同作用域的已有条目比对，返回被它否定的旧条目 id。
     *
     * [existing] 是 `(id, 正文)` 列表；多条命中时取第一条——
     * 调用方按自己的顺序（最近的在前）传进来就行。
     */
    fun detect(new: String, existing: List<Pair<String, String>>): String? {
        val probe = extract(new) ?: return null
        if (probe.predicate == MemoryPredicate.OTHER || probe.subject.isEmpty()) return null
        return existing.firstNotNullOfOrNull { (id, content) ->
            val other = extract(content) ?: return@firstNotNullOfOrNull null
            if (other.subject != probe.subject) return@firstNotNullOfOrNull null
            if (other.predicate != probe.predicate) return@firstNotNullOfOrNull null
            // 极性相同 = 说的是一回事，不冲突
            if (other.polarity == probe.polarity) return@firstNotNullOfOrNull null
            id
        }
    }

    /** 主体归一化：去空白、去标点、全角转半角、小写。 */
    fun normalizeSubject(text: String): String = buildString {
        text.forEach { raw ->
            val ch = toHalfWidth(raw)
            if (!ch.isLetterOrDigit()) return@forEach
            append(ch.lowercaseChar())
        }
    }

    /** 谓词类。按最早出现的词判，同一位置取更长的那个（改用 优先于 用）。 */
    fun predicateOf(text: String): MemoryPredicate =
        firstPredicate(text.trim())?.predicate ?: MemoryPredicate.OTHER

    // ---- 内部 ----

    private class Claim(
        val subject: String,
        val predicate: MemoryPredicate,
        val polarity: Boolean,
    )

    private class Hit(
        val index: Int,
        val word: String,
        val predicate: MemoryPredicate,
    )

    /**
     * 谓词词表。`讨厌` 同时是谓词（preference）与否定词，所以
     * 「老大讨厌下雨」与「老大喜欢下雨」会判成同类相反极性——这正是想要的。
     */
    private val KEYWORDS: List<Pair<String, MemoryPredicate>> = listOf(
        "改用" to MemoryPredicate.USAGE,
        "换成" to MemoryPredicate.USAGE,
        "用" to MemoryPredicate.USAGE,
        "喜欢" to MemoryPredicate.PREFERENCE,
        "讨厌" to MemoryPredicate.PREFERENCE,
        "位于" to MemoryPredicate.LOCATION,
        "在" to MemoryPredicate.LOCATION,
        "是" to MemoryPredicate.IDENTITY,
        "叫" to MemoryPredicate.IDENTITY,
    )

    /**
     * 这些词本身不是谓词，只是含了谓词字。`现在` 里的「在」、`但是` 里的「是」
     * 都不是谓词，不排掉的话「我不在考虑卖房」会被当成地点陈述。
     */
    private val STOPWORD_PREVIOUS: Map<String, Set<Char>> = mapOf(
        "在" to setOf('现', '正', '还', '存', '所', '外', '实', '自'),
        "是" to setOf('但', '可', '于', '还', '就', '若', '要', '算'),
    )

    /** 否定词。`讨厌` 放在最前面只是为了让语义读起来一致，判定用的是「出现过没有」。 */
    private val NEGATIONS = listOf("不要", "讨厌", "不", "没", "别")

    /**
     * 主语尾巴上的程度副词。「老大很喜欢」和「老大喜欢」说的是同一件事，
     * 不剥掉就永远配不上同一主体。
     *
     * 不含 `都`：`成都` 也是以它结尾；不含 `还`：剥错比漏判更糟。
     */
    private val ADVERB_SUFFIX = listOf("特别", "非常", "比较", "很", "也", "最", "挺", "太", "真", "超")

    private fun extract(text: String): Claim? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        val hit = firstPredicate(trimmed) ?: return null
        val prefix = trimmed.substring(0, hit.index)
        // 极性只看谓词之前的这一小段：「老大喜欢美式，不喝拿铁」里的「不」在谓词之后，不算。
        val polarity = NEGATIONS.none { trimmed.substring(0, hit.index + hit.word.length).contains(it) }
        return Claim(subjectOf(prefix), hit.predicate, polarity)
    }

    private fun subjectOf(prefix: String): String {
        var text = prefix
        NEGATIONS.forEach { text = text.replace(it, "") }
        ADVERB_SUFFIX.firstOrNull { text.endsWith(it) }?.let { text = text.removeSuffix(it) }
        return normalizeSubject(text)
    }

    /** 最早出现的谓词；同一位置取更长的词（改用 胜过 用）。每个词只看第一次出现。 */
    private fun firstPredicate(text: String): Hit? {
        var best: Hit? = null
        for ((word, predicate) in KEYWORDS) {
            val index = text.indexOf(word)
            if (index < 0 || isStopword(text, word, index)) continue
            val current = best
            if (current == null ||
                index < current.index ||
                (index == current.index && word.length > current.word.length)
            ) {
                best = Hit(index, word, predicate)
            }
        }
        return best
    }

    private fun isStopword(text: String, word: String, index: Int): Boolean {
        val blocked = STOPWORD_PREVIOUS[word] ?: return false
        val previous = text.getOrNull(index - 1) ?: return false
        return previous in blocked
    }

    private fun toHalfWidth(ch: Char): Char = when (ch) {
        '\u3000' -> ' '
        in '\uFF01'..'\uFF5E' -> (ch.code - 0xFEE0).toChar()
        else -> ch
    }
}
