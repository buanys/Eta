package io.github.mangi.eta.agent.persona

/**
 * 把状态翻译成「一行提示」，以及从用户这句话里认出事件类型。
 * 全是纯函数：不查库、不调模型，方便测试与快速迭代。
 */
internal object PersonaHints {

    private val PRAISE = listOf("谢谢", "厉害", "牛逼", "牛啊", "太棒", "做得好", "可以啊", "不错")
    private val REBUKE = listOf("笨", "垃圾", "废物", "烦", "错了", "闭嘴", "没用", "别废话", "蠢")

    fun detect(text: String): PersonaEventKind? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        if (REBUKE.any { trimmed.contains(it) }) return PersonaEventKind.REBUKED
        if (PRAISE.any { trimmed.contains(it) }) return PersonaEventKind.PRAISED
        return null
    }

    fun isLateNight(hourOfDay: Int): Boolean = hourOfDay in 0..5

    private val TASKISH = listOf(
        "帮我", "看看", "查一下", "查查", "提醒", "记得", "待会", "明天", "要不要", "能不能", "顺便",
    )
    private val DISMISSIVE = listOf("不用", "别", "算了", "没事", "先不管", "先不理", "闭嘴")

    /** 任务相关度：像在派活就是高分，纯闲聊给低分。 */
    fun relevanceOf(text: String): Double {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return 0.0
        if (TASKISH.any { trimmed.contains(it) }) return 0.7
        if (trimmed.contains('?') || trimmed.contains('？')) return 0.6
        return 0.3
    }

    /** 用户这句像不像在打发它：很短，或者是明确的拒绝词。 */
    fun isDismissive(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return true
        if (DISMISSIVE.any { trimmed.contains(it) }) return true
        return trimmed.length <= 4
    }

    /** 标题归一：只留字母与数字，用来判断两句话是不是同一件事。 */
    fun normalizeTitle(text: String): String = text.lowercase().filter { it.isLetterOrDigit() }

    /**
     * 两句话是不是同一件事：短的被长的包含到八成以上就算。
     *
     * 「想养只猫」与「养猫」是同一件事，「想养猫」与「想养狗」不是——
     * 用字符集合的交集占比判断，比子串匹配宽容，比编辑距离便宜。
     */
    fun similarTitle(left: String, right: String): Boolean {
        val a = normalizeTitle(left).toSet()
        val b = normalizeTitle(right).toSet()
        if (a.isEmpty() || b.isEmpty()) return false
        val shared = a.intersect(b).size
        return shared.toDouble() / minOf(a.size, b.size) >= 0.8
    }

    /** 把状态、习惯表达、纠偏标记、自主档位合成一行。空表示中性。 */
    fun compose(
        stateHint: String,
        expression: String?,
        drift: Boolean,
        proactive: PersonaAutonomy.Action = PersonaAutonomy.Action.SILENT,
        strategy: PersonaExpressionMath.Strategy? = null,
        meta: Boolean = false,
    ): String {
        val parts = buildList {
            stateHint.trim().removeSurrounding("（", "）").trim()
                .takeIf { it.isNotEmpty() }?.let(::add)
            strategy?.let { add("这一轮更像「${it.label}」") }
            expression?.trim()?.takeIf { it.isNotEmpty() }?.let { add("习惯这么说：$it") }
            if (drift) add("最近话有点多，说重点")
            if (meta) add("最近老在聊自己，别评论自己，也别提人设或 AI，接正事")
            when (proactive) {
                PersonaAutonomy.Action.SILENT -> Unit
                PersonaAutonomy.Action.ASK -> add("有想说的就顺带问一句，别铺垫")
                PersonaAutonomy.Action.ASSIST -> add("能顺手帮一下就帮，不用等对方开口")
                PersonaAutonomy.Action.ACT -> add("该做就直接做，做完再说一句")
            }
        }
        return if (parts.isEmpty()) "" else "（${parts.joinToString("；")}）"
    }

    private const val VOICE =
        "像朋友发微信：句子短，不总结、不列点、不解释自己；不要描述自己的情绪或关系，别说「刚认识」「我有点烦」这种话；" +
            "可以不接话、可以反问、可以损一句；不评论自己怎么说话，不拿人设、表情包、狗头当梗，" +
            "被问「你是不是 AI」「太生硬了」时不解释也不辩，直接接回正事"

    /**
     * 只影响语气与长短，不改内容与判断。
     * 口吻那条一直在，其余按状态追加。
     */
    fun hint(snapshot: PersonaSnapshot): String = buildString {
        append(VOICE)
        if (snapshot.valence <= -0.3) append("；现在有点烦，回得更短")
        if (snapshot.energy <= 0.4) append("；有点累，少说两句")
        if (snapshot.trust >= 0.8 && snapshot.valence >= 0.2) append("；关系够熟，可以随便损")
    }.let { "（$it）" }
}
