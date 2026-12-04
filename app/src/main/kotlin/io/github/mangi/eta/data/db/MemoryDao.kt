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
        "SELECT * FROM memory_entries WHERE scope = :scope " +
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

    /** FTS 不可用或未命中时的兜底：子串匹配。 */
    @Query(
        "SELECT * FROM memory_entries WHERE scope = :scope AND status = :status " +
            "AND content LIKE '%' || :query || '%' ORDER BY updated_at DESC LIMIT :limit",
    )
    suspend fun searchLike(scope: String, status: String, query: String, limit: Int): List<MemoryEntryEntity>

    @Query(
        "SELECT * FROM memory_entries WHERE scope = :scope AND status = 'active' " +
            "AND last_hit_at IS NOT NULL AND last_hit_at >= :since " +
            "ORDER BY last_hit_at DESC LIMIT :limit",
    )
    suspend fun recentlyHit(scope: String, since: Long, limit: Int = 20): List<MemoryEntryEntity>

    @Upsert
    suspend fun upsert(entry: MemoryEntryEntity)

    @Query("DELETE FROM memory_entries WHERE id = :id")
    suspend fun delete(id: String)

    @Query(
        "UPDATE memory_entries SET last_hit_at = :at, hit_count = hit_count + 1 " +
            "WHERE id IN (:ids)",
    )
    suspend fun touch(ids: List<String>, at: Long)

    @Query(
        "UPDATE memory_entries SET status = 'archived', content = '', updated_at = :now " +
            "WHERE status = 'superseded' AND updated_at < :before",
    )
    suspend fun archiveSuperseded(before: Long, now: Long): Int

    // ---- 审计 ----

    @Insert
    suspend fun insertAudit(audit: MemoryAuditEntity)

    // 按插入顺序（隐式 rowid）而不是 at 排序：同一毫秒内的多条审计
    // 用 at 排不稳定，冲突时会取错 lastActor。
    @Query("SELECT * FROM memory_audit WHERE entry_id = :entryId ORDER BY rowid DESC")
    suspend fun auditFor(entryId: String): List<MemoryAuditEntity>
}
