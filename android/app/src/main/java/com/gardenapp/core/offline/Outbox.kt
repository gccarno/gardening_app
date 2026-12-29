package com.gardenapp.core.offline

import com.gardenapp.core.database.dao.CacheDao
import com.gardenapp.core.database.dao.PendingChangeDao
import com.gardenapp.core.database.dao.PlantDao
import com.gardenapp.core.database.dao.TaskDao
import com.gardenapp.core.database.entities.PendingChangeEntity
import com.gardenapp.core.database.entities.WATERING_PREFIX
import com.gardenapp.core.database.entities.toEntity
import com.gardenapp.core.model.BedGridResponse
import com.gardenapp.core.model.DashboardData
import com.gardenapp.core.model.Plant
import com.gardenapp.core.model.PlantDetail
import com.gardenapp.core.model.Task
import com.gardenapp.core.model.WateringUndo
import com.gardenapp.core.network.ApiService
import com.gardenapp.core.network.NetworkResult
import com.gardenapp.core.network.toNetworkError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import retrofit2.HttpException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps changes that couldn't be sent, and sends them when the server can be reached.
 *
 * A lost reply looks the same as a lost request, so a change may be sent twice. Every
 * endpoint used here gives the same result the second time.
 */
@Singleton
class Outbox @Inject constructor(
    private val api: ApiService,
    private val dao: PendingChangeDao,
    private val taskDao: TaskDao,
    private val plantDao: PlantDao,
    private val cacheDao: CacheDao,
    private val scheduler: OutboxScheduler,
    private val json: Json,
) {
    val waiting: Flow<List<PendingChangeEntity>> = dao.waiting()

    /** Changes the server turned down, which the user hasn't been told about yet. */
    val rejected: Flow<List<PendingChangeEntity>> = dao.rejected()

    private val sending = Mutex()

    /** Each returns null when the change was kept for later. */
    suspend fun setTask(change: PendingChangeEntity): NetworkResult<Task?> =
        sendOrKeep(change) { sendTask(change) }

    suspend fun setPlant(change: PendingChangeEntity): NetworkResult<Plant?> =
        sendOrKeep(change) { sendPlant(change) }

    /** The undo is null when that day was already logged. */
    suspend fun water(change: PendingChangeEntity): NetworkResult<WateringUndo?> =
        when (val r = sendOrKeep(change) { sendWatering(change) }) {
            is NetworkResult.Success ->
                NetworkResult.Success(if (r.data == null) WateringUndo(change.day, queued = true) else r.data.undo)
            is NetworkResult.Error -> r
            NetworkResult.Loading -> NetworkResult.Loading
        }

    // Not cancellable: with a weak signal this can take a while, and leaving the
    // screen meanwhile must not lose the change.
    private suspend fun <T : Any> sendOrKeep(
        change: PendingChangeEntity,
        send: suspend () -> T,
    ): NetworkResult<T?> = withContext(NonCancellable) {
        // If an older one is waiting, take its place rather than racing it.
        if (dao.getWaiting(change.key) == null) {
            try {
                return@withContext NetworkResult.Success(send())
            } catch (e: Exception) {
                if (e is HttpException && e.code() !in SERVER_AWAY) {
                    return@withContext e.toNetworkError("Outbox")
                }
            }
        }
        dao.put(change)
        scheduler.schedule()
        NetworkResult.Success(null)
    }

    /** Takes back a change that hasn't been sent. False if it already has. */
    suspend fun cancel(key: String): Boolean = sending.withLock {
        val change = dao.getWaiting(key) ?: return false
        dao.delete(key, change.createdAt)
        true
    }

    /** Sends what is waiting, oldest first. False if some of it has to be tried again. */
    suspend fun flush(): Boolean = sending.withLock { sendWaiting() }

    private suspend fun sendWaiting(): Boolean {
        while (true) {
            val change = dao.waiting().first().firstOrNull() ?: return true
            try {
                send(change)
                dao.delete(change.key, change.createdAt)
            } catch (e: CancellationException) {
                throw e
            } catch (e: HttpException) {
                // 401: the sign-in has run out, which isn't the change's fault.
                if (e.code() in SERVER_AWAY || e.code() == 401) return false
                dao.reject(change.key, change.createdAt, e.toNetworkError("Outbox").message)
            } catch (e: Exception) {
                return false
            }
        }
    }

    suspend fun dismissRejected(change: PendingChangeEntity) = dao.delete(change.key, change.createdAt)

    private suspend fun send(change: PendingChangeEntity) {
        when {
            change.isTask -> sendTask(change)
            change.isPlant -> sendPlant(change)
            change.isWatering -> sendWatering(change)
        }
        // The server has it now, so a stored page that can't be read is no reason to resend.
        runCatching { updateCaches(change) }
    }

    /** The caches take the change over, so it still shows if the signal goes again. */
    private suspend fun updateCaches(change: PendingChangeEntity) {
        val sent = listOf(change)
        when {
            change.isTask -> cacheDao.getDashboards().forEach {
                val data = json.decodeFromString<DashboardData>(it.data).with(sent)
                cacheDao.upsertDashboard(it.copy(data = json.encodeToString(data)))
            }
            change.isPlant -> cacheDao.getPlantDetail(change.targetId)?.let {
                val data = json.decodeFromString<PlantDetail>(it.data).with(sent)
                cacheDao.upsertPlantDetail(it.copy(data = json.encodeToString(data)))
            }
            change.isWatering -> {
                cacheDao.deleteMetaByPrefix(WATERING_PREFIX)   // written before this watering
                cacheDao.getBedGrid(change.targetId)?.let {
                    val data = json.decodeFromString<BedGridResponse>(it.data).with(sent)
                    cacheDao.upsertBedGrid(it.copy(data = json.encodeToString(data)))
                }
            }
        }
    }

    private suspend fun sendTask(change: PendingChangeEntity): Task =
        api.setTaskComplete(change.targetId, mapOf("completed" to change.isDone, "date" to change.day))
            .also { taskDao.upsertAll(listOf(it.toEntity())) }

    private suspend fun sendPlant(change: PendingChangeEntity): Plant =
        api.setPlantStatus(change.targetId, mapOf("status" to change.value, "date" to change.day))
            .also { plantDao.upsertAll(listOf(it.toEntity())) }

    private suspend fun sendWatering(change: PendingChangeEntity) =
        api.waterBed(change.targetId, mapOf("date" to change.day))

    companion object {
        /** The host answering for a server that is asleep, restarting or busy. */
        private val SERVER_AWAY = setOf(429, 502, 503, 504)
    }
}
