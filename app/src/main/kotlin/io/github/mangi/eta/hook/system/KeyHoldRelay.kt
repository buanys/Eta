package io.github.mangi.eta.hook.system

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import io.github.mangi.eta.core.AssistantHoldProtocol
import io.github.mangi.eta.core.ModuleConfig

/**
 * 长按电源键期间在 system_server 本地维护的按键状态。
 *
 * 「现在要不要吞音量键」这件事完全在 hook 自己手里，不问 app。
 * 走 RemotePreferences 问 app 会有推送延迟，音频刚开始那几百毫秒里问不到真实状态，
 * 音量就会被顺带调掉。
 *
 * 浮层冷启动要几百毫秒，一次性的「按下/松开」广播很容易在浮层存在之前就发完了。
 * 所以长按期间额外发心跳：浮层什么时候起来都能在下一拍接上，松手时心跳自然停。
 */
internal object KeyHoldRelay {
    /** 长按状态最长维持时间。超过就自动复位，避免 ACTION_UP 丢失时音量键被永久接管。 */
    private const val MAX_HOLD_MS = 30_000L

    /** 长按已触发且用户尚未松手。为 true 时音量下键属于「取消输入」。 */
    @Volatile
    private var holdActive = false

    @Volatile
    private var pressDownUptime = 0L

    @Volatile
    private var armedUptime = 0L

    @Volatile
    private var appContext: Context? = null

    private val heartbeatHandler by lazy { Handler(Looper.getMainLooper()) }

    private val heartbeat = object : Runnable {
        override fun run() {
            if (!holdActive) return
            // 保险：ACTION_UP 万一没分发到（签名不匹配或 ROM 拦截），不能把音量键永久吞掉。
            if (SystemClock.uptimeMillis() - armedUptime > MAX_HOLD_MS) {
                reset()
                return
            }
            val context = appContext ?: return
            sendState(context, AssistantHoldProtocol.STATE_HEARTBEAT)
            heartbeatHandler.postDelayed(this, AssistantHoldProtocol.HEARTBEAT_INTERVAL_MS)
        }
    }

    /** 电源键按下。只记录起点，不改变 holdActive。 */
    fun onPowerDown(event: KeyEvent) {
        pressDownUptime = event.downTime.takeIf { it > 0 } ?: SystemClock.uptimeMillis()
    }

    /**
     * 长按触发并成功唤出后调用，从此音量下键归浮层管，心跳开始。
     * 心跳负责把「还按着」这件事送到可能还没起来的浮层。
     */
    fun arm(context: Context) {
        holdActive = true
        armedUptime = SystemClock.uptimeMillis()
        appContext = context.applicationContext ?: context
        heartbeatHandler.removeCallbacks(heartbeat)
        heartbeatHandler.post(heartbeat)
    }

    /** 电源键松开。未处于长按状态时什么也不做。 */
    fun onPowerUp() {
        if (!holdActive) return
        holdActive = false
        heartbeatHandler.removeCallbacks(heartbeat)
        val base = if (pressDownUptime > 0L) pressDownUptime else armedUptime
        val holdMs = (SystemClock.uptimeMillis() - base).coerceAtLeast(0L)
        appContext?.let { sendState(it, AssistantHoldProtocol.STATE_RELEASED, holdMs) }
    }

    /**
     * 音量下键按下。[KeyEvent.ACTION_DOWN] 且处于长按状态时返回 true，
     * 调用方必须吞掉这次事件并且不再向上层分发。
     */
    fun consumeVolumeCancel(event: KeyEvent): Boolean {
        if (!holdActive) return false
        if (event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) return false
        if (event.action != KeyEvent.ACTION_DOWN) return false
        if (event.repeatCount > 0) return false
        if (SystemClock.uptimeMillis() - armedUptime > MAX_HOLD_MS) {
            reset()
            return false
        }
        holdActive = false
        heartbeatHandler.removeCallbacks(heartbeat)
        appContext?.let { sendState(it, AssistantHoldProtocol.STATE_CANCEL) }
        return true
    }

    /** 浮层已退出或长按流程被外部打断时复位。 */
    fun reset() {
        holdActive = false
        heartbeatHandler.removeCallbacks(heartbeat)
    }

    fun sendState(
        context: Context,
        state: String,
        holdMs: Long = 0L,
    ) {
        val intent = Intent(AssistantHoldProtocol.ACTION)
            .setPackage(ModuleConfig.ETA_PACKAGE)
            .putExtra(AssistantHoldProtocol.EXTRA_STATE, state)
        if (holdMs > 0L) intent.putExtra(AssistantHoldProtocol.EXTRA_HOLD_MS, holdMs)
        runCatching { context.sendBroadcast(intent) }
    }
}
