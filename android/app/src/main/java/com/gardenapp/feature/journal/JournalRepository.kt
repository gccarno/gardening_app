package com.gardenapp.feature.journal

import com.gardenapp.core.database.dao.CacheDao
import com.gardenapp.core.database.entities.CacheMetaEntity
import com.gardenapp.core.database.entities.JOURNAL_PREFIX
import com.gardenapp.core.model.JournalEntry
import com.gardenapp.core.model.JournalPage
import com.gardenapp.core.network.ApiService
import com.gardenapp.core.network.NetworkResult
import com.gardenapp.core.network.toNetworkError
import com.gardenapp.core.offline.Outbox
import com.gardenapp.core.offline.isNewNote
import com.gardenapp.core.offline.newNoteChange
import com.gardenapp.core.offline.with
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class JournalRepository @Inject constructor(
    private val api: ApiService,
    private val cacheDao: CacheDao,
    private val json: Json,
    private val outbox: Outbox,
) {
    /** Changes when a new note is kept for later, sent or turned down. */
    val unsent: Flow<List<Int>>
        get() = outbox.waiting.map { all -> all.filter { it.isNewNote }.map { it.targetId } }.distinctUntilChanged()

    /** Without signal, the first page as it last was. */
    suspend fun getJournal(gardenId: Int, page: Int): NetworkResult<JournalPage> = try {
        val fresh = api.getJournal(gardenId, page)
        if (page == 1) cacheDao.upsertMeta(CacheMetaEntity("$JOURNAL_PREFIX$gardenId", json.encodeToString(fresh)))
        NetworkResult.Success(fresh.with(outbox.waiting.first(), gardenId))
    } catch (e: Exception) {
        val error = e.toNetworkError("JournalRepo")
        val stored = cacheDao.getMeta("$JOURNAL_PREFIX$gardenId")?.let { json.decodeFromString<JournalPage>(it.value) }
        // With nothing stored, what was just written should still show.
        val offline = (stored ?: JournalPage(0, 1, emptyList())).with(outbox.waiting.first(), gardenId)
        if (page == 1 && (error.code ?: 500) >= 500 && (stored != null || offline.entries.isNotEmpty())) {
            NetworkResult.Success(offline)
        } else error
    }

    /** Without signal this is kept and sent later, and still succeeds. */
    suspend fun createEntry(
        gardenId: Int,
        title: String,
        body: String?,
        entryDate: String,
        tags: List<String>,
    ): NetworkResult<JournalEntry?> = outbox.addNote(
        newNoteChange(JournalEntry(0, gardenId, null, entryDate, title, body, tags, createdAt = ""))
    )

    suspend fun deleteEntry(id: Int): NetworkResult<Unit> = if (id < 0) {
        val change = outbox.findNew(id)
        if (change != null && outbox.cancel(change.key)) NetworkResult.Success(Unit)
        else NetworkResult.Error("It has just been sent. Please try again")
    } else try {
        api.deleteJournalEntry(id)
        NetworkResult.Success(Unit)
    } catch (e: Exception) {
        e.toNetworkError("JournalRepo")
    }
}

