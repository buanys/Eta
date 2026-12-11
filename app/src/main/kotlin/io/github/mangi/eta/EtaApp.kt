package io.github.mangi.eta

import android.app.Application
import android.content.ComponentCallbacks2
import android.os.Handler
import android.os.Looper
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import io.github.mangi.eta.agent.browser.BrowserSessionRegistry
import io.github.mangi.eta.agent.mcp.server.McpServerHostSettingsRepository
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.core.AppStrings
import java.util.concurrent.CopyOnWriteArraySet

/**
 * 模块 UI 进程的 Application。
 *
 * 在进程启动时注册 [XposedServiceHelper] 监听器，框架会通过 XposedProvider 推送 binder，
 * 随后 UI 即可拿到 [XposedService] 写入 RemotePreferences，跨进程同步到各 hook 进程。
 */
class EtaApp : Application(), XposedServiceHelper.OnServiceListener {

    /** 仅主进程创建；`:voice` / `:recognition` 等辅助进程保持为 null。 */
    internal var container: AppContainer? = null
        private set

    interface ServiceStateListener {
        fun onServiceStateChanged(service: XposedService?)
    }

    override fun onCreate() {
        super.onCreate()
        AppStrings.init(this)
        Prefs.initLocal(this)
        if (!AppProcessPolicy.shouldInitializeFullRuntime(Application.getProcessName(), packageName)) {
            return
        }
        container = AppContainer(this).also(AppContainer::initialize)
        McpServerHostSettingsRepository.init(this)
        XposedServiceHelper.registerListener(this)
        // TEMP-PROBE：验证 bge 本地推理，验证完删除
        Thread {
            val ctx = applicationContext
            val ok = io.github.mangi.eta.agent.memory.embedding.BgeEmbedder.prepare(ctx)
            if (!ok) {
                android.util.Log.i("EmbedProbe", "加载失败：${io.github.mangi.eta.agent.memory.embedding.BgeEmbedder.state}")
                return@Thread
            }
            val passage = io.github.mangi.eta.agent.memory.embedding.BgeEmbedder.embed("老大喜欢喝冰美式，不加糖")
            val query = io.github.mangi.eta.agent.memory.embedding.BgeEmbedder.embed("我喜欢喝什么", instruction = true)
            val unrelated = io.github.mangi.eta.agent.memory.embedding.BgeEmbedder.embed("明天要下雨", instruction = true)
            fun cos(a: FloatArray?, b: FloatArray?): Double {
                if (a == null || b == null || a.size != b.size) return -1.0
                var dot = 0.0
                var na = 0.0
                var nb = 0.0
                for (i in a.indices) { dot += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i] }
                return dot / (kotlin.math.sqrt(na) * kotlin.math.sqrt(nb))
            }
            val norm = passage?.let { p -> kotlin.math.sqrt(p.sumOf { v -> v.toDouble() * v }) }
            android.util.Log.i(
                "EmbedProbe",
                "维度=${passage?.size} norm=${"%.3f".format(norm)} " +
                    "相关=${"%.3f".format(cos(passage, query))} 无关=${"%.3f".format(cos(passage, unrelated))} " +
                    "前3=${passage?.take(3)?.joinToString { "%.3f".format(it) }}",
            )
        }.start()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
            BrowserSessionRegistry.releaseIdlePages()
        }
    }

    override fun onServiceBind(service: XposedService) {
        serviceInstance = service
        Prefs.reconcileAgentPreferences(service)
        dispatch(service)
    }

    override fun onServiceDied(service: XposedService) {
        // 只有当前持有的 service 死亡时才清空并派发 null；
        // 多 framework 场景下死掉的可能是已被替换的旧实例，无需影响 UI。
        if (serviceInstance === service) {
            serviceInstance = null
            dispatch(null)
        }
    }

    companion object {
        @Volatile
        var serviceInstance: XposedService? = null
            private set

        private val listeners = CopyOnWriteArraySet<ServiceStateListener>()
        private val mainHandler = Handler(Looper.getMainLooper())

        fun addServiceStateListener(listener: ServiceStateListener, notifyImmediately: Boolean) {
            listeners.add(listener)
            if (notifyImmediately) {
                dispatchTo(listener, serviceInstance)
            }
        }

        fun removeServiceStateListener(listener: ServiceStateListener) {
            listeners.remove(listener)
        }

        private fun dispatch(service: XposedService?) {
            listeners.forEach { dispatchTo(it, service) }
        }

        private fun dispatchTo(listener: ServiceStateListener, service: XposedService?) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                listener.onServiceStateChanged(service)
            } else {
                mainHandler.post {
                    if (listeners.contains(listener)) {
                        listener.onServiceStateChanged(service)
                    }
                }
            }
        }
    }
}
