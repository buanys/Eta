package io.github.mangi.eta.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Upsert
import androidx.sqlite.db.SupportSQLiteQuery

@Dao
internal interface MemoryDao {

    @Query(
        // 已删除的条目不进列表：正文已经清空，只会在页面上留一行空白。
        "SELECT * FROM memory_entries WHERE scope = :scope AND status != 'deleted' " +
            "ORDER BY created_at DESC LIMIT :limit",
    )
    suspend fun entries(scope: String, limit: Int = 500): List<MemoryEntryEntity>

    @Query(
        "SELECT * FROM memory_entries WHERE scope = :scope AND status = :status " +
            "ORDER BY created_at DESC",
    )
    suspend fun entriesByStatus(scope: String, status: String): List<MemoryEntryEntity>

    @Query("SELECT * FROM memory_entries WHERE id = :id")
    suspend fun entry(id: String): MemoryEntryEntity?

    @Query(
        "SELECT * FROM memory_entries WHERE scope = :scope AND subject = :subject " +
            "AND status = 'active' ORDER BY updated_at DESC",
    )
    suspend fun activeEntriesOfSubject(scope: String, subject: String): List<MemoryEntryEntity>

    /**
     * FTS5 检索。
     *
     * Room 的 @Fts4 不支持 trigram tokenizer，而中文按字切等于搜不了，
     * 所以 FTS 表建在迁移的原始 SQL 里，这里用 @RawQuery 查。
     * 调用方拼 MATCH 语句，构造方式见 AgentMemoryRepository。
     */
    @RawQuery
    suspend fun searchRaw(query: SupportSQLiteQuery): List<MemoryEntryEntity>

    /**
     * FTS 不可用或未命中时的兜底：子串匹配。
     *
     * 只排除已删除的——`superseded` / `archived` 还要能被查到，
     * 用户问「你之前记的住址不是这个」时模型得找得到旧值。
     * 是否当前有效由 `status` 字段自己说明。
     */
    @Query(
        "SELECT * FROM memory_entries WHERE scope = :scope AND status != 'deleted' " +
            "AND content LIKE '%' || :query || '%' ORDER BY updated_at DESC LIMIT :limit",
    )
    suspend fun searchLike(scope: String, query: String, limit: Int): List<MemoryEntryEntity>

    @Query(
        "SELECT * FROM memory_entries WHERE scope = :scope AND status = 'active' " +
            "AND last_hit_at IS NOT NULL AND last_hit_at >= :since AND confidence >= :minConfidence " +
            "ORDER BY last_hit_at DESC LIMIT :limit",
    )
    suspend fun recentlyHit(
        scope: String,
        since: Long,
        minConfidence: Double = 0.7,
        limit: Int = 20,
    ): List<MemoryEntryEntity>

    @Upsert
    suspend fun upsert(entry: MemoryEntryEntity)

    @Query("DELETE FROM memory_entries WHERE id = :id")
    suspend fun delete(id: String)

    /**
     * 记一次「实际使用」：刷时间、加计数、抬基线强度。
     *
     * 强度上限 2.0——回忆能让记忆更牢，但不能无限加固，
     * 否则一条被反复提起的推断会永远压过新证据。
     */
    @Query(
        "UPDATE memory_entries SET last_hit_at = :at, hit_count = hit_count + 1, " +
            "strength = MIN(2.0, strength + 0.2), " +
            "status = CASE WHEN status = 'dormant' THEN 'active' ELSE status END " +
            "WHERE id IN (:ids)",
    )
    suspend fun touch(ids: List<String>, at: Long)

    @Query("SELECT * FROM memory_entries WHERE status = 'active' AND pinned = 0")
    suspend fun activeUnpinned(): List<MemoryEntryEntity>

    @Query("UPDATE memory_entries SET status = 'dormant', updated_at = :now WHERE id IN (:ids)")
    suspend fun markDormant(ids: List<String>, now: Long): Int

    @Query(
        "UPDATE memory_entries SET status = 'archived', content = '', updated_at = :now " +
            "WHERE status = 'superseded' AND pinned = 0 AND updated_at < :before",
    )
    suspend fun archiveSuperseded(before: Long, now: Long): Int

    /** 过期超过保留期、且没被用户锁定的，清内容转归档。到期本身不注入，这里只是收尾。 */
    @Query(
        "UPDATE memory_entries SET status = 'archived', content = '', updated_at = :now " +
            "WHERE status = 'active' AND pinned = 0 AND expires_at IS NOT NULL AND expires_at < :before",
    )
    suspend fun archiveExpired(before: Long, now: Long): Int

    /** 页面体检用：按状态聚合。 */
    @Query("SELECT status, COUNT(*) AS cnt FROM memory_entries WHERE scope = :scope GROUP BY status")
    suspend fun statusCounts(scope: String): List<StatusCount>

    /**
     * FTS 行数。正常应与非 deleted 条目数一致，对不上就是触发器漏了。
     *
     * 走 RawQuery：`memory_fts` 是运行时建的虚表，不在 Room 的 schema 里，
     * 普通 @Query 校验阶段会报 no such table。
     */
    @RawQuery
    suspend fun rawCount(query: SupportSQLiteQuery): Int

    // ---- 审计 ----

    @Insert
    suspend fun insertAudit(audit: MemoryAuditEntity)

    // 按插入顺序（隐式 rowid）而不是 at 排序：同一毫秒内的多条审计
    // 用 at 排不稳定，冲突时会取错 lastActor。
    @Query("SELECT * FROM memory_audit WHERE entry_id = :entryId ORDER BY rowid DESC")
    suspend fun auditFor(entryId: String): List<MemoryAuditEntity>

    // ---- 联想边 ----

    @Upsert
    suspend fun upsertEdge(edge: MemoryEdgeEntity)

    /**
     * 与这批条目相连的边。
     *
     * 两侧都要查：边按 `a < b` 只存一行，只看 `a` 会漏掉一半邻居。
     * 扇出上限在调用方按权重截断——SQL 里加 LIMIT 会饿死其它节点，
     * 它们是轮流扩的，不是按整批总量截。
     */
    @Query("SELECT * FROM memory_edges WHERE a IN (:ids) OR b IN (:ids)")
    suspend fun edgesTouching(ids: List<String>): List<MemoryEdgeEntity>

    /**
     * 单个节点上的某类边，只取剪枝要看的三列。
     *
     * 两侧都要查：边按 `a < b` 只存一行，只看 `a` 会漏掉一半邻居。
     */
    @Query("SELECT rowid, w, fire_count FROM memory_edges WHERE (a = :id OR b = :id) AND kind = :kind")
    suspend fun edgesOfNode(id: String, kind: String): List<MemoryEdgeRank>

    /**
     * 按 rowid 批量删边。
     *
     * 剪枝一条 DELETE 删完，不逐条往返——一次召回可能同时超限好几个节点。
     * 调用方保证 [rowids] 非空：`IN ()` 在 SQLite 里是语法错误。
     */
    @Query("DELETE FROM memory_edges WHERE rowid IN (:rowids)")
    suspend fun deleteEdges(rowids: List<Long>): Int

    @Query("DELETE FROM memory_edges WHERE w < :minWeight AND last_fired < :before")
    suspend fun pruneWeakEdges(minWeight: Double, before: Long): Int
}
