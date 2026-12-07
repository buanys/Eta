package io.github.mangi.eta.agent.model

import org.json.JSONObject

/**
 * 人格状态提示：只挂在用户消息上，随每轮变化。
 *
 * 不放进系统提示——系统提示要逐字节稳定（前缀缓存），而情绪每小时都在变。
 */
internal object PersonaContextProjection {
    private const val KEY = "_eta_persona_context"

    fun attach(message: JSONObject, context: String) {
        if (context.isNotBlank()) message.put(KEY, context)
    }

    fun copy(source: JSONObject, target: JSONObject) {
        if (!source.has(KEY)) return
        target.put(KEY, source.optString(KEY))
    }
}
