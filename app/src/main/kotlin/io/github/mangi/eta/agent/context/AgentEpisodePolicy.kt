package io.github.mangi.eta.agent.context

/**
 * episode 状态机的纯策略。只接受显式信号：
 * 取消/失败标记 interrupted，用户继续回到 open，用户明确暂停变 idle，用户明确结束才 closed。
 *
 * S1–S5 这些边界候选（话题变化、收尾语句、前台变化、工具失败、长时间沉默）只作为候选记录，
 * 一律不自动改变 episode 状态，尤其不因它们关闭活跃任务。
 */
internal object AgentEpisodePolicy {

    enum class Status(val wire: String) {
        OPEN("open"),
        IDLE("idle"),
        CLOSED("closed"),
        INTERRUPTED("interrupted"),
    }

    enum class Signal {
        /** 用户发来新消息并有实际执行。 */
        USER_CONTINUES,
        /** 用户明确暂停（非结束）。 */
        USER_PAUSES,
        /** 用户明确结束任务。 */
        USER_ENDS,
        RUN_CANCELLED,
        RUN_FAILED,

        // —— 以下仅为候选边界信号，不得自动改变状态 ——
        TOPIC_SHIFT,
        END_WORDS,
        FOREGROUND_CHANGED,
        TOOL_FAILED,
        LONG_SILENCE,
    }

    fun fromWire(wire: String): Status = Status.entries.firstOrNull { it.wire == wire } ?: Status.OPEN

    /** 返回新状态；null 表示不改变。 */
    fun next(current: Status, signal: Signal): Status? = when (signal) {
        Signal.USER_CONTINUES -> when (current) {
            Status.INTERRUPTED, Status.IDLE -> Status.OPEN
            else -> null
        }
        Signal.USER_PAUSES -> if (current == Status.OPEN) Status.IDLE else null
        Signal.USER_ENDS -> if (current == Status.CLOSED) null else Status.CLOSED
        Signal.RUN_CANCELLED, Signal.RUN_FAILED ->
            if (current == Status.OPEN || current == Status.IDLE) Status.INTERRUPTED else null
        Signal.TOPIC_SHIFT, Signal.END_WORDS, Signal.FOREGROUND_CHANGED,
        Signal.TOOL_FAILED, Signal.LONG_SILENCE -> null
    }

    /** 候选信号永远不会关闭 episode；只有显式 USER_ENDS 才能到 CLOSED。 */
    fun canAutoClose(signal: Signal): Boolean = false
}
