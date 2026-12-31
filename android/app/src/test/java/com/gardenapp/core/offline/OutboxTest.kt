package com.gardenapp.core.offline

import com.gardenapp.core.database.dao.CacheDao
import com.gardenapp.core.database.dao.PendingChangeDao
import com.gardenapp.core.database.dao.PlantDao
import com.gardenapp.core.database.dao.TaskDao
import com.gardenapp.core.database.entities.BedGridCacheEntity
import com.gardenapp.core.database.entities.CacheMetaEntity
import com.gardenapp.core.database.entities.PendingChangeEntity
import com.gardenapp.core.model.Bed
import com.gardenapp.core.model.BedGridResponse
import com.gardenapp.core.model.BedPlantDetail
import com.gardenapp.core.model.DashboardData
import com.gardenapp.core.model.DashboardMetrics
import com.gardenapp.core.model.DashboardTask
import com.gardenapp.core.model.GridPlant
import com.gardenapp.core.model.JournalEntry
import com.gardenapp.core.model.JournalPage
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
import kotlinx.serialization.json.JsonNull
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

    private val newWeed = Task(id = 0, title = "Weed", gardenId = 3, dueDate = "2026-06-05")

    @Test
    fun `a new task keeps one key through a lost reply, and goes as it was last changed`() = runTest {
        val sent = mutableListOf<Map<String, Any?>>()
        coEvery { api.createTask(capture(sent)) } throws IOException("reply lost")
        val change = newTaskChange(newWeed, "2026-06-01")
        assertNull((outbox.addTask(change) as NetworkResult.Success).data)
        val localId = change.newTask.id
        assertTrue(localId < 0)

        val waiting = outbox.findNew(localId)!!
        outbox.addTask(waiting.withTask(waiting.newTask.copy(completed = true, completedDate = "2026-06-02")))
        assertEquals("nothing is sent past the one waiting", 1, sent.size)
        assertEquals(1, dao.rows.value.size)

        coEvery { api.createTask(capture(sent)) } returns newWeed.copy(id = 88)
        assertTrue(outbox.flush())
        assertEquals(sent[0]["client_key"], sent[1]["client_key"])
        assertEquals(listOf(false, true), sent.map { it["completed"] })
        assertNull(outbox.findNew(localId))
    }

    @Test
    fun `a new note is sent with its own date and joins the stored page`() = runTest {
        val note = JournalEntry(0, 3, null, "2026-06-01", "Bees", "Lots", listOf("bees"), createdAt = "")
        val old = note.copy(id = 5, title = "Older", entryDate = "2026-05-01")
        coEvery { cacheDao.getMeta("journal:3") } returns
            CacheMetaEntity("journal:3", json.encodeToString(JournalPage(1, 1, listOf(old))), 5L)
        coEvery { api.createJournalEntry(3, any()) } throws IOException("offline")
        outbox.addNote(newNoteChange(note))
        val body = slot<Map<String, Any?>>()
        coEvery { api.createJournalEntry(3, capture(body)) } returns note.copy(id = 6)
        assertTrue(outbox.flush())
        assertEquals(listOf("Bees", "Lots", "2026-06-01", listOf("bees")),
            listOf("title", "body", "entry_date", "tags").map { body.captured[it] })
        coVerify { cacheDao.upsertMeta(match {
            json.decodeFromString<JournalPage>(it.value).entries.map { e -> e.id } == listOf(6, 5) }) }
    }

    @Test
    fun `care details changed twice go as one, with the watering first seen`() = runTest {
        val bean = BedPlantDetail(42, 4, "Bean", lastWatered = "2026-05-20", healthNotes = "Aphids")
        val grid = BedGridResponse(Bed(id = 7, name = "Herbs", lastWatered = "2026-05-20"),
            listOf(GridPlant(42, 0, 0, 4, "Bean", care = bean)))
        coEvery { cacheDao.getBedGrids() } returns listOf(BedGridCacheEntity(7, json.encodeToString(grid), 5L))
        coEvery { api.updateBedPlantCare(42, any()) } throws IOException("offline")
        outbox.setCare(careChange(bean, mapOf("last_watered" to "2026-06-01"), "2026-06-01"))
        val seen = grid.with(outbox.waiting.first()).placed.single().care!!
        assertEquals("2026-06-01", seen.lastWatered)
        outbox.setCare(careChange(seen, mapOf("last_watered" to "2026-06-02", "health_notes" to null), "2026-06-02"))

        val body = slot<Map<String, Any?>>()
        coEvery { api.updateBedPlantCare(42, capture(body)) } returns JsonNull
        assertTrue(outbox.flush())
        assertEquals(mapOf("last_watered" to "2026-06-02", "health_notes" to null, "last_watered_seen" to "2026-05-20"),
            body.captured)
        coVerify { cacheDao.upsertBedGrid(match {
            val g = json.decodeFromString<BedGridResponse>(it.data)
            g.bed.lastWatered == "2026-06-02" && g.placed.single().care?.healthNotes == null && it.fetchedAt == 5L }) }
    }

    @Test
    fun `a bed watered after a plant's date was changed shows the watering`() {
        val bean = BedPlantDetail(42, 4, "Bean", lastWatered = "2026-06-03")
        val grid = BedGridResponse(Bed(id = 7, name = "Herbs"), listOf(GridPlant(42, 0, 0, 4, "Bean", care = bean)))
        val care = careChange(bean, mapOf("last_watered" to "2026-06-01"), "2026-06-05")
        val water = wateringChange(7, "Herbs", "2026-06-02")
        fun shown(vararg c: PendingChangeEntity) = grid.with(c.toList()).placed.single().care?.lastWatered
        assertEquals("2026-06-02", shown(care, water))
        assertEquals("2026-06-01", shown(water, care))
    }

    @Test
    fun `new tasks and notes show in their own garden, in date order`() {
        val task = newTaskChange(newWeed, "2026-06-01")
        val dash = DashboardData(DashboardMetrics(), listOf(
            DashboardTask(1, "Early", dueDate = "2026-06-01"), DashboardTask(2, "Whenever")))
        assertEquals(listOf("Early", "Weed", "Whenever"), dash.with(listOf(task), 3).upcomingTasks.map { it.title })
        assertEquals(dash, dash.with(listOf(task), 4))
        assertEquals(dash, dash.with(listOf(task.withTask(task.newTask.copy(completed = true))), 3))

        val note = JournalEntry(5, 3, null, "2026-06-01", "Bees", createdAt = "")
        val page = JournalPage(1, 1, listOf(note))
        val changes = listOf(newNoteChange(note.copy(title = "New")), newNoteChange(note.copy(title = "Old", entryDate = "2026-05-01")))
        assertEquals(listOf("New", "Bees", "Old"), page.with(changes, 3).entries.map { it.title })
        assertEquals(page, page.with(changes, 4))
        assertEquals("only on the first page", 1, page.copy(page = 2).with(changes, 3).entries.size)
    }

    @Test
    fun `the banner counts what is waiting`() {
        assertEquals("No internet connection — showing cached data", bannerText(true, 0))
        assertEquals("No internet connection — 1 change waiting to send", bannerText(true, 1))
        assertEquals("2 changes waiting to send", bannerText(false, 2))
    }
}
