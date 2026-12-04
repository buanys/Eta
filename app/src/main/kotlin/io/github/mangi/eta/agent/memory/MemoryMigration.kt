package io.github.mangi.eta.agent.memory

import android.content.Context
import io.github.mangi.eta.data.model.MemoryDraft
import io.github.mangi.eta.data.model.MemoryKind
import io.github.mangi.eta.data.model.MemorySource
import io.github.mangi.eta.data.repository.AgentMemoryRepository
import io.github.mangi.eta.data.repository.AssistantMemoryRepository
import io.github.mangi.eta.data.repository.MemoryRepository
import java.io.File

/**
 * 把 Markdown 记忆一次性导入条目库。
 *
 * 规则：每个 `- xxx` 行是一条 entry，全部 `kind=fact`、`source=import`、`confidence=0.8`。
 * 解析不准的宁可不导入，也不要把半截写进去——脏记忆比没有记忆更难查。
 *
 * 迁移只跑一次，结果记在 SharedPreferences 里。旧文件不删，等观察一段时间再清。
 */
internal object MemoryMigration {

    private const val PREFS = "eta_memory_migration"
    private const val KEY_DONE = "markdown_v1_done"
    private const val IMPORT_CONFIDENCE = 0.8
    private const val MAX_CONTENT_CHARS = 200

    suspend fun migrateIfNeeded(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_DONE, false)) return
        runCatching {
            migrateScope(context, SCOPE_MAIN, AgentMemoryRepository.snapshot().content)
            migrateScope(
                context,
                SCOPE_ASSISTANT,
                AssistantMemoryRepository.snapshot(context).content,
            )
            roleplayMarkdown(context).forEach { (scope, content) ->
                migrateScope(context, scope, content)
            }
        }
        prefs.edit().putBoolean(KEY_DONE, true).apply()
    }

    private suspend fun migrateScope(context: Context, scope: String, markdown: String) {
        val lines = parseEntries(markdown)
        if (lines.isEmpty()) return
        val repository = MemoryRepository.forScope(context, scope)
        lines.forEach { line ->
            repository.add(
                MemoryDraft(
                    kind = MemoryKind.FACT,
                    subject = SUBJECT_USER,
                    content = line.take(MAX_CONTENT_CHARS),
                    confidence = IMPORT_CONFIDENCE,
                    source = MemorySource.IMPORT,
                    evidenceId = null,
                ),
            )
        }
    }

    /** 只认以 `- ` 开头的行，其余（标题、空行、说明）一律跳过。 */
    internal fun parseEntries(markdown: String): List<String> =
        markdown.lineSequence()
            .map(String::trim)
            .filter { it.startsWith("- ") }
            .map { it.removePrefix("- ").trim() }
            .filter { it.isNotEmpty() }
            .toList()

    /** 角色记忆按目录枚举：`files/roleplay/<id>/memory/MEMORY.md`。 */
    private fun roleplayMarkdown(context: Context): List<Pair<String, String>> {
        val root = File(context.applicationContext.filesDir, "roleplay")
        val dirs = root.listFiles { file -> file.isDirectory } ?: return emptyList()
        return dirs.mapNotNull { dir ->
            val file = File(dir, "memory/MEMORY.md")
            if (!file.isFile) return@mapNotNull null
            val text = runCatching { file.readText() }.getOrNull() ?: return@mapNotNull null
            "roleplay:${dir.name}" to text
        }
    }

    private const val SCOPE_MAIN = "main"
    private const val SCOPE_ASSISTANT = "assistant"
    private const val SUBJECT_USER = "user"
}
