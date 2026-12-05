package io.github.mangi.eta.data.repository

import io.github.mangi.eta.data.db.MemoryAuditEntity
import io.github.mangi.eta.data.db.MemoryDao
import io.github.mangi.eta.data.db.MemoryEntryEntity
import io.github.mangi.eta.data.db.StatusCount
import androidx.sqlite.db.SupportSQLiteQuery

/** 内存版 DAO：只实现写入流程需要的部分，不碰 Room。 */
internal class FakeMemoryDao : MemoryDao {
    val entries = linkedMapOf<String, MemoryEntryEntity>()
    val audits = mutableListOf<MemoryAuditEntity>()
    val touched = mutableSetOf<String>()
    var searchResult: List<MemoryEntryEntity> = emptyList()

    override suspend fun entries(scope: String, limit: Int): List<MemoryEntryEntity> =
        entries.values.filter { it.scope == scope }.take(limit)

    override suspend fun entriesByStatus(scope: String, status: String): List<MemoryEntryEntity> =
        entries.values.filter { it.scope == scope && it.status == status }

    override suspend fun entry(id: String): MemoryEntryEntity? = entries[id]

    override suspend fun activeEntriesOfSubject(scope: String, subject: String): List<MemoryEntryEntity> =
        entries.values.filter { it.scope == scope && it.subject == subject && it.status == "active" }

    override suspend fun searchRaw(query: SupportSQLiteQuery): List<MemoryEntryEntity> = searchResult

    override suspend fun searchLike(
        scope: String,
        query: String,
        limit: Int,
    ): List<MemoryEntryEntity> = entries.values
        .filter { it.scope == scope && it.status != "deleted" && it.content.contains(query) }
        .take(limit)

    override suspend fun recentlyHit(
        scope: String,
        since: Long,
        minConfidence: Double,
        limit: Int,
    ): List<MemoryEntryEntity> = emptyList()

    override suspend fun upsert(entry: MemoryEntryEntity) {
        entries[entry.id] = entry
    }

    override suspend fun delete(id: String) {
        entries.remove(id)
    }

    override suspend fun touch(ids: List<String>, at: Long) {
        touched += ids
        ids.forEach { id -> entries[id]?.let { entries[id] = it.copy(lastHitAt = at, hitCount = it.hitCount + 1) } }
    }

    override suspend fun archiveSuperseded(before: Long, now: Long): Int = 0

    override suspend fun archiveExpired(before: Long, now: Long): Int = 0

    override suspend fun statusCounts(scope: String): List<StatusCount> =
        entries.values
            .filter { it.scope == scope }
            .groupBy { it.status }
            .map { (status, list) -> StatusCount(status, list.size) }

    override suspend fun rawCount(query: SupportSQLiteQuery): Int = entries.values.count { it.status != "deleted" }

    override suspend fun insertAudit(audit: MemoryAuditEntity) {
        audits += audit
    }

    // 与真实 DAO 一致：按插入顺序倒序，不按 at——同一毫秒内 at 排不稳定。
    override suspend fun auditFor(entryId: String): List<MemoryAuditEntity> =
        audits.filter { it.entryId == entryId }.reversed()
}
