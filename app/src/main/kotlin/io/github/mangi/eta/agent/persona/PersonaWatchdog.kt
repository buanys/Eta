package io.github.mangi.eta.agent.persona

import android.content.Context
import android.os.Handler
import io.github.mangi.eta.data.db.PersonaDatabase
import io.github.mangi.eta.data.repository.PersonaRepository
import io.github.mangi.eta.data.repository.PersonaTick
import io.github.mangi.eta.data.repository.RuntimeConfigRepository
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 看门狗：只要无障碍服务活着，它就有心跳。
 *
 * 为什么不靠 WorkManager / AlarmManager：这台机器上无障碍进程是被 system_server 后端
 * 钩住保活的（`AccessibilityServiceEnforcer`），开了一般就不会死；反过来，定时器唤醒
 * 还要跟省电策略打架，而且被杀之后不会自己回来。用活着的进程当心跳源，比叫醒一个
 * 死掉的进程靠谱。
 *
 * 约束：一次只跑一个 tick；LSP 没开、无障碍没连上时它就是不会启动，
 * 这属于预期——失败不报错，也不打扰用户。
 */
internal object PersonaWatchdog {
    /** 二十分钟一次：tick 自己判断该不该做事，这里只负责"敲一下"。 */
    private const val INTERVAL_MS = 20L * 60 * 1000
    /** 连接后先等一会儿，避开启动时的资源争抢。 */
    private const val FIRST_DELAY_MS = 2L * 60 * 1000

    private val running = AtomicBoolean(false)
    private val started = AtomicBoolean(false)

    fun start(context: Context, handler: Handler) {
        if (!started.compareAndSet(false, true)) return
        schedule(context.applicationContext, handler, FIRST_DELAY_MS)
    }

    /** 供调试与测试直接敲一下。 */
    fun tickNow(context: Context) {
        if (!running.compareAndSet(false, true)) return
        kotlin.concurrent.thread(name = "persona-watchdog", isDaemon = true) {
            try {
                runBlocking { tick(context.applicationContext) }
            } catch (_: Throwable) {
                // 后台推进失败不打扰任何人，下一拍再来。
            } finally {
                running.set(false)
            }
        }
    }

    private fun schedule(context: Context, handler: Handler, delayMs: Long) {
        handler.postDelayed(
            {
                tickNow(context)
                schedule(context, handler, INTERVAL_MS)
            },
            delayMs,
        )
    }

    private suspend fun tick(context: Context) {
        val dao = PersonaDatabase.get(context).personaDao()
        val life = PersonaRepository(dao).life()
        if (!life.settings.enabled) return
        // 没人用过助理，就先不做后台：否则会替一个从不聊天的人写日记、花预算。
        if (life.lastAssistantAt == 0L) return
        if (System.currentTimeMillis() - life.lastAssistantAt > USED_WINDOW_MS) return
        val config = runCatching { RuntimeConfigRepository.currentRuntimeConfig() }.getOrNull() ?: return
        PersonaTick.create(config, dao, context).run()
    }

    /** 超过这么久没用过助理，就当她不在过日子。 */
    private const val USED_WINDOW_MS = 14L * 24 * 60 * 60 * 1000
}
