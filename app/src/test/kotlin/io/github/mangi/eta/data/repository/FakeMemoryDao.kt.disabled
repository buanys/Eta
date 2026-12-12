package io.github.mangi.eta.data.repository

import io.github.mangi.eta.data.db.MemoryAuditEntity
import io.github.mangi.eta.data.db.MemoryDao
import io.github.mangi.eta.data.db.MemoryEdgeEntity
import io.github.mangi.eta.data.db.MemoryEdgeRank
import io.github.mangi.eta.data.db.MemoryEntryEntity
import io.github.mangi.eta.data.db.StatusCount
import androidx.sqlite.db.SupportSQLiteQuery

/** 内存版 DAO：只实现写入流程需要的部分，不碰 Room。 */
internal class FakeMemoryDao : MemoryDao {
    val entries = linkedMapOf<String, MemoryEntryEntity>()
    val audits = mutableListOf<MemoryAuditEntity>()
    val edges = linkedMapOf<Pair<String, String>, MemoryEdgeEntity>()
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
        ids.forEach { id ->
            entries[id]?.let {
                entries[id] = it.copy(
                    lastHitAt = at,
                    hitCount = it.hitCount + 1,
                    status = if (it.status == "dormant") "active" else it.status,
                )
            }
        }
    }

    override suspend fun activeUnpinned(): List<MemoryEntryEntity> =
        entries.values.filter { it.status == "active" && it.pinned == 0 }

    override suspend fun markDormant(ids: List<String>, now: Long): Int {
        var changed = 0
        ids.forEach { id ->
            entries[id]?.let {
                if (it.status == "active") {
                    entries[id] = it.copy(status = "dormant", updatedAt = now)
                    changed++
                }
            }
        }
        return changed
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

    // ---- 联想边 ----

    override suspend fun upsertEdge(edge: MemoryEdgeEntity) {
        edges[edge.a to edge.b] = edge
    }

    override suspend fun edgesTouching(ids: List<String>): List<MemoryEdgeEntity> =
        edges.values.filter { it.a in ids || it.b in ids }

    // rowid 用插入序下标模拟：与真实库一样只保证同一进程内稳定。
    override suspend fun edgesOfNode(id: String, kind: String): List<MemoryEdgeRank> =
        edges.values.mapIndexedNotNull { index, edge ->
            if ((edge.a == id || edge.b == id) && edge.kind == kind) {
                MemoryEdgeRank(rowid = index.toLong(), w = edge.w, fireCount = edge.fireCount)
            } else {
                null
            }
        }

    override suspend fun deleteEdges(rowids: List<Long>): Int {
        if (rowids.isEmpty()) return 0
        val keys = edges.keys.toList()
        var removed = 0
        rowids.forEach { rowid ->
            val key = keys.getOrNull(rowid.toInt()) ?: return@forEach
            if (edges.remove(key) != null) removed++
        }
        return removed
    }

    override suspend fun pruneWeakEdges(minWeight: Double, before: Long): Int {
        val doomed = edges.values.filter { it.w < minWeight && it.lastFired < before }
        doomed.forEach { edges.remove(it.a to it.b) }
        return doomed.size
    }
}
