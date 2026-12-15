package io.github.mangi.eta.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
internal interface ContextConstraintDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(constraint: ContextConstraintEntity)

    @Query(
        "SELECT * FROM context_constraints WHERE conversation_id = :conversationId AND active = 1 " +
            "ORDER BY created_at ASC"
    )
    suspend fun activeFor(conversationId: String): List<ContextConstraintEntity>

    @Query("SELECT * FROM context_constraints")
    suspend fun all(): List<ContextConstraintEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(rows: List<ContextConstraintEntity>)

    @Query("DELETE FROM context_constraints")
    suspend fun deleteAll()

    @Query("SELECT * FROM context_constraints WHERE id = :id")
    suspend fun find(id: String): ContextConstraintEntity?

    @Query(
        "UPDATE context_constraints SET active = 0, version = version + 1, updated_at = :now " +
            "WHERE id = :id AND conversation_id = :conversationId"
    )
    suspend fun deactivate(id: String, conversationId: String, now: Long): Int
}
