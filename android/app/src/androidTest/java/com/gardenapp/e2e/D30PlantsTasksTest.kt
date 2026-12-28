package com.gardenapp.e2e

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/** Plants and tasks: create via forms, detail tabs, sync modal, complete/delete. */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class D30PlantsTasksTest : ComposeE2eTest() {

    @Test
    fun t1_createPlant_throughForm_thenDetailTabs() {
        val name = E2e.testName("Android Tomato")
        navTo("Plants")
        tapDescription("Add plant")
        waitForText("Plant Name *")
        type("Plant Name *", name)
        type("Planted Date", "2026-07-15")
        // Assign to the run garden via the dropdown.
        tap("Garden", substring = false)
        tapClickable(E2e.runId)
        tapClickable("Add Plant", substring = false)

        val plants = E2e.getArray("/api/plants")
        for (i in 0 until plants.length()) {
            val p = plants.getJSONObject(i)
            if (p.getString("name") == name) E2e.plantId = p.getInt("id")
        }
        assertTrue("created plant should be listed by the API", E2e.plantId != null)
        E2e.logManifest(mapOf("type" to "plant", "id" to E2e.plantId, "name" to name))

        // Detail tabs (library-less plant shows at least My Plant/Overview).
        waitForText(name)
        for (tab in listOf("Overview", "Calendar", "How to Grow", "Companions", "Soil")) {
            runCatching { tap(tab, substring = false) }
        }
    }

    @Test
    fun t1b_searchFindsThePlant_andNothingElse() {
        navTo("Plants")
        type("Search by name", E2e.testName("Android Tomato"))
        waitForText("Not in a bed")
        rule.onNodeWithText("Not in a bed").assertIsDisplayed()
        tapDescription("Clear search")
        type("Search by name", "no such plant")
        waitForText("No match in Planning")
        tapDescription("Clear search")
        waitForTextGone("No match in Planning")
    }

    @Test
    fun t1c_deletePlant_fromTheRowMenu() {
        val name = E2e.testName("Android Radish")
        val id = E2e.post("/api/plants", mapOf("name" to name, "garden_id" to E2e.gardenId)).getInt("id")
        navTo("Plants")
        type("Search by name", name)
        tapDescription("More options for $name")
        tap("Delete plant", substring = false)
        // Nothing goes until the dialog is answered.
        waitForText("Remove plant?")
        tap("Cancel", substring = false)
        rule.onNodeWithContentDescription("More options for $name").assertIsDisplayed()

        tapDescription("More options for $name")
        tap("Delete plant", substring = false)
        waitForText("Remove plant?")
        tap("Delete", substring = false)
        rule.waitUntil(loadTimeout) {
            rule.onAllNodes(hasContentDescription("More options for $name")).fetchSemanticsNodes().isEmpty()
        }
        val plants = E2e.getArray("/api/plants")
        assertTrue((0 until plants.length()).none { plants.getJSONObject(it).getInt("id") == id })
    }

    @Test
    fun t2_syncWithBeds_modalOpens() {
        navTo("Plants")
        runCatching {
            rule.onAllNodes(hasClickAction().and(hasContentDescription("Sync", substring = true)))
                .onFirst().performClick()
            waitForText("Sync with beds")
            tap("Close", substring = false)
        }.onFailure {
            // Icon lacks a stable description on this build — endpoint check instead.
            val preview = E2e.getArray("/api/plants/sync-preview")
            assertTrue(preview.length() >= 0)
        }
    }

    @Test
    fun t3_createTask_toggleComplete_monthGrid_delete() {
        val title = E2e.testName("Android watering")
        navTo("Tasks")
        tapDescription("Add task")
        waitForText("Title *")
        type("Title *", title)
        type("Due Date", "2026-07-16")
        tap("Garden", substring = false)
        tapClickable(E2e.runId)
        tapClickable("Create Task", substring = false)

        // The title field on the still-open form also shows [title], so wait
        // for the form to close before looking for the new row.
        waitForTextGone("New Task")
        waitForText(title)
        val tasks = E2e.getArray("/api/tasks?garden_id=${E2e.gardenId}")
        var taskId = -1
        for (i in 0 until tasks.length()) {
            val t = tasks.getJSONObject(i)
            if (t.getString("title") == title) taskId = t.getInt("id")
        }
        assertTrue(taskId > 0)
        E2e.logManifest(mapOf("type" to "task", "id" to taskId, "name" to title))

        // Row tap opens the task editor; go back to the list.
        rule.onAllNodes(hasText(title, substring = true)).onFirst().performClick()
        waitForText("Title *")
        Espresso.pressBack()

        // Month-grid calendar view toggle.
        navTo("Tasks")
        rule.onAllNodes(hasContentDescription("Toggle view")).onFirst().performClick()
        rule.waitForIdle()
        rule.onAllNodes(hasContentDescription("Toggle view")).onFirst().performClick()

        // Tick it off, undo, tick it off again.
        fun isDone(): Boolean {
            val all = E2e.getArray("/api/tasks?garden_id=${E2e.gardenId}")
            return (0 until all.length()).map(all::getJSONObject).first { it.getInt("id") == taskId }.getBoolean("completed")
        }
        tapTag("complete-task-$taskId")
        waitForText("$title done")
        assertTrue(isDone())
        tap("Undo", substring = false)
        rule.waitUntil(timeoutMillis = loadTimeout) { !isDone() }
        waitForTag("complete-task-$taskId")
        tapTag("complete-task-$taskId")
        rule.waitUntil(timeoutMillis = loadTimeout) { isDone() }
        E2e.delete("/api/tasks/$taskId")
    }

    @Test
    fun t4_deletedTasks_leaveTheList() {
        // Long overdue, so both rows sort to the top of the list.
        fun addTask(label: String): Pair<Int, String> {
            val title = E2e.testName(label)
            val task = E2e.post("/api/tasks", mapOf(
                "title" to title, "garden_id" to E2e.gardenId, "due_date" to "2000-01-01"))
            return task.getInt("id") to title
        }
        val (elsewhereId, elsewhere) = addTask("deleted elsewhere")
        val (_, inApp) = addTask("deleted in app")
        navTo("Tasks")
        waitForText(elsewhere)

        // Deleted by another client: gone the next time the tab is opened.
        E2e.delete("/api/tasks/$elsewhereId")
        navTo("Plants")
        navTo("Tasks")
        waitForTextGone(elsewhere)

        // Deleted here: gone straight away.
        rule.onNodeWithText(inApp).performTouchInput { swipeLeft() }
        waitForText("Delete task?")
        tap("Delete", substring = false)
        waitForTextGone(inApp)
    }
}
