package io.github.mangi.eta.agent.memory

import android.content.Context
import android.util.Log
import io.github.mangi.eta.agent.model.provider.AgentModelClient.ConversationMessage
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 把对话喂给记忆引擎。
 *
 * 三条约束，缺一条就会变成死链或者拖垮对话：
 *
 * 1. **不在主路径上跑**。抽取要走一次 LLM，实测 60 秒量级，绝不能挡 run 收尾。
 * 2. **有门槛**。不是每轮都抽——消息太少、字数太少抽出来的都是废话，白烧 token。
 * 3. **只有一条线程在跑**。上一轮还没抽完就又来一轮，会同时压两次模型。
 */
internal object MemoryIngestor {

    private const val TAG = "MemoryIngestor"

    /** 少于这么多字符不抽，抽出来也没信息量。 */
    private const val MIN_TRANSCRIPT_CHARS = 40

    /** 最多把最近这么多条消息拼进去。 */
    private const val MAX_MESSAGES = 20

    /** 上一轮抽到第几条消息。进程重启归零，靠引擎自己的去重兜底。 */
    @Volatile
    private var extractedUpTo: Int = 0

    private val running = AtomicBoolean(false)

    /**
     * 记一次抽取。立即返回，真正的活在线程里干。
     *
     * @param history run 结束时的完整历史（不含本次回复）
     * @param reply 本次助手回复，拼进待抽文本——它往往才是信息量最大的一段
     */
    fun schedule(context: Context, history: List<ConversationMessage>, reply: String = "") {
        val appContext = context.applicationContext
        val pending = history.drop(extractedUpTo)
        if (pending.isEmpty() && reply.isBlank()) return

        val transcript = buildTranscript(pending.takeLast(MAX_MESSAGES)).let { base ->
            if (reply.isNotBlank()) base + "助手：" + reply.trim() + "\n" else base
        }
        if (transcript.length < MIN_TRANSCRIPT_CHARS) return

        // 上一轮还没跑完就跳过这轮，等下一次机会
        if (!running.compareAndSet(false, true)) {
            Log.d(TAG, "上一轮抽取还在跑，跳过")
            return
        }
        extractedUpTo = history.size

        Thread({
            try {
                if (!MemlocalEngine.open(appContext)) {
                    Log.w(TAG, "引擎不可用，这次不抽")
                    extractedUpTo = 0
                    return@Thread
                }
                val started = System.currentTimeMillis()
                val result = MemlocalEngine.addMemories(transcript)
                Log.i(
                    TAG,
                    "抽取完成 用时=${System.currentTimeMillis() - started}ms " +
                        "success=${result.success} 条数=${MemlocalEngine.count()}",
                )
                if (!result.success) {
                    Log.w(TAG, "抽取失败：${result.content.take(200)}")
                    // 失败了退回水位，下一轮重试
                    extractedUpTo = 0
                }
            } catch (throwable: Throwable) {
                Log.e(TAG, "抽取异常", throwable)
                extractedUpTo = 0
            } finally {
                running.set(false)
            }
        }, "memory-ingest").apply { isDaemon = true }.start()
    }

    /** 拼成「角色：内容」的流水账。空消息和工具类内容跳过。 */
    private fun buildTranscript(messages: List<ConversationMessage>): String = buildString {
        for (message in messages) {
            val text = message.content.trim()
            if (text.isEmpty()) continue
            val speaker = when (message.role) {
                "user" -> "用户"
                "assistant" -> "助手"
                else -> continue
            }
            append(speaker).append('：').append(text).append('\n')
        }
    }
}
