package io.github.mangi.eta.data.repository

import android.content.Context
import java.io.File
import java.util.concurrent.atomic.AtomicReference

/**
 * 语音助理的独立记忆。
 *
 * 和现实记忆（根目录 MEMORY.md）、角色剧情记忆（roleplay/<id>）并列，
 * 互不读写。参照 [CharacterMemoryRepository] 的做法：同一个 [AgentMemoryStore]
 * 类型，换一个根目录。
 *
 * 为什么单独一份：助理是长期单窗口，它记的东西是「这个人怎么用手机」，
 * 和 App 里做事的记忆混在一起，两个场景都会变脏。
 */
internal object AssistantMemoryRepository {
    private val storeRef = AtomicReference<AgentMemoryStore?>(null)

    fun snapshot(context: Context): AgentMemorySnapshot = store(context).snapshot()

    fun read(
        context: Context,
        query: String? = null,
        startLine: Int = 1,
        maxChars: Int = 12_000,
    ): AgentMemoryReadResult = store(context).read(query, startLine, maxChars)

    fun mutate(context: Context, mutation: AgentMemoryMutation): AgentMemoryWriteResult =
        store(context).mutate(mutation)

    fun replaceAll(context: Context, content: String): AgentMemorySnapshot =
        store(context).replaceAll(content)

    fun replaceAllIfRevision(
        context: Context,
        revision: String,
        content: String,
    ): AgentMemoryWriteResult = store(context).replaceAllIfRevision(content, revision)

    private fun store(context: Context): AgentMemoryStore {
        storeRef.get()?.let { return it }
        val root = File(context.applicationContext.filesDir, "assistant").also { it.mkdirs() }
        return AgentMemoryStore(root).also { storeRef.compareAndSet(null, it) }
    }
}
