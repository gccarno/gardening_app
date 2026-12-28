package com.gardenapp.e2e

import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.datastore.preferences.core.edit
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gardenapp.SERVER_URL_KEY
import com.gardenapp.core.dataStore
import com.gardenapp.core.network.ServerConfig
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

/**
 * Changes made while the server can't be reached are kept and sent later. Points the app
 * at a dead port rather than switching the radio off, which would cut a phone on
 * wireless debugging off from the test runner.
 */
@RunWith(AndroidJUnit4::class)
class H70NoSignalTest : ComposeE2eTest() {

    private fun loseSignal() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        runBlocking { ctx.dataStore.edit { it[SERVER_URL_KEY] = DEAD } }
        rule.waitUntil(loadTimeout) { ServerConfig.baseUrl == DEAD }
    }

    /** Signal is back and the app is opened again. */
    private fun reopenWithSignal() {
        E2e.ensureSignedIn()
        rule.runOnUiThread { rule.activity.recreate() }
        waitForTextGone("waiting to send")
    }

    @After
    fun restoreSignal() = E2e.ensureSignedIn()

    @Test
    fun t1_changesAreKept_andSentOnceSignalReturns() {
        assumeTrue(E2e.gardenId != null)
        val today = LocalDate.now().toString()
        val title = E2e.testName("Weed without signal")
        // Long overdue, so it sorts to the top of the list.
        val taskId = E2e.post("/api/tasks", mapOf(
            "title" to title, "garden_id" to E2e.gardenId, "due_date" to "2000-01-02")).getInt("id")
        val bedName = E2e.testName("Dry bed")
        val bedId = E2e.post("/api/beds", mapOf(
            "name" to bedName, "garden_id" to E2e.gardenId, "width_ft" to 4, "height_ft" to 4)).getInt("id")
        val library = E2e.getObject("/api/library?q=Tomato&page=1&per_page=1").getJSONArray("entries")
        E2e.post("/api/beds/$bedId/grid-plant", mapOf(
            "grid_x" to 0, "grid_y" to 0, "library_id" to library.getJSONObject(0).getInt("id"), "spacing_in" to 12))
        fun task() = E2e.getArray("/api/tasks?garden_id=${E2e.gardenId}").let { all ->
            (0 until all.length()).map { all.getJSONObject(it) }.single { it.getInt("id") == taskId }
        }
        fun lastWatered() = E2e.getObject("/api/beds/$bedId/grid").getJSONObject("bed").optString("last_watered")

        navTo("Tasks")
        waitForText(title)
        openRunGarden()
        tap("View Beds")
        tap(bedName)
        waitForText("Not watered yet")

        loseSignal()
        tapTag("water-bed")
        waitForText("Last watered: Today")
        waitForText("1 change waiting to send")
        repeat(3) { Espresso.pressBack(); rule.waitForIdle() }   // the bed has no bottom tabs
        navTo("Tasks")
        rule.onNodeWithText(title).performTouchInput { swipeRight() }
        waitForTextGone(title)
        waitForText("2 changes waiting to send")
        assertFalse("nothing has reached the server", task().getBoolean("completed"))

        reopenWithSignal()
        assertEquals(true, task().getBoolean("completed"))
        assertEquals(today, task().getString("completed_date"))
        assertEquals(today, lastWatered())
    }

    companion object {
        private const val DEAD = "http://127.0.0.1:9"
    }
}
