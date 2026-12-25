package com.gardenapp

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.gardenapp.core.model.Bed
import com.gardenapp.core.model.CanvasPlant
import com.gardenapp.core.model.ViewTransform
import com.gardenapp.feature.canvas.components.PIXELS_PER_FOOT
import com.gardenapp.feature.canvas.components.PlannerCanvas
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlannerCanvasTest {

    @get:Rule
    val rule = createComposeRule()

    private val farBed = Bed(id = 1, name = "Bed", widthFt = 4f, heightFt = 8f, posX = 50f, posY = 50f)
    private var transform by mutableStateOf(ViewTransform())
    private var moved = Offset.Zero
    private var commits = 0

    private fun draw(beds: List<Bed> = emptyList(), plants: List<CanvasPlant> = emptyList(), selectedBedId: Int? = null) {
        rule.setContent {
            PlannerCanvas(
                placedBeds = beds,
                canvasPlants = plants,
                transform = transform,
                selectedBedId = selectedBedId,
                selectedPlantId = null,
                onTransformChange = { transform = it },
                onBedSelected = {},
                onPlantSelected = {},
                onBedMoveLocal = { _, delta -> moved += delta },
                onPlantMoveLocal = { _, _ -> },
                onMoveCommit = { commits++ },
                modifier = Modifier.size(200.dp),
            )
        }
        rule.onRoot().captureToImage() // forces a draw pass
    }

    @Test
    fun drawsBedPlacedBeyondTheCanvasEdge() =
        draw(beds = listOf(Bed(id = 1, name = "Far bed", widthFt = 4f, heightFt = 8f, posX = 50f, posY = 50f)))

    @Test
    fun drawsPlantPlacedBeyondTheCanvasEdge() =
        draw(plants = listOf(CanvasPlant(id = 1, name = "Far plant", posX = 50f, posY = 50f)))

    /** Many small steps with a frame between each, as a finger makes. */
    private fun drag(steps: Int, step: Offset) {
        rule.onRoot().performTouchInput { down(center) }
        repeat(steps) {
            rule.onRoot().performTouchInput { moveBy(step) }
            rule.waitForIdle()
        }
        rule.onRoot().performTouchInput { up() }
        rule.waitForIdle()
    }

    @Test
    fun panningFollowsTheFingerAllTheWay() {
        draw()
        drag(steps = 10, step = Offset(-30f, 0f))
        // Up to the touch slop is lost before the pan starts.
        assertTrue("moved ${transform.translateX}", transform.translateX in -300f..-200f)
    }

    @Test
    fun draggingMovesTheSelectedBedAllTheWayAndCommitsOnce() {
        draw(beds = listOf(farBed), selectedBedId = 1)
        drag(steps = 10, step = Offset(30f, 0f))
        val px = moved.x * PIXELS_PER_FOOT * ViewTransform().scale
        assertTrue("moved $px", px in 200f..300f)
        assertEquals(1, commits)
        assertEquals(ViewTransform(), transform)
    }

    @Test
    fun pinchingKeepsZooming() {
        draw()
        rule.onRoot().performTouchInput { down(0, center - Offset(50f, 0f)); down(1, center + Offset(50f, 0f)) }
        repeat(10) {
            rule.onRoot().performTouchInput {
                updatePointerBy(0, Offset(-5f, 0f)); updatePointerBy(1, Offset(5f, 0f)); move()
            }
            rule.waitForIdle()
        }
        rule.onRoot().performTouchInput { up(0); up(1) }
        // Fingers end twice as far apart; the first steps are lost to the touch slop.
        assertTrue("scale ${transform.scale}", transform.scale > 1.5f)
    }
}
