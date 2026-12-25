package com.gardenapp

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.gardenapp.core.database.GardenDatabase
import com.gardenapp.core.database.entities.BedEntity
import com.gardenapp.core.database.entities.GardenEntity
import com.gardenapp.core.database.entities.PlantEntity
import com.gardenapp.core.database.entities.TaskEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** A refresh must drop rows the server no longer returns. */
@RunWith(AndroidJUnit4::class)
class ReplaceAllDaoTest {

    private lateinit var db: GardenDatabase

    @Before
    fun createDb() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            GardenDatabase::class.java,
        ).allowMainThreadQueries().build()
    }

    @After
    fun closeDb() = db.close()

    @Test
    fun tasks() = runTest {
        val dao = db.taskDao()
        dao.upsertAll(listOf(TaskEntity(id = 1, title = "Gone"), TaskEntity(id = 2, title = "Old")))
        dao.replaceAll(listOf(TaskEntity(id = 2, title = "New")))
        assertEquals(listOf("New"), dao.getAllTasks().first().map { it.title })
    }

    @Test
    fun plants() = runTest {
        val dao = db.plantDao()
        dao.upsertAll(listOf(PlantEntity(id = 1, name = "Gone"), PlantEntity(id = 2, name = "Old")))
        dao.replaceAll(listOf(PlantEntity(id = 2, name = "New")))
        assertEquals(listOf("New"), dao.getAllPlants().first().map { it.name })
    }

    @Test
    fun gardens() = runTest {
        val dao = db.gardenDao()
        dao.upsertGardens(listOf(GardenEntity(id = 1, name = "Gone"), GardenEntity(id = 2, name = "Old")))
        dao.replaceAll(listOf(GardenEntity(id = 2, name = "New")))
        assertEquals(listOf("New"), dao.getAllGardens().first().map { it.name })
    }

    @Test
    fun beds_onlyForTheRefreshedGarden() = runTest {
        val dao = db.bedDao()
        dao.upsertBeds(listOf(
            BedEntity(id = 1, name = "Gone", gardenId = 1),
            BedEntity(id = 2, name = "Old", gardenId = 1),
            BedEntity(id = 3, name = "Other garden", gardenId = 2),
        ))
        dao.replaceBedsForGarden(1, listOf(BedEntity(id = 2, name = "New", gardenId = 1)))
        assertEquals(listOf("New", "Other garden"), dao.getAllBeds().first().map { it.name })
    }
}
