package io.github.mangi.eta.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
internal interface ContextArchiveDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEpisode(episode: ContextEpisodeEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEntry(entry: ContextArchiveEntryEntity)

    @Query(
        "SELECT * FROM context_episodes WHERE conversation_id = :conversationId " +
            "ORDER BY last_activity_at DESC LIMIT 1"
    )
    suspend fun latestEpisode(conversationId: String): ContextEpisodeEntity?

    @Query("SELECT * FROM context_archive_entries WHERE id = :id")
    suspend fun entry(id: String): ContextArchiveEntryEntity?

    @Query(
        "SELECT * FROM context_archive_entries WHERE conversation_id = :conversationId " +
            "ORDER BY created_at DESC"
    )
    suspend fun entriesForConversation(conversationId: String): List<ContextArchiveEntryEntity>

    @Query(
        "SELECT * FROM context_archive_entries WHERE status != 'pruned' " +
            "ORDER BY created_at DESC LIMIT :limit"
    )
    suspend fun recentEntries(limit: Int): List<ContextArchiveEntryEntity>

    @Query(
        "SELECT * FROM context_archive_entries WHERE status != 'pruned' " +
            "AND (:conversationId IS NULL OR conversation_id = :conversationId) " +
            "AND summary LIKE '%' || :query || '%' " +
            "ORDER BY created_at DESC LIMIT :limit"
    )
    suspend fun searchBySummary(
        query: String,
        conversationId: String?,
        limit: Int,
    ): List<ContextArchiveEntryEntity>

    @Query("SELECT * FROM context_archive_entries WHERE status != 'pruned'")
    suspend fun allLiveEntries(): List<ContextArchiveEntryEntity>

    @Query(
        "UPDATE context_archive_entries SET hit_count = hit_count + 1, " +
            "last_hit_at = :now, strength = :strength WHERE id = :id"
    )
    suspend fun markHit(id: String, now: Long, strength: Double)

    @Query(
        "UPDATE context_archive_entries SET strength = :strength, status = :status, " +
            "summary = CASE WHEN :clearSummary THEN '' ELSE summary END WHERE id = :id"
    )
    suspend fun applyDecay(id: String, strength: Double, status: String, clearSummary: Boolean)

    @Query(
        "UPDATE context_archive_entries SET status = :status, strength = :strength, " +
            "pinned = :pinned WHERE id = :id"
    )
    suspend fun setStatus(id: String, status: String, strength: Double, pinned: Boolean)

    @Query("UPDATE context_episodes SET status = :status, last_activity_at = :now WHERE id = :id")
    suspend fun setEpisodeStatus(id: String, status: String, now: Long)

    @Query("SELECT * FROM context_episodes")
    suspend fun allEpisodes(): List<ContextEpisodeEntity>

    @Query("SELECT * FROM context_archive_entries")
    suspend fun allEntries(): List<ContextArchiveEntryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEpisodes(rows: List<ContextEpisodeEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEntries(rows: List<ContextArchiveEntryEntity>)

    @Query("DELETE FROM context_archive_entries WHERE conversation_id = :conversationId")
    suspend fun deleteEntries(conversationId: String)

    @Query("DELETE FROM context_archive_entries")
    suspend fun deleteAllEntries()

    @Query("DELETE FROM context_episodes")
    suspend fun deleteAllEpisodes()

    @Query("DELETE FROM context_episodes WHERE conversation_id = :conversationId")
    suspend fun deleteEpisodes(conversationId: String)
}
