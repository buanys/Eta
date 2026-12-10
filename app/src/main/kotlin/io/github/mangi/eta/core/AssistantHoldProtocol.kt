package io.github.mangi.eta.core

/**
 * 电源键长按的按键回传协议。
 *
 * hook 在 system_server 里只能看到物理键，看不到浮层状态；浮层需要知道「手有没有松开」
 * 才能把一次长按分成「叫出来」和「说话」两种。这条单向广播就是两者之间唯一的通道：
 * hook 只发，浮层只收，没有任何状态需要回写。
 */
object AssistantHoldProtocol {
    const val ACTION = "io.github.mangi.eta.agent.voice.ASSIST_HOLD"

    const val EXTRA_STATE = "state"
    const val EXTRA_HOLD_MS = "hold_ms"

    /** 长按已触发，浮层开始计时判定。 */
    const val STATE_ARMED = "armed"

    /** 长按期间的心跳。浮层冷启动晚于触发时，靠它接上「手还按着」。 */
    const val STATE_HEARTBEAT = "heartbeat"

    /** 电源键松开，附带从按下算起的总时长。 */
    const val STATE_RELEASED = "released"

    /** 录音期间按了音量下键，本次输入作废。 */
    const val STATE_CANCEL = "cancel"

    /** 心跳间隔；浮层超过两拍没收到就认为手已松开。 */
    const val HEARTBEAT_INTERVAL_MS = 250L
}
