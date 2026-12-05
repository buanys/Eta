package io.github.mangi.eta.data.repository

import android.content.Context
import androidx.sqlite.db.SimpleSQLiteQuery
import io.github.mangi.eta.data.db.MemoryAuditEntity
import io.github.mangi.eta.data.db.MemoryDao
import io.github.mangi.eta.data.db.MemoryDatabase
import io.github.mangi.eta.data.db.MemoryEntryEntity
import io.github.mangi.eta.data.model.MemoryClass
import io.github.mangi.eta.data.model.MemoryDraft
import io.github.mangi.eta.data.model.MemoryDiagnostics
import io.github.mangi.eta.data.model.MemoryEntry
import io.github.mangi.eta.data.model.MemoryForgetResult
import io.github.mangi.eta.data.model.MemoryKind
import io.github.mangi.eta.data.model.MemorySource
import io.github.mangi.eta.data.model.MemoryUpdateResult
import io.github.mangi.eta.data.model.MemoryWriteResult
import io.github.mangi.eta.data.model.defaultImportance
import io.github.mangi.eta.data.model.memoryClass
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
    suspend fun search(
        query: String,
        limit: Int = 20,
        kind: MemoryKind? = null,
        subject: String? = null,
    ): List<MemoryEntry> {
        val trimmed = query.trim().replace("\"", "")
        if (trimmed.isEmpty()) return emptyList()
        // FTS5 的 MATCH 左操作数必须是表名本身；一旦起了别名（AS f），
        // 再用 memory_fts 就会报 no such column，而且会被吞成空结果。
        // 只排除已删除：失效与归档的条目仍要能被查到，状态由 status 说明。
        val sql = buildString {
            append("SELECT e.* FROM memory_entries e ")
            append("JOIN memory_fts ON e.rowid = memory_fts.rowid ")
            append("WHERE memory_fts MATCH ? AND e.scope = ? AND e.status != ?")
            if (kind != null) append(" AND e.kind = ?")
            if (!subject.isNullOrBlank()) append(" AND e.subject = ?")
            append(" ORDER BY e.updated_at DESC LIMIT ?")
        }
        val args = mutableListOf<Any>(trimmed, scope, MemoryEntry.STATUS_DELETED)
        kind?.let { args += it.wire }
        if (!subject.isNullOrBlank()) args += subject
        args += limit
        val byFts = runCatching { dao.searchRaw(SimpleSQLiteQuery(sql, args.toTypedArray())) }
            .getOrElse { emptyList() }
        // FTS 未命中（索引未跟进、分词边界）时退回子串匹配，
        // 免得「明明记过却搜不到」被模型读成「没有记忆」。
        val rows = byFts.ifEmpty {
            runCatching { dao.searchLike(scope, trimmed, limit) }
                .getOrElse { emptyList() }
                .filter { kind == null || it.kind == kind.wire }
                .filter { subject.isNullOrBlank() || it.subject == subject }
        }
        return rows.map { it.toModel() }
    }

    /** 近段时间被用到过的条目，作为召回的一路。低置信度的不进来。 */
    suspend fun recentlyHit(since: Long, limit: Int = 20): List<MemoryEntry> =
        dao.recentlyHit(scope, since, limit = limit).map { it.toModel() }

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
        val importance = draft.importance ?: draft.kind.defaultImportance
        if (importance < 0.0 || importance > 1.0) {
            return MemoryWriteResult.Rejected("importance 必须在 0–1 之间")
        }
        val subject = draft.subject.trim()
        subjectError(subject)?.let { return MemoryWriteResult.Rejected(it) }
        if (hitsTaboo(draft)) return MemoryWriteResult.Rejected("命中该作用域内的禁忌")

        val now = System.currentTimeMillis()
        val siblings = dao.activeEntriesOfSubject(scope, subject)

        // 去重：同 subject、同 kind、内容高度重合 → 更新而不是新增
        val duplicate = siblings.firstOrNull {
            it.kind == draft.kind.wire && similar(it.content, draft.content)
        }
        if (duplicate != null) {
            val merged = duplicate.copy(
                confidence = maxOf(duplicate.confidence, draft.confidence),
                importance = maxOf(duplicate.importance, importance),
                updatedAt = now,
                revision = duplicate.revision + 1,
            )
            dao.upsert(merged)
            audit(merged.id, "updated", draft.source, "merged duplicate")
            return MemoryWriteResult.Updated(merged.toModel())
        }

        // 取代：只按调用方显式给的名单，代码不猜哪两条互相矛盾。
        // subject 的粒度是 `user`，代码判断不了「住成都」和「用小米」矛不矛盾——
        // 它们不矛盾，按 subject 比较却会被判成一组。语义交给模型，代码只当守卫。
        val targets = mutableListOf<MemoryEntryEntity>()
        draft.supersedes.distinct().forEach { targetId ->
            val target = dao.entry(targetId)
                ?: return MemoryWriteResult.Rejected("要取代的条目不存在：$targetId")
            if (target.scope != scope) {
                return MemoryWriteResult.Rejected("不能取代其他作用域的条目：$targetId")
            }
            if (target.status != MemoryEntry.STATUS_ACTIVE) {
                return MemoryWriteResult.Rejected("只有 active 的条目可以被取代：$targetId")
            }
            if (MemoryKind.fromWire(target.kind).memoryClass == MemoryClass.RULE &&
                draft.source != MemorySource.USER
            ) {
                return MemoryWriteResult.Rejected("规矩类记忆只能由用户取代：$targetId")
            }
            targets += target
        }

        val newId = UUID.randomUUID().toString()
        val entity = MemoryEntryEntity(
            id = newId,
            scope = scope,
            kind = draft.kind.wire,
            subject = subject,
            content = draft.content,
            payloadJson = draft.payloadJson,
            confidence = draft.confidence,
            importance = importance,
            strength = 1.0,
            expiresAt = draft.expiresAt
                ?: if (draft.kind == MemoryKind.INFERENCE) now + INFERENCE_TTL_MS else null,
            pinned = if (draft.pinned) 1 else 0,
            source = draft.source.wire,
            evidenceId = draft.evidenceId,
            status = MemoryEntry.STATUS_ACTIVE,
            validFrom = now,
            createdAt = now,
            updatedAt = now,
        )
        dao.upsert(entity)

        targets.forEach { old ->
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

        audit(newId, "created", draft.source, null)
        return MemoryWriteResult.Added(entity.toModel())
    }

    /** 页面体检：各状态计数 + 检索索引行数。只读，出错不抛。 */
    suspend fun diagnostics(): MemoryDiagnostics {
        val counts = runCatching { dao.statusCounts(scope) }
            .getOrNull().orEmpty()
            .associate { it.status to it.cnt }
        return MemoryDiagnostics(
            active = counts[MemoryEntry.STATUS_ACTIVE] ?: 0,
            superseded = counts[MemoryEntry.STATUS_SUPERSEDED] ?: 0,
            archived = counts[MemoryEntry.STATUS_ARCHIVED] ?: 0,
            ftsRows = runCatching {
                dao.rawCount(SimpleSQLiteQuery("SELECT COUNT(*) FROM memory_fts"))
            }.getOrDefault(-1),
        )
    }

    /** 乐观锁更新。冲突时把「谁改的」一起返回，模型据此决定要不要重试。 */
    suspend fun update(
        id: String,
        expectedRevision: Long,
        content: String? = null,
        confidence: Double? = null,
        importance: Double? = null,
        pinned: Boolean? = null,
        actor: MemorySource = MemorySource.MODEL,
    ): MemoryUpdateResult {
        val current = dao.entry(id) ?: return MemoryUpdateResult.Missing(id)
        // 用户锁过的条目，模型改不动。否则「锁定」只是句空话。
        if (current.pinned != 0 && actor != MemorySource.USER) {
            return MemoryUpdateResult.Locked(current.toModel())
        }
        // 规矩类（授权 / 约束 / 禁忌）归用户。模型不能改，也不能替用户撤销。
        if (MemoryKind.fromWire(current.kind).memoryClass == MemoryClass.RULE &&
            actor != MemorySource.USER
        ) {
            return MemoryUpdateResult.Locked(current.toModel())
        }
        // 锁本身也只有用户能改：模型不能给自己松绑。
        if (pinned != null && actor != MemorySource.USER) {
            return MemoryUpdateResult.Locked(current.toModel())
        }
        if (current.revision != expectedRevision) {
            val lastActor = dao.auditFor(id).firstOrNull()?.actor ?: MemorySource.MODEL.wire
            return MemoryUpdateResult.Conflict(current.toModel(), lastActor)
        }
        val now = System.currentTimeMillis()
        val updated = current.copy(
            content = content ?: current.content,
            confidence = confidence ?: current.confidence,
            importance = importance?.coerceIn(0.0, 1.0) ?: current.importance,
            pinned = when (pinned) {
                null -> current.pinned
                true -> 1
                false -> 0
            },
            updatedAt = now,
            revision = current.revision + 1,
        )
        dao.upsert(updated)
        audit(id, "updated", actor, null)
        return MemoryUpdateResult.Ok(updated.toModel())
    }

    /** 升格：推断 → 事实。source 一并改为 user，否则违反 kind 的写入规则。 */
    /** 升格：inference → fact。锁定的条目模型碰不了。 */
    suspend fun confirm(id: String, actor: MemorySource = MemorySource.MODEL): MemoryUpdateResult {
        val current = dao.entry(id) ?: return MemoryUpdateResult.Missing(id)
        if (current.pinned != 0 && actor != MemorySource.USER) {
            return MemoryUpdateResult.Locked(current.toModel())
        }
        if (current.kind != MemoryKind.INFERENCE.wire) {
            return MemoryUpdateResult.Ok(current.toModel())
        }
        val now = System.currentTimeMillis()
        val promoted = current.copy(
            kind = MemoryKind.FACT.wire,
            source = MemorySource.USER.wire,
            confidence = maxOf(current.confidence, 0.9),
            importance = maxOf(current.importance, MemoryKind.FACT.defaultImportance),
            // 升格就是「以后都算数」，不再自动过期。
            expiresAt = null,
            updatedAt = now,
            revision = current.revision + 1,
        )
        dao.upsert(promoted)
        audit(id, "confirmed", MemorySource.USER, "promoted from inference")
        return MemoryUpdateResult.Ok(promoted.toModel())
    }

    /** 删除：清空内容，状态置 deleted。审计事件保留，链上没有内容。 */
    suspend fun forget(
        id: String,
        reason: String,
        actor: MemorySource = MemorySource.MODEL,
    ): MemoryForgetResult {
        val current = dao.entry(id) ?: return MemoryForgetResult.Missing(id)
        // 用户锁定的条目，模型删不掉——否则「锁定」挡不住最彻底的破坏。
        if (current.pinned != 0 && actor != MemorySource.USER) {
            return MemoryForgetResult.Locked(id)
        }
        // 规矩类同理：模型能记住规矩，但不能替用户撤销一条规矩。
        if (MemoryKind.fromWire(current.kind).memoryClass == MemoryClass.RULE &&
            actor != MemorySource.USER
        ) {
            return MemoryForgetResult.Locked(id)
        }
        val now = System.currentTimeMillis()
        dao.upsert(
            current.copy(
                status = MemoryEntry.STATUS_DELETED,
                content = "",
                updatedAt = now,
                revision = current.revision + 1,
            ),
        )
        audit(id, "deleted", actor, reason)
        return MemoryForgetResult.Ok
    }

    /**
     * 记录一次「实际使用」。
     *
     * 只在记忆真的被说出来之后调用——注入进上下文不算。常驻的规矩每轮都在，
     * 注入即命中的话 `last_hit_at` 永远新鲜，衰减与「最近使用」召回都会失效。
     */
    suspend fun recordUsage(ids: List<String>) {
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
                // 与读取路径同一套判据：subject 冒号后的关键词 + 禁忌正文。
                // 只比完整 subject 的话，topic:工作 永远匹配不到 app:微信。
                val topic = taboo.subject.substringAfter(':', "").trim()
                val body = taboo.content.trim()
                (topic.isNotEmpty() &&
                    (draft.subject.contains(topic) || draft.content.contains(topic))) ||
                    (body.isNotEmpty() && draft.content.contains(body))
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

        /** 二元组 Jaccard ≥ 0.6 视为重复。换个说法、调个语序不会漏。 */
        private fun similar(a: String, b: String): Boolean {
            val left = bigrams(a)
            val right = bigrams(b)
            if (left.isEmpty() || right.isEmpty()) return a.trim() == b.trim()
            val intersection = left.count { it in right }
            val union = left.size + right.size - intersection
            return union > 0 && intersection.toDouble() / union >= DUPLICATE_JACCARD
        }

        private fun bigrams(text: String): Set<String> {
            val clean = text.filter { it.isLetterOrDigit() }
            if (clean.length < 2) return emptySet()
            return (0 until clean.length - 1).mapTo(HashSet()) { clean.substring(it, it + 2) }
        }

        /** subject 受控词表：前缀不在白名单里就拒，避免「微信 / WeChat」变成两个主体。 */
        private fun subjectError(subject: String): String? {
            if (subject.isBlank()) return "subject 不能为空"
            if (subject == "user" || subject == "device") return null
            val prefix = subject.substringBefore(':', "")
            val name = subject.substringAfter(':', "").trim()
            if (prefix !in SUBJECT_PREFIXES) {
                return "subject 只能用 user / device / app:<名> / place:<地点> / topic:<主题> / person:<人名>"
            }
            if (name.isEmpty()) return "subject 的冒号后不能为空，例如 $prefix:名字"
            if (name.length > 40) return "subject 的冒号后不能超过 40 字"
            return null
        }

        private const val DUPLICATE_JACCARD = 0.6
        private const val INFERENCE_TTL_MS = 30L * 86_400_000L
        private val SUBJECT_PREFIXES = setOf("app", "place", "topic", "person")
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
    importance = importance,
    strength = strength,
    expiresAt = expiresAt,
    pinned = pinned,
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
