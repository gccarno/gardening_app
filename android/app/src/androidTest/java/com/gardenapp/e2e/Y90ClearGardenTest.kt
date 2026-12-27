package com.gardenapp.e2e

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Clears THE run garden, so it runs after everything that needs plants in it. */
@RunWith(AndroidJUnit4::class)
class Y90ClearGardenTest : ComposeE2eTest() {

    @Test
    fun clearing_needsTheBoxTicked_andEmptiesTheBed() {
        assumeTrue("no run bed was created (earlier classes failed?)", E2e.bedId != null)
        val library = E2e.getObject("/api/library?q=Tomato&page=1&per_page=1").getJSONArray("entries")
        E2e.post(
            "/api/bedplants",
            mapOf("bed_id" to E2e.bedId, "library_id" to library.getJSONObject(0).getInt("id")),
        )

        openRunGarden()
        tap("Clear garden for next season")
        waitForText("This can't be undone")
        node("Clear garden", substring = false).assertIsNotEnabled()
        tap("This can't be undone")
        tap("Clear garden", substring = false)
        waitForText("Garden cleared")

        assertEquals(0, E2e.getObject("/api/beds/${E2e.bedId}/grid").getJSONArray("placed").length())
        val plants = E2e.getArray("/api/plants?garden_id=${E2e.gardenId}")
        assertTrue(
            "the plant should stay on record",
            (0 until plants.length()).any { plants.getJSONObject(it).getString("status") == "harvested" },
        )
    }
}
