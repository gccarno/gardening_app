package com.gardenapp.core.offline

import com.gardenapp.core.database.dao.CacheDao
import com.gardenapp.core.database.dao.PendingChangeDao
import com.gardenapp.core.database.dao.PlantDao
import com.gardenapp.core.database.dao.TaskDao
import com.gardenapp.core.database.entities.BedGridCacheEntity
import com.gardenapp.core.database.entities.PendingChangeEntity
import com.gardenapp.core.model.Bed
import com.gardenapp.core.model.BedGridResponse
import com.gardenapp.core.model.Plant
import com.gardenapp.core.model.Task
import com.gardenapp.core.model.WaterBedResponse
import com.gardenapp.core.model.WateringUndo
import com.gardenapp.core.network.ApiService
import com.gardenapp.core.network.NetworkResult
import com.gardenapp.core.ui.components.bannerText
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException

class OutboxTest {

    /** Behaves as the SQL does; PendingChangeDaoTest checks the SQL itself. */
    private class FakeDao : PendingChangeDao {
        val rows = MutableStateFlow(emptyList<PendingChangeEntity>())
        override fun waiting() = rows.map { r -> r.filter { it.error == null }.sortedBy { it.createdAt } }
        override fun rejected() = rows.map { r -> r.filter { it.error != null } }
        override suspend fun getWaiting(key: String) = waiting().first().find { it.key == key }
        override suspend fun put(change: PendingChangeEntity) {
            rows.value = rows.value.filter { it.key != change.key } + change
        }
        override suspend fun delete(key: String, createdAt: Long) {
            rows.value = rows.value.filterNot { it.key == key && it.createdAt == createdAt }
        }
        override suspend fun reject(key: String, createdAt: Long, error: String) {
            rows.value = rows.value.map { if (it.key == key && it.createdAt == createdAt) it.copy(error = error) else it }
        }
        override suspend fun deleteAll() { rows.value = emptyList() }
    }

    private val api = mockk<ApiService>()
    private val dao = FakeDao()
    private val cacheDao = mockk<CacheDao>(relaxed = true)
    private val scheduler = mockk<OutboxScheduler>(relaxed = true)
    private val json = Json { ignoreUnknownKeys = true }
    private val outbox = Outbox(
        api, dao, mockk<TaskDao>(relaxed = true), mockk<PlantDao>(relaxed = true), cacheDao, scheduler, json)

    private val weed = Task(id = 1, title = "Weed")
    private val done = taskChange(weed, true, "2026-06-01")

    @Before
    fun setUp() {
        mockkStatic(android.util.Log::class)
        every { android.util.Log.e(any(), any(), any()) } returns 0
        coEvery { cacheDao.getDashboards() } returns emptyList()
        coEvery { cacheDao.getBedGrid(any()) } returns null
    }

    @After
    fun tearDown() = unmockkStatic(android.util.Log::class)

    private fun http(code: Int) =
        HttpException(Response.error<Any>(code, """{"detail": "Not found"}""".toResponseBody()))

    @Test
    fun `with signal a change goes straight to the server and nothing is kept`() = runTest {
        coEvery { api.setTaskComplete(1, any()) } returns weed.copy(completed = true)
        val r = outbox.setTask(done) as NetworkResult.Success
        assertEquals(true, r.data?.completed)
        assertTrue(dao.rows.value.isEmpty())
        verify(exactly = 0) { scheduler.schedule() }
    }

    @Test
    fun `without signal, or with the server asleep, a change is kept and sent with its own day`() = runTest {
        coEvery { api.setTaskComplete(1, any()) } throws IOException("offline")
        coEvery { api.setPlantStatus(4, any()) } throws http(503)
        assertNull((outbox.setTask(done) as NetworkResult.Success).data)
        assertNull((outbox.setPlant(plantChange(4, "Bean", "growing", "2026-06-01")) as NetworkResult.Success).data)
        verify(exactly = 2) { scheduler.schedule() }
        assertFalse(outbox.flush())
        assertEquals(2, dao.rows.value.size)

        val body = slot<Map<String, Any?>>()
        coEvery { api.setTaskComplete(1, capture(body)) } returns weed.copy(completed = true)
        coEvery { api.setPlantStatus(4, any()) } returns Plant(4, "Bean")
        assertTrue(outbox.flush())
        assertEquals(mapOf("completed" to true, "date" to "2026-06-01"), body.captured)
        assertTrue(dao.rows.value.isEmpty())
    }

