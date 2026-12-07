package io.github.mangi.eta.agent.persona

/**
 * 开口的时机判断。纯函数，不带 IO，方便对着数字调。
 *
 * 分工照模型：**这里只判"现在合不合适"，说不说、说什么交给模型**。
 * 反过来（让模型判时机）会烧钱且没人兜；全都由代码判会变得机械。
 */
internal object PersonaOutreachGate {

    fun quota(level: String): Int = when (level) {
        "low" -> 1
        "high" -> 5
        else -> 3
    }

    /** 连着没回，间隔指数拉长；最长六小时问一次。 */
    fun minIntervalMs(unanswered: Int): Long {
        val base = 60L * 60 * 1000
        val capped = unanswered.coerceIn(0, 4)
        return minOf(base shl capped, 6L * 60 * 60 * 1000)
    }

    /** "00:30" 这样的时间段，跨零点也算对。 */
    fun sleeping(minuteOfDay: Int, start: String, end: String): Boolean {
        val from = minutes(start) ?: return false
        val to = minutes(end) ?: return false
        if (from == to) return false
        return if (from < to) {
            minuteOfDay in from until to
        } else {
            minuteOfDay >= from || minuteOfDay < to
        }
    }

    fun minutes(text: String): Int? {
        val parts = text.split(':')
        if (parts.size != 2) return null
        val hour = parts[0].toIntOrNull() ?: return null
        val minute = parts[1].toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        return hour * 60 + minute
    }

    data class State(
        val sentToday: Int,
        val quota: Int,
        val lastSentAt: Long,
        val unanswered: Int,
        val lastUserAt: Long,
        val lastWorkActivityAt: Long,
        val minuteOfDay: Int,
        val sleepStart: String,
        val sleepEnd: String,
        val respectWork: Boolean,
    )

    /** 返回 null 表示可以说；否则是「现在不说的理由」。 */
    fun blockReason(state: State, now: Long): String? {
        if (sleeping(state.minuteOfDay, state.sleepStart, state.sleepEnd)) return "它在睡觉"
        if (state.sentToday >= state.quota) return "今天说得够多了"
        if (state.unanswered >= 3) return "连着三次没回，先等着"
        if (now - state.lastSentAt < minIntervalMs(state.unanswered)) return "刚说过"
        if (now - state.lastUserAt < 20L * 60 * 1000) return "正在聊"
        if (state.respectWork && now - state.lastWorkActivityAt < 15L * 60 * 1000) return "对方在忙"
        return null
    }
}
