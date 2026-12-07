package io.github.mangi.eta.agent.persona

/**
 * 自主轴：什么时候该开口，开口到什么程度。
 *
 * 文献给的是「阈值 + 打扰成本」，不是二值开关，所以这里算的是一个分数与门槛的比较，
 * 四档动作只是分数的区间。没有心跳之前，这套只在用户开口之后的回合里生效
 * （「要不要顺带提一句」）；心跳上线后才负责「没人说话时自己开口」。
 *
 * 全是纯函数：不查库、不看时钟，方便对着数字调参。
 */
internal object PersonaAutonomy {

    const val WANT_RELEVANCE = 0.5
    const val WANT_RELATION = 0.3
    const val WANT_PRESSURE = 0.2

    /** 七分制换算：一对一任务 5/7≈0.72，纯闲聊 3.5/7=0.5。 */
    const val THRESHOLD_TASK = 0.72
    const val THRESHOLD_CHAT = 0.5

    /** 已经开过一次口，门槛抬高，避免越说越来劲。 */
    const val REPEAT_PENALTY = 0.15

    /** 两档之间的宽度：问一句 / 帮一把 / 直接做。 */
    const val ASSIST_BAND = 0.10
    const val ACT_BAND = 0.20

    /** 连续两次被忽略，冷却半小时。 */
    const val IGNORED_LIMIT = 2
    const val COOLDOWN_MS = 30 * 60_000L

    /** 主动之后多久之内的回话才算「回应」，超过就当作没看见。 */
    const val REPLY_WINDOW_MS = 10 * 60_000L

    enum class Action { SILENT, ASK, ASSIST, ACT }

    /** 落库的记账：什么时候开的口、被忽略几次、冷却到什么时候。 */
    data class Bookkeeping(
        val proactiveAt: Long = 0,
        val ignoredStreak: Int = 0,
        val cooldownUntil: Long = 0,
        val proactiveCount: Int = 0,
    )

    fun want(relevance: Double, relation: Double, pressure: Double): Double =
        WANT_RELEVANCE * relevance.coerceIn(0.0, 1.0) +
            WANT_RELATION * relation.coerceIn(0.0, 1.0) +
            WANT_PRESSURE * pressure.coerceIn(0.0, 1.0)

    fun threshold(chatOnly: Boolean, spokeThisTurn: Boolean): Double {
        val base = if (chatOnly) THRESHOLD_CHAT else THRESHOLD_TASK
        return if (spokeThisTurn) base + REPEAT_PENALTY else base
    }

    fun decide(book: Bookkeeping, want: Double, now: Long, chatOnly: Boolean = true): Action {
        if (isCoolingDown(book, now)) return Action.SILENT
        val gate = threshold(chatOnly, spokeThisTurn = false)
        return when {
            want >= gate + ACT_BAND -> Action.ACT
            want >= gate + ASSIST_BAND -> Action.ASSIST
            want >= gate -> Action.ASK
            else -> Action.SILENT
        }
    }

    fun isCoolingDown(book: Bookkeeping, now: Long): Boolean = now < book.cooldownUntil

    /**
     * 把上一轮的主动开口结掉：用户回了一句像样的话就当回应，回了「不用/算了」或四个字以内
     * 就当被忽略。连续两次被忽略进冷却。
     */
    fun settle(book: Bookkeeping, dismissed: Boolean, now: Long): Bookkeeping {
        if (book.proactiveAt == 0L) return book
        if (isCoolingDown(book, now)) return book
        if (now - book.proactiveAt > REPLY_WINDOW_MS) return book.copy(ignoredStreak = 0)
        if (!dismissed) return book.copy(ignoredStreak = 0)
        val streak = book.ignoredStreak + 1
        return if (streak >= IGNORED_LIMIT) {
            book.copy(ignoredStreak = 0, cooldownUntil = now + COOLDOWN_MS)
        } else {
            book.copy(ignoredStreak = streak)
        }
    }

    fun markSpoke(book: Bookkeeping, now: Long): Bookkeeping =
        book.copy(proactiveAt = now, proactiveCount = book.proactiveCount + 1)

    /** 监控台用：把分数翻成一句人话，不显示小数。 */
    fun describe(action: Action): String = when (action) {
        Action.SILENT -> "silent"
        Action.ASK -> "ask"
        Action.ASSIST -> "assist"
        Action.ACT -> "act"
    }
}
