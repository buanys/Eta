package io.github.mangi.eta.core

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * Hook 进程侧的轨迹缓冲。
 *
 * Hook 跑在 system_server、桌面、小布这些外部进程里，不能直接写 App 的 Room，
 * 所以把事件压进共享的 remote preferences，由 App 打开轨迹页时一次性导入并清空。
 * 只记"哪个进程的哪个入口被执行过"，不带任何用户内容。
 */
internal object ModuleTrace {
    private const val KEY = "hook_trace_pending"
    private const val MAX_RECORDS = 40

    @Volatile
    private var preferences: SharedPreferences? = null

    fun attach(target: SharedPreferences?) {
        preferences = target
    }

    fun record(process: String, name: String, detail: String = "") {
        val target = preferences ?: return
        runCatching {
            val existing = JSONArray(target.getString(KEY, "[]") ?: "[]")
            val merged = JSONArray()
            val start = maxOf(0, existing.length() - MAX_RECORDS + 1)
            for (index in start until existing.length()) {
                merged.put(existing.getJSONObject(index))
            }
            merged.put(
                JSONObject().apply {
                    put("t", System.currentTimeMillis())
                    put("p", process)
                    put("n", name)
                    if (detail.isNotBlank()) put("d", detail)
                },
            )
            target.edit().putString(KEY, merged.toString()).apply()
        }
    }

    const val PENDING_KEY = KEY
}
