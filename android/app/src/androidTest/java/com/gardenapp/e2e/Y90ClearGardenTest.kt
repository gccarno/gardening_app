package com.gardenapp.e2e

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Clears THE run garden, so it runs after everything that needs plants in it. */
@RunWith(AndroidJUnit4::class)
class Y90ClearGardenTest : ComposeE2eTest() {

    @Test
    fun clearing_needsTheBoxTicked_andKeepsPerennials() {
        assumeTrue("no run bed was created (earlier classes failed?)", E2e.bedId != null)
        val library = E2e.getObject("/api/library?q=Tomato&page=1&per_page=1").getJSONArray("entries")
        val tomato = E2e.post(
            "/api/bedplants",
            mapOf("bed_id" to E2e.bedId, "library_id" to library.getJSONObject(0).getInt("id")),
        ).getJSONObject("plant").getInt("id")
        // Named so the app suggests keeping it
        val mint = E2e.post(
            "/api/plants",
            mapOf("name" to E2e.testName("Mint"), "garden_id" to E2e.gardenId),
        ).getInt("id")
        E2e.post("/api/bedplants", mapOf("bed_id" to E2e.bedId, "plant_id" to mint))

        openRunGarden()
        tap("Clear garden for next season")
        waitForText("This can't be undone")
        node("Clear garden", substring = false).assertIsNotEnabled()
        tap("This can't be undone")
        tap("Clear garden", substring = false)
        waitForText("Garden cleared")

        val plants = E2e.getArray("/api/plants?garden_id=${E2e.gardenId}")
        val byId = (0 until plants.length()).map { plants.getJSONObject(it) }.associateBy { it.getInt("id") }
        assertEquals("cleared, but still on record", "harvested", byId.getValue(tomato).getString("status"))
        assertEquals(0, byId.getValue(tomato).getJSONArray("bed_names").length())
        assertEquals("kept", "planning", byId.getValue(mint).getString("status"))
        assertEquals(1, byId.getValue(mint).getJSONArray("bed_names").length())
    }
}
