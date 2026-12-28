package com.gardenapp

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.gardenapp.core.database.GardenDatabase
import com.gardenapp.core.model.Task
import com.gardenapp.core.offline.taskChange
import com.gardenapp.core.offline.wateringChange
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PendingChangeDaoTest {

    private lateinit var db: GardenDatabase
    private val dao get() = db.pendingChangeDao()
    private val weed = Task(id = 1, title = "Weed")
    private val done = taskChange(weed, true, "2026-06-01").copy(createdAt = 10)
    private val reopened = taskChange(weed, false, "2026-06-01").copy(createdAt = 20)
    private val watered = wateringChange(7, "Herbs", "2026-06-01").copy(createdAt = 5)

    @Before
    fun createDb() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), GardenDatabase::class.java,
        ).allowMainThreadQueries().build()
    }

    @After
    fun closeDb() = db.close()

    @Test
    fun aNewerChangeReplacesTheOlder_andOutlivesItsRemoval() = runTest {
        dao.put(done)
        dao.put(watered)
        dao.put(reopened)
        assertEquals(listOf(watered, reopened), dao.waiting().first())
        dao.delete(done.key, done.createdAt)   // the older one has finished sending
        assertEquals(reopened, dao.getWaiting(done.key))
    }

    @Test
    fun aRejectedChangeIsNoLongerWaiting() = runTest {
        dao.put(done)
        dao.reject(done.key, done.createdAt, "Not found")
        assertNull(dao.getWaiting(done.key))
        assertEquals(listOf("Not found"), dao.rejected().first().map { it.error })
        dao.put(reopened)
        assertEquals(listOf(reopened), dao.waiting().first())
    }
}
