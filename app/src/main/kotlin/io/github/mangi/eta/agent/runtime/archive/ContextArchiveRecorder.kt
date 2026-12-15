package io.github.mangi.eta.agent.runtime.archive

import android.content.Context
import io.github.mangi.eta.agent.model.AgentCompactionArchive
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.repository.ContextArchiveRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/**
 * 把压缩折叠出来的温层条目落到 eta.db。
 *
 * 与检查点的写法一致（runBlocking + IO），因为调用点在 run 的裸线程上。
 * 任何失败都吞掉：归档是旁路能力，不能反过来把已经成功的回答判死。
 */
internal object ContextArchiveRecorder {

    fun record(
        context: Context,
        conversationId: String?,
        archive: AgentCompactionArchive,
    ): Boolean {
        if (conversationId.isNullOrBlank()) return false
        if (archive.archiveId.isBlank() || archive.summary.isBlank()) return false
        return runCatching {
            runBlocking(Dispatchers.IO) {
                ContextArchiveRepository(EtaDatabase.get(context.applicationContext).contextArchiveDao())
                    .recordCompaction(
                        conversationId = conversationId,
                        record = ContextArchiveRepository.ArchiveRecord(
                            archiveId = archive.archiveId,
                            summary = archive.summary,
                            cursorStart = archive.cursorStart,
                            cursorEnd = archive.cursorEnd,
                            coveredUserTurns = archive.coveredUserTurns,
                            sourceMessageCount = archive.sourceMessageCount,
                            sourceFirstMessageId = archive.sourceFirstMessageId,
                            sourceLastMessageId = archive.sourceLastMessageId,
                            generatorVersion = archive.generatorVersion,
                            coveredTurnIds = archive.coveredTurnIds,
                        ),
                    )
            }
            true
        }.getOrDefault(false)
    }
}
