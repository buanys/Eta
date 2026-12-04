package io.github.mangi.eta.data.repository

import android.content.Context
import androidx.sqlite.db.SimpleSQLiteQuery
import io.github.mangi.eta.data.db.MemoryAuditEntity
import io.github.mangi.eta.data.db.MemoryDao
import io.github.mangi.eta.data.db.MemoryDatabase
import io.github.mangi.eta.data.db.MemoryEntryEntity
import io.github.mangi.eta.data.model.MemoryDraft
import io.github.mangi.eta.data.model.MemoryEntry
import io.github.mangi.eta.data.model.MemoryKind
import io.github.mangi.eta.data.model.MemorySource
import io.github.mangi.eta.data.model.MemoryUpdateResult
import io.github.mangi.eta.data.model.MemoryWriteResult
import java.util.UUID

/**
 * 记忆读写。
 *
 * scope 在构造时绑定，查询接口不带 scope 参数——漏传一次就是跨作用域读，
 * 助理念到 App 的私人记录，而且不报错。宁可让调用方多写一行 `forScope(...)`。
 */
internal class MemoryRepository(
    private val dao: MemoryDao,
    private val scope: String,
) {

    // ---- 读 ----

    suspend fun entries(limit: Int = 500): List<MemoryEntry> =
        dao.entries(scope, limit).map { it.toModel() }

    suspend fun active(): List<MemoryEntry> =
        dao.entriesByStatus(scope, MemoryEntry.STATUS_ACTIVE).map { it.toModel() }

    suspend fun get(id: String): MemoryEntry? = dao.entry(id)?.toModel()

    /**
     * 全文检索。
     *
     * FTS5 + trigram：中文按子串匹配，不需要分词。
     * 用 @RawQuery 是因为 FTS 表建在原始 SQL 里，Room 不认识它。
     */
    suspend fun search(query: String, limit: Int = 20): List<MemoryEntry> {
        val trimmed = query.trim().replace("\"", "")
        if (trimmed.isEmpty()) return emptyList()
        // FTS5 的 MATCH 左操作数必须是表名本身；一旦起了别名（AS f），
        // 再用 memory_fts 就会报 no such column，而且会被吞成空结果。
        val sql = "SELECT e.* FROM memory_entries e " +
            "JOIN memory_fts ON e.rowid = memory_fts.rowid " +
            "WHERE memory_fts MATCH ? AND e.scope = ? AND e.status = ? " +
            "ORDER BY e.updated_at DESC LIMIT ?"
        val args = arrayOf<Any>(trimmed, scope, MemoryEntry.STATUS_ACTIVE, limit)
        val byFts = runCatching { dao.searchRaw(SimpleSQLiteQuery(sql, args)) }
            .getOrElse { emptyList() }
        // FTS 未命中（索引未跟进、分词边界）时退回子串匹配，
        // 免得「明明记过却搜不到」被模型读成「没有记忆」。
        val rows = byFts.ifEmpty {
            runCatching { dao.searchLike(scope, MemoryEntry.STATUS_ACTIVE, trimmed, limit) }
                .getOrElse { emptyList() }
        }
        return rows.map { it.toModel() }
    }

    /** 近段时间被用到过的条目，作为召回的一路。 */
    suspend fun recentlyHit(since: Long, limit: Int = 20): List<MemoryEntry> =
        dao.recentlyHit(scope, since, limit).map { it.toModel() }

    /** 该作用域内的禁忌。读取时先于其他条目过滤。 */
    suspend fun taboos(): List<MemoryEntry> =
        dao.entriesByStatus(scope, MemoryEntry.STATUS_ACTIVE)
            .filter { it.kind == MemoryKind.TABOO.wire }
            .map { it.toModel() }

    suspend fun audit(entryId: String) = dao.auditFor(entryId)

    // ---- 写 ----

    /**
     * 写入流程：闸门 → 禁忌 → 去重 → 冲突 → 落库。
     *
     * 每一步拒绝都要说明原因，否则调用方无法修正，只会反复撞同一堵墙。
     */
    suspend fun add(draft: MemoryDraft): MemoryWriteResult {
        val cap = confidenceCap(draft.kind, draft.source)
            ?: return MemoryWriteResult.Rejected("${draft.kind.wire} 不允许由 ${draft.source.wire} 写入")
        if (draft.confidence > cap) {
            return MemoryWriteResult.Rejected("${draft.kind.wire} 的置信度上限是 $cap")
        }
        if (draft.content.isBlank()) return MemoryWriteResult.Rejected("内容不能为空")
        if (hitsTaboo(draft)) return MemoryWriteResult.Rejected("命中该作用域内的禁忌")

        val now = System.currentTimeMillis()
        val siblings = dao.activeEntriesOfSubject(scope, draft.subject)

        // 去重：同 subject、同 kind、内容高度重合 → 更新而不是新增
        val duplicate = siblings.firstOrNull {
            it.kind == draft.kind.wire && similar(it.content, draft.content)
        }
        if (duplicate != null) {
            val merged = duplicate.copy(
                confidence = maxOf(duplicate.confidence, draft.confidence),
                updatedAt = now,
                revision = duplicate.revision + 1,
            )
            dao.upsert(merged)
            audit(merged.id, "updated", draft.source, "merged duplicate")
            return MemoryWriteResult.Updated(merged.toModel())
        }

        // 冲突：同 subject 同 kind 的旧条目失效，不删除
        val newId = UUID.randomUUID().toString()
        siblings.filter { it.kind == draft.kind.wire }.forEach { old ->
            dao.upsert(
                old.copy(
                    status = MemoryEntry.STATUS_SUPERSEDED,
                    validTo = now,
                    supersededBy = newId,
                    updatedAt = now,
                    revision = old.revision + 1,
                ),
            )
            audit(old.id, "superseded", draft.source, "replaced by $newId")
        }

        val entity = MemoryEntryEntity(
            id = newId,
            scope = scope,
            kind = draft.kind.wire,
            subject = draft.subject,
            content = draft.content,
            payloadJson = draft.payloadJson,
            confidence = draft.confidence,
            source = draft.source.wire,
            evidenceId = draft.evidenceId,
            status = MemoryEntry.STATUS_ACTIVE,
            validFrom = now,
            createdAt = now,
            updatedAt = now,
        )
        dao.upsert(entity)
        audit(newId, "created", draft.source, null)
        return MemoryWriteResult.Added(entity.toModel())
    }

    /** 乐观锁更新。冲突时把「谁改的」一起返回，模型据此决定要不要重试。 */
    suspend fun update(
        id: String,
        expectedRevision: Long,
        content: String? = null,
        confidence: Double? = null,
        actor: MemorySource = MemorySource.MODEL,
    ): MemoryUpdateResult {
        val current = dao.entry(id) ?: return MemoryUpdateResult.Missing(id)
        if (current.revision != expectedRevision) {
            val lastActor = dao.auditFor(id).firstOrNull()?.actor ?: MemorySource.MODEL.wire
            return MemoryUpdateResult.Conflict(current.toModel(), lastActor)
        }
        val now = System.currentTimeMillis()
        val updated = current.copy(
            content = content ?: current.content,
            confidence = confidence ?: current.confidence,
            updatedAt = now,
            revision = current.revision + 1,
        )
        dao.upsert(updated)
        audit(id, "updated", actor, null)
        return MemoryUpdateResult.Ok(updated.toModel())
    }

    /** 升格：推断 → 事实。source 一并改为 user，否则违反 kind 的写入规则。 */
    suspend fun confirm(id: String): MemoryUpdateResult {
        val current = dao.entry(id) ?: return MemoryUpdateResult.Missing(id)
        if (current.kind != MemoryKind.INFERENCE.wire) {
            return MemoryUpdateResult.Ok(current.toModel())
        }
        val now = System.currentTimeMillis()
        val promoted = current.copy(
            kind = MemoryKind.FACT.wire,
            source = MemorySource.USER.wire,
            confidence = maxOf(current.confidence, 0.9),
            updatedAt = now,
            revision = current.revision + 1,
        )
        dao.upsert(promoted)
        audit(id, "confirmed", MemorySource.USER, "promoted from inference")
        return MemoryUpdateResult.Ok(promoted.toModel())
    }

    /** 删除：清空内容，状态置 deleted。审计事件保留，链上没有内容。 */
    suspend fun forget(id: String, reason: String) {
        val current = dao.entry(id) ?: return
        val now = System.currentTimeMillis()
        dao.upsert(
            current.copy(
                status = MemoryEntry.STATUS_DELETED,
                content = "",
                updatedAt = now,
                revision = current.revision + 1,
            ),
        )
        audit(id, "deleted", MemorySource.USER, reason)
    }

    /** run 结束时批量刷新命中记录，不在读路径上开写事务。 */
    suspend fun flushHits(ids: List<String>) {
        if (ids.isEmpty()) return
        dao.touch(ids.distinct(), System.currentTimeMillis())
    }

    // ---- 内部 ----

    private suspend fun hitsTaboo(draft: MemoryDraft): Boolean {
        if (draft.kind == MemoryKind.TABOO) return false
        return dao.entriesByStatus(scope, MemoryEntry.STATUS_ACTIVE)
            .asSequence()
            .filter { it.kind == MemoryKind.TABOO.wire }
            .any { taboo ->
                val topic = taboo.subject
                val body = taboo.content
                (topic.isNotBlank() && (draft.subject.contains(topic) || draft.content.contains(topic))) ||
                    (body.isNotBlank() && draft.content.contains(body))
            }
    }

    private suspend fun audit(entryId: String, action: String, actor: MemorySource, note: String?) {
        dao.insertAudit(
            MemoryAuditEntity(
                id = UUID.randomUUID().toString(),
                entryId = entryId,
                action = action,
                actor = actor.wire,
                at = System.currentTimeMillis(),
                note = note,
            ),
        )
    }

    companion object {
        fun forScope(context: Context, scope: String): MemoryRepository =
            MemoryRepository(MemoryDatabase.get(context).memoryDao(), scope)

        fun confidenceCap(kind: MemoryKind, source: MemorySource): Double? = when {
            source == MemorySource.IMPORT -> 0.8
            kind == MemoryKind.FACT && source != MemorySource.USER && source != MemorySource.TOOL -> null
            kind == MemoryKind.AUTHORIZATION || kind == MemoryKind.TABOO ->
                if (source == MemorySource.USER) 1.0 else null
            kind == MemoryKind.INFERENCE -> 0.5
            kind == MemoryKind.PREFERENCE || kind == MemoryKind.CONSTRAINT -> 0.9
            else -> 1.0
        }

        /** 粗粒度相似：互相包含或完全相同。够挡住多数重复写入。 */
        private fun similar(a: String, b: String): Boolean {
            if (a == b) return true
            val shorter = if (a.length <= b.length) a else b
            val longer = if (a.length <= b.length) b else a
            return shorter.length >= 6 && longer.contains(shorter)
        }
    }
}

private fun MemoryEntryEntity.toModel() = MemoryEntry(
    id = id,
    scope = scope,
    kind = MemoryKind.fromWire(kind),
    subject = subject,
    content = content,
    payloadJson = payloadJson,
    confidence = confidence,
    source = MemorySource.fromWire(source),
    evidenceId = evidenceId,
    status = status,
    validFrom = validFrom,
    validTo = validTo,
    supersededBy = supersededBy,
    revision = revision,
    createdAt = createdAt,
    updatedAt = updatedAt,
    lastHitAt = lastHitAt,
    hitCount = hitCount,
)
