package com.gardenapp.core.database.entities

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * A change made without signal, waiting to be sent. Unlike the caches beside it, this
 * exists nowhere else: losing the row loses the gardener's work.
 *
 * A newer change to the same thing has the same [key], so it replaces the older one.
 */
@Entity(tableName = "pending_changes")
data class PendingChangeEntity(
    @PrimaryKey val key: String,
    val kind: String,
    @ColumnInfo(name = "target_id") val targetId: Int,
    val value: String,
    val day: String,          // when it was made, YYYY-MM-DD
    val label: String,        // what to call it if the server turns it down
    @ColumnInfo(name = "created_at") val createdAt: Long = System.currentTimeMillis(),
    val error: String? = null,   // set once turned down, until the user has been told
)
