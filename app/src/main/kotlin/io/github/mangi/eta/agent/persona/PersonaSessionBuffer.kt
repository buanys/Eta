package io.github.mangi.eta.agent.persona

/**
 * 进程内的对话缓冲：表达学习与「长会话」判定都需要看最近几轮，
 * 但这些不是持久状态，重启清零即可。
 */
internal object PersonaSessionBuffer {

    const val LEARN_EVERY = 12
    const val LONG_SESSION_TURNS = 40
    const val RECENT_REPLIES = 20
    const val DRIFT_AVG_CHARS = 80
    const val DRIFT_SAMPLE = 5

    private const val SESSION_GAP_MS = 6 * 3_600_000L

    /** 聊自己、聊人设、聊有没有情绪——这些词一多，回复就变成表演。 */
    private val META_MARKERS = listOf(
        "人设", "表情包", "狗头", "不装了", "说人话", "作为 AI", "作为AI",
        "我是 AI", "我是AI", "没有情感", "没有情绪", "我只是个模型",
    )
    private const val META_LIMIT = 2

    private val replies = LinkedHashMap<String, ArrayDeque<String>>()
    private val pending = mutableMapOf<String, Int>()
    private var lastTurnAt = 0L
    private var sessionTurns = 0
    private var longSessionNotified = false
    private var driftFlag = false
    private var metaFlag = false

    /** 记一句助理回复；返回攒满一批、需要学习的文本。 */
    @Synchronized
    fun recordReply(scope: String, text: String, now: Long): List<String>? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        // 缓冲保留所有回复（截断到 400 字），漂移检测要看真实长度；
        // 只有「可学习」的那些才计入学习批次。
        val queue = replies.getOrPut(scope) { ArrayDeque() }
        queue.addLast(trimmed.take(400))
        while (queue.size > RECENT_REPLIES) queue.removeFirst()

        if (!PersonaExpressionBank.isLearnable(trimmed)) return null
        val count = (pending[scope] ?: 0) + 1
        if (count < LEARN_EVERY) {
            pending[scope] = count
            return null
        }
        pending[scope] = 0
        return queue.filter { PersonaExpressionBank.isLearnable(it) }
    }

    /** 记一轮对话；跨过 40 轮时返回 true（每次会话只报一次）。 */
    @Synchronized
    fun noteTurn(now: Long): Boolean {
        if (now - lastTurnAt > SESSION_GAP_MS) {
            sessionTurns = 0
            longSessionNotified = false
        }
        lastTurnAt = now
        sessionTurns += 1
        if (sessionTurns >= LONG_SESSION_TURNS && !longSessionNotified) {
            longSessionNotified = true
            return true
        }
        return false
    }

    /** 每轮结束时检查最近几条回复是不是越来越啰嗦、或者开始聊自己；返回一次性的纠偏标记。 */
    @Synchronized
    fun checkDrift(scope: String): Boolean {
        val recent = replies[scope]?.takeLast(DRIFT_SAMPLE) ?: return false
        if (recent.size < DRIFT_SAMPLE) return false
        val average = recent.sumOf { it.length } / recent.size.toDouble()
        driftFlag = average > DRIFT_AVG_CHARS
        metaFlag = recent.count { reply -> META_MARKERS.any { reply.contains(it) } } >= META_LIMIT
        return driftFlag || metaFlag
    }

    @Synchronized
    fun consumeDrift(): Boolean {
        val value = driftFlag
        driftFlag = false
        return value
    }

    /** 最近几轮是不是在聊自己（人设、表情包、AI、有没有情绪）。 */
    @Synchronized
    fun consumeMeta(): Boolean {
        val value = metaFlag
        metaFlag = false
        return value
    }

    @Synchronized
    fun reset() {
        replies.clear()
        pending.clear()
        lastTurnAt = 0L
        sessionTurns = 0
        longSessionNotified = false
        driftFlag = false
        metaFlag = false
    }
}