    @Test
    fun `a change of mind replaces the one waiting instead of racing it`() = runTest {
        coEvery { api.setTaskComplete(1, any()) } throws IOException("offline")
        outbox.setTask(done)
        coEvery { api.setTaskComplete(1, any()) } returns weed
        outbox.setTask(taskChange(weed, false, "2026-06-01").copy(createdAt = done.createdAt + 1))
        outbox.flush()
        coVerify(exactly = 1) { api.setTaskComplete(1, match { it["completed"] == false }) }
        coVerify(exactly = 1) { api.setTaskComplete(1, match { it["completed"] == true }) }   // the failed try
    }

    @Test
    fun `a change made while the older one is being sent is not lost`() = runTest {
        val reopened = taskChange(weed, false, "2026-06-01").copy(createdAt = done.createdAt + 1)
        dao.put(done)
        val sent = mutableListOf<Any?>()
        coEvery { api.setTaskComplete(1, any()) } coAnswers {
            sent += secondArg<Map<String, Any?>>()["completed"]
            if (sent.size == 1) dao.put(reopened)
            weed
        }
        assertTrue(outbox.flush())
        assertEquals(listOf<Any?>(true, false), sent)
    }

    @Test
    fun `one the server turns down is set aside with the reason, and the rest still go`() = runTest {
        dao.put(done)
        dao.put(wateringChange(7, "Herbs", "2026-06-01").copy(createdAt = done.createdAt + 1))
        coEvery { api.setTaskComplete(1, any()) } throws http(404)
        coEvery { api.waterBed(7, any()) } returns WaterBedResponse()
        assertTrue(outbox.flush())
        coVerify(exactly = 1) { api.waterBed(7, mapOf("date" to "2026-06-01")) }
        assertEquals(emptyList<PendingChangeEntity>(), outbox.waiting.first())
        assertEquals(listOf("\"Weed\" done" to "Not found"), outbox.rejected.first().map { it.label to it.error })
    }

    @Test
    fun `an expired sign-in keeps everything`() = runTest {
        dao.put(done)
        coEvery { api.setTaskComplete(1, any()) } throws http(401)
        assertFalse(outbox.flush())
        assertEquals(listOf(done), outbox.waiting.first())
    }

    @Test
    fun `an unsent watering can be taken back, a sent one can't`() = runTest {
        coEvery { api.waterBed(7, any()) } throws IOException("offline")
        val change = wateringChange(7, "Herbs", "2026-06-01")
        val r = outbox.water(change) as NetworkResult.Success
        assertEquals(WateringUndo("2026-06-01", queued = true), r.data)
        assertTrue(outbox.cancel(change.key))
        assertTrue(dao.rows.value.isEmpty())
        assertFalse(outbox.cancel(change.key))
    }

    @Test
    fun `once sent, the stored bed shows the watering too`() = runTest {
        val grid = BedGridResponse(Bed(id = 7, name = "Herbs", lastWatered = "2026-05-20"), emptyList())
        coEvery { cacheDao.getBedGrid(7) } returns BedGridCacheEntity(7, json.encodeToString(grid), 5L)
        coEvery { api.waterBed(7, any()) } returns WaterBedResponse()
        dao.put(wateringChange(7, "Herbs", "2026-06-01"))
        outbox.flush()
        coVerify { cacheDao.upsertBedGrid(match { "2026-06-01" in it.data && it.fetchedAt == 5L }) }
    }

    @Test
    fun `waiting changes are laid over what the server last said`() {
        val changes = listOf(
            done, plantChange(4, "Bean", "growing", "2026-06-01"),
            wateringChange(7, "Herbs", "2026-06-01"), wateringChange(7, "Herbs", "2026-06-02"))
        assertEquals(weed.copy(completed = true, completedDate = "2026-06-01"), weed.with(changes))
        assertEquals("2026-06-01", Plant(4, "Bean").with(changes).plantedDate)
        assertEquals("2026-04-01", Plant(4, "Bean", plantedDate = "2026-04-01").with(changes).plantedDate)
        val grid = BedGridResponse(Bed(id = 7, name = "Herbs"), emptyList())
        assertEquals("2026-06-02", grid.with(changes).bed.lastWatered)
        assertEquals("a newer watering stays", "2026-06-09",
            grid.copy(bed = grid.bed.copy(lastWatered = "2026-06-09")).with(changes).bed.lastWatered)
        assertEquals(Task(id = 2, title = "Other"), Task(id = 2, title = "Other").with(changes))
    }

    @Test
    fun `the banner counts what is waiting`() {
        assertEquals("No internet connection — showing cached data", bannerText(true, 0))
        assertEquals("No internet connection — 1 change waiting to send", bannerText(true, 1))
        assertEquals("2 changes waiting to send", bannerText(false, 2))
    }
}
