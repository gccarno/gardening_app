package com.gardenapp.e2e

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gardenapp.feature.seeds.SeedPhotoReader
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** My seeds: adding a packet, and putting it in the garden with a sowing task. */
@RunWith(AndroidJUnit4::class)
class I80SeedsTest : ComposeE2eTest() {

    private val name = E2e.testName("Beans")

    private fun seed(): JSONObject? {
        val seeds = E2e.getObject("/api/seeds").getJSONArray("seeds")
        return (0 until seeds.length()).map { seeds.getJSONObject(it) }.singleOrNull { it.getString("name") == name }
    }

    @After
    fun removeSeed() {
        seed()?.let { E2e.delete("/api/seeds/${it.getInt("id")}") }
    }

    /** The list holds all of the person's seeds, so this one may be off the screen. */
    private fun scrollToSeed(matcher: SemanticsMatcher) {
        waitForTag("seed-list")
        rule.waitUntil(loadTimeout) {
            runCatching { rule.onNodeWithTag("seed-list").performScrollToNode(matcher) }.isSuccess
        }
    }

    @Test
    fun t1_addSeeds_thenAddThemToTheGarden() {
        assumeTrue(E2e.gardenId != null)
        openRunGarden()
        tap("My Seeds")
        tapDescription("Add seeds")
        type("Plant *", name)
        type("Outdoors: weeks from the last frost", "2")
        tapClickable("Save", substring = false)
        scrollToSeed(hasText(name, substring = true))
        assertEquals(2, seed()!!.getInt("direct_sow_offset"))

        tapDescription("Edit $name")
        tap("Nearly out")
        tapClickable("Save", substring = false)
        waitForTag("seed-list")
        assertEquals("low", seed()!!.getString("amount"))

        val add = "add-seed-${seed()!!.getInt("id")}"
        scrollToSeed(hasTestTag(add))
        tapTag(add)
        waitForText("$name added to this garden")
        val tasks = E2e.getArray("/api/tasks?garden_id=${E2e.gardenId}")
        assertEquals(1, (0 until tasks.length()).count { tasks.getJSONObject(it).getString("title").startsWith("Sow $name") })
    }

    @Test
    fun t3_plantPicker_canShowOnlyYourSeeds() {
        assumeTrue(E2e.bedId != null)
        val plants = E2e.getObject("/api/library?q=Cucumber&best_match=true&per_page=1").getJSONArray("entries")
        val plant = plants.getJSONObject(0)
        E2e.post("/api/seeds", mapOf("name" to name, "library_id" to plant.getInt("id")))
        openRunGarden()
        tap("View Beds")
        tapFirst(E2e.runId)
        tapTag("bed-cell-3-3")
        waitForText("Choose a Plant")
        tap("Only seeds I have")
        waitForText(plant.getString("name"))
        type("Search plants…", "zzzz")
        waitForText("No results for")
    }

    @Test
    fun t2_photosAreMadeSmallerBeforeSending() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, "packet.png")
        file.outputStream().use {
            Bitmap.createBitmap(3000, 2000, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        val reader = SeedPhotoReader(context)
        val jpeg = runBlocking { reader.read(Uri.fromFile(file)) }
        assertNotNull(jpeg)
        val size = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg!!.size, size)
        assertEquals(1600 to 1067, size.outWidth to size.outHeight)
        assertEquals("image/jpeg", size.outMimeType)
        file.writeText("not a photo")
        assertNull(runBlocking { reader.read(Uri.fromFile(file)) })
    }
}
