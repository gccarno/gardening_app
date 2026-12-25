package com.gardenapp

import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.gardenapp.core.model.Bed
import com.gardenapp.core.model.CanvasPlant
import com.gardenapp.core.model.ViewTransform
import com.gardenapp.feature.canvas.components.PlannerCanvas
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlannerCanvasTest {

    @get:Rule
    val rule = createComposeRule()

    private fun draw(beds: List<Bed> = emptyList(), plants: List<CanvasPlant> = emptyList()) {
        rule.setContent {
            PlannerCanvas(
                placedBeds = beds,
                canvasPlants = plants,
                transform = ViewTransform(),
                selectedBedId = null,
                selectedPlantId = null,
                onTransformChange = {},
                onBedSelected = {},
                onPlantSelected = {},
                onBedMoveLocal = { _, _ -> },
                onBedMoveCommit = {},
                onPlantMoveLocal = { _, _ -> },
                onPlantMoveCommit = {},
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
}
