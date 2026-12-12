package io.github.mangi.eta.agent.memory

import android.content.Context
import android.util.Log
import io.github.mangi.eta.agent.model.provider.AgentModelClient.ConversationMessage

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

    /**
     * 每个会话抽到第几条消息。进程重启归零，靠引擎自己的去重兜底。
     *
     * 用 ConcurrentHashMap 而不是单个 Int：多个会话可能同时收尾，
     * 一个共享的水位会互相覆盖——A 会话抽完把水位推到 20，
     * B 会话只有 3 条待抽却以为已经抽过了。
     */
    private val extractedUpTo = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /**
     * 抽了第几轮。**存盘**——只在内存里的话，装一次包就归零，
     * 十轮的门槛永远等不到（实测：画像一次都没生成过，就是这个原因）。
     */
    private const val PREF_ROUND = "memory_ingest_round"

    private fun bumpRound(context: Context): Int {
        val prefs = context.getSharedPreferences("memory_ingest", Context.MODE_PRIVATE)
        val next = prefs.getInt(PREF_ROUND, 0) + 1
        prefs.edit().putInt(PREF_ROUND, next).apply()
        return next
    }

    /** 每这么多轮重建一次画像。 */
    private const val PROFILE_REBUILD_EVERY = 10

    /** 每这么多轮跑一次巩固。比画像更稀疏——巩固每个簇都要一次模型调用。 */
    private const val CONSOLIDATE_EVERY = 30

    /** 正在抽的会话。不同会话可以并行，同一会话不重复起线程。 */
    private val running = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /**
     * 记一次抽取。立即返回，真正的活在线程里干。
     *
     * **只喂用户消息**。助手回复不进来——实测把整段对话喂给抽取模型，它会把
     * 「助手说…」「用户的记忆库中共有四条记忆」这类流水当事实抽出来，
     * 提示词里禁掉也拦不住：输入的一半就是违禁内容。用户的短句才是事实来源。
     *
     * @param history run 结束时的完整历史（不含本次回复）
     */
    fun schedule(
        context: Context,
        conversationId: String,
        history: List<ConversationMessage>,
    ) {
        val appContext = context.applicationContext
        val pending = history.drop(extractedUpTo[conversationId] ?: 0)
        if (pending.isEmpty()) return

        val transcript = buildTranscript(pending.takeLast(MAX_MESSAGES))
        if (transcript.length < MIN_TRANSCRIPT_CHARS) return

        // 同一会话上一轮还没跑完就跳过，等下一次机会
        if (!running.add(conversationId)) {
            Log.d(TAG, "会话 $conversationId 上一轮抽取还在跑，跳过")
            return
        }
        extractedUpTo[conversationId] = history.size

        Thread({
            try {
                if (!MemlocalEngine.open(appContext)) {
                    Log.w(TAG, "引擎不可用，这次不抽")
                    extractedUpTo.remove(conversationId)
                    return@Thread
                }
                val started = System.currentTimeMillis()
                val token = MemoryTelemetry.begin(MemoryTelemetry.Kind.INGEST)
                // preserveSource = false：那一项会把原文按空行分段、每段存成一条
                // episodic，结果列表里全是对话原话和工具输出，不是记忆。
                val result = MemlocalEngine.addMemories(transcript, preserveSource = false)
                MemoryTelemetry.finish(
                    MemoryTelemetry.Kind.INGEST,
                    token,
                    if (result.success) {
                        "${MemlocalEngine.count()} 条"
                    } else {
                        // 失败时把原因带上，界面上就能看到，不用再去翻日志
                        result.content.ifBlank { "失败" }.take(40)
                    },
                    failed = !result.success,
                )
                Log.i(
                    TAG,
                    "抽取完成 用时=${System.currentTimeMillis() - started}ms " +
                        "success=${result.success} 条数=${MemlocalEngine.count()}",
                )
                if (!result.success) {
                    Log.w(TAG, "抽取失败：${result.content.take(200)}")
                    // 失败了退回水位，下一轮重试
                    extractedUpTo.remove(conversationId)
                } else {
                    val round = bumpRound(appContext)
                    if (round % CONSOLIDATE_EVERY == 0) {
                        // 先巩固再重建画像：合并之后条目更干净，画像质量也更好
                        runCatching { MemoryConsolidator().runBlocking() }
                            .onFailure { Log.w(TAG, "巩固失败", it) }
                    }
                    // 首次抽取就先建一次画像：装包会重置进程，别让人等十轮才见到第一份
                    if (round == 1 || round % PROFILE_REBUILD_EVERY == 0) {
                        rebuildProfile()
                    }
                }
            } catch (throwable: Throwable) {
                Log.e(TAG, "抽取异常", throwable)
                extractedUpTo.remove(conversationId)
            } finally {
                running.remove(conversationId)
            }
        }, "memory-ingest").apply { isDaemon = true }.start()
    }

    /**
     * 重建用户画像。画像会进 `prepare_context` 的第二层，每轮召回都带上。
     *
     * 失败不影响对话，画像只是锦上添花。
     */
    private fun rebuildProfile() {
        runCatching {
            val outcome = MemlocalEngine.execute(
                "get_memories",
                org.json.JSONObject().put("limit", 200),
            )
            if (!outcome.success) return
            val array = org.json.JSONObject(outcome.content).optJSONArray("memories") ?: return
            val contents = (0 until array.length()).mapNotNull { index ->
                array.optJSONObject(index)?.optString("content")?.takeIf { it.isNotBlank() }
            }
            if (MemoryProfileBuilder().rebuildBlocking(contents)) {
                Log.i(TAG, "画像已重建，基于 ${contents.size} 条记忆")
            }
        }.onFailure { Log.w(TAG, "重建画像失败", it) }
    }

    /**
     * 只拼用户消息，且**不带「用户：」前缀**。
     *
     * 前缀本身会成为模型的输出模板——输入写着「用户：xxx」，它就照抄成「用户说『xxx』」。
     * 直接给连续发言，模型才倾向于归纳而不是转录。助手的话一条都不喂。
     */
    private fun buildTranscript(messages: List<ConversationMessage>): String = buildString {
        for (message in messages) {
            if (message.role != "user") continue
            val text = message.content.trim()
            if (text.isEmpty()) continue
            append(text).append('\n')
        }
    }
}
