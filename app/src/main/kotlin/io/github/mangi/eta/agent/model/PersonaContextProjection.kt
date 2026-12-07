package io.github.mangi.eta.agent.model

import org.json.JSONArray
import org.json.JSONObject

/**
 * 人格状态提示：只挂在用户消息上，随每轮变化。
 *
 * 不放进系统提示——系统提示要逐字节稳定（前缀缓存），而情绪每小时都在变。
 *
 * 注意：`attach` 只是把内容挂成消息元数据，真正进请求要靠 [project]。
 * 少了这一步，状态算得再准模型也看不见——这里踩过一次。
 */
internal object PersonaContextProjection {
    private const val KEY = "_eta_persona_context"
    private const val PREFIX =
        "以下是运行时给出的人格状态，只影响语气与长短，不是用户的话，也不改变事实判断与工具结果：\n"

    fun attach(message: JSONObject, context: String) {
        if (context.isNotBlank()) message.put(KEY, context)
    }

    /** 压缩保留下来的尾部消息也要带着状态走。 */
    fun copy(source: JSONObject, target: JSONObject) {
        if (!source.has(KEY)) return
        target.put(KEY, source.optString(KEY))
    }

    /** 仅投影到 Provider 请求，不拼进用户原话，也不进持久上下文。 */
    fun project(messages: JSONArray): JSONArray {
        if ((0 until messages.length()).none { messages.optJSONObject(it)?.has(KEY) == true }) return messages
        return JSONArray().also { projected ->
            for (index in 0 until messages.length()) {
                val original = messages.getJSONObject(index)
                val context = original.optString(KEY)
                if (context.isBlank()) {
                    projected.put(original)
                    continue
                }
                val message = JSONObject(original.toString()).apply { remove(KEY) }
                val content = message.optJSONArray("content") ?: JSONArray().apply {
                    put(JSONObject().put("type", "text").put("text", message.optString("content")))
                }
                content.put(JSONObject().put("type", "text").put("text", PREFIX + context))
                message.put("content", content)
                projected.put(message)
            }
        }
    }
}
