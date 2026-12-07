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

    /** 把状态、习惯表达、纠偏标记合成一行。空表示中性。 */
    fun compose(stateHint: String, expression: String?, drift: Boolean): String {
        val parts = buildList {
            stateHint.trim().removeSurrounding("（", "）").trim()
                .takeIf { it.isNotEmpty() }?.let(::add)
            expression?.trim()?.takeIf { it.isNotEmpty() }?.let { add("习惯这么说：$it") }
            if (drift) add("最近话有点多，说重点")
        }
        return if (parts.isEmpty()) "" else "（${parts.joinToString("；")}）"
    }

    private const val VOICE =
        "像朋友发微信：句子短，不总结、不列点、不解释自己；不要描述自己的情绪或关系，别说「刚认识」「我有点烦」这种话；可以不接话、可以反问、可以损一句"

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
