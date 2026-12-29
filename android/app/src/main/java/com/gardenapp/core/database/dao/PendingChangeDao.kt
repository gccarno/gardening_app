package com.gardenapp.core.database.dao

import androidx.room.*
import com.gardenapp.core.database.entities.PendingChangeEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface PendingChangeDao {
    @Query("SELECT * FROM pending_changes WHERE error IS NULL ORDER BY created_at")
    fun waiting(): Flow<List<PendingChangeEntity>>

    @Query("SELECT * FROM pending_changes WHERE error IS NOT NULL ORDER BY created_at")
    fun rejected(): Flow<List<PendingChangeEntity>>

    @Query("SELECT * FROM pending_changes WHERE `key` = :key AND error IS NULL")
    suspend fun getWaiting(key: String): PendingChangeEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(change: PendingChangeEntity)

    /** Leaves a change that replaced this one while it was being sent. */
    @Query("DELETE FROM pending_changes WHERE `key` = :key AND created_at = :createdAt")
    suspend fun delete(key: String, createdAt: Long)

    @Query("UPDATE pending_changes SET error = :error WHERE `key` = :key AND created_at = :createdAt")
    suspend fun reject(key: String, createdAt: Long, error: String)

    @Query("DELETE FROM pending_changes")
    suspend fun deleteAll()
}
