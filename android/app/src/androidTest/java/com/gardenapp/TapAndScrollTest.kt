package com.gardenapp

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.click
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.gardenapp.core.model.BedWatering
import com.gardenapp.core.model.DashboardTask
import com.gardenapp.core.model.Garden
import com.gardenapp.core.model.GridPlant
import com.gardenapp.core.model.Plant
import com.gardenapp.core.model.WateringStatus
import com.gardenapp.feature.bed.detail.components.PlantGrid
import com.gardenapp.feature.bed.detail.components.bedCellTag
import com.gardenapp.feature.dashboard.components.BedsToWaterCard
import com.gardenapp.feature.dashboard.components.TasksDueCard
import com.gardenapp.feature.garden.list.components.GardenCard
import com.gardenapp.feature.plant.list.components.GanttChart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.temporal.ChronoUnit

@RunWith(AndroidJUnit4::class)
class TapAndScrollTest {

    @get:Rule
    val rule = createComposeRule()

    // A real touch, not performClick: that would skip hit testing on the label itself.
    private fun touch(text: String) =
        rule.onNodeWithText(text, useUnmergedTree = true).performTouchInput { click() }

    @Test
    fun tappingAGardensZoneLabelOpensTheGarden() {
        var opened = 0
        rule.setContent {
            GardenCard(
                garden = Garden(id = 1, name = "Backyard", usdaZone = "7b"),
                onClick = { opened++ },
                onDelete = {},
                isDeleting = false,
            )
        }
        touch("Zone 7b")
        rule.runOnIdle { assertEquals(1, opened) }
    }

    @Test
    fun dashboardTasksAndSeeAllRespondToTaps() {
        var openedTask: Int? = null
        var completed: Int? = null
        var sawAll = false
        val today = LocalDate.now()
        rule.setContent {
            TasksDueCard(
                tasks = listOf(
                    DashboardTask(id = 7, title = "Water beans", dueDate = today.minusDays(2).toString()),
                    DashboardTask(id = 8, title = "Prune roses", dueDate = today.plusDays(1).toString()),
                ),
                busyTaskIds = emptySet(),
                onComplete = { completed = it.id },
                onSeeAll = { sawAll = true },
                onTaskClick = { openedTask = it },
            )
        }
        touch("Water beans")
        touch("See all")
        rule.onNodeWithTag("complete-task-7").performTouchInput { click() }
        rule.onNodeWithText("Prune roses").assertDoesNotExist()   // not due yet
        rule.runOnIdle {
            assertEquals(7, openedTask)
            assertEquals(7, completed)
            assertTrue(sawAll)
        }
    }

    @Test
    fun onlyBedsThatNeedWaterAreListed() {
        var watered: Int? = null
        rule.setContent {
            BedsToWaterCard(
                watering = WateringStatus(true, listOf(
                    BedWatering(1, "Tomato Bed", "urgent"), BedWatering(2, "Greens", "consider"))),
                busyBedIds = emptySet(),
                onWater = { watered = it.bedId },
                onBedClick = {},
            )
        }
        rule.onNodeWithText("Greens").assertDoesNotExist()
        touch("Water")
        rule.runOnIdle { assertEquals(1, watered) }
    }

    @Test
    fun bedMapFillsTheWidthAndItsCellsRespondToTaps() {
        var tapped: Pair<Int, Int>? = null
        rule.setContent {
            Box(Modifier.width(320.dp)) {
                PlantGrid(
                    widthFt = 4, heightFt = 2,
                    placed = listOf(GridPlant(1, gridX = 24, gridY = 0, plantId = 1, plantName = "Tomato", spacingIn = 24f)),
                    onCellTap = { x, y -> tapped = x to y },
                    onCellLongPress = { _, _ -> },
                )
            }
        }
        // Last column, second row: inside the 2x2 plant that starts at column 2.
        rule.onNodeWithTag(bedCellTag(3, 1)).assertWidthIsEqualTo(80.dp).assertContentDescriptionEquals("Tomato")
            .performTouchInput { click() }
        rule.runOnIdle { assertEquals(36 to 12, tapped) }
    }

    @Test
    fun timelineScrollsToTheLastPlantAndOpensAtToday() {
        val today = LocalDate.now()
        rule.setContent {
            GanttChart(
                plants = (1..40).map { Plant(id = it, name = "Plant $it", plantedDate = today.toString()) },
                gardens = emptyList(),
                modifier = Modifier.size(360.dp, 400.dp),
            )
        }
        rule.onNodeWithText("Plant 40").assertIsNotDisplayed()
        rule.onNodeWithText("Plant 40").performScrollTo().assertIsDisplayed()

        val months = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange))
            .onFirst().fetchSemanticsNode()
        val left = months.config[SemanticsProperties.HorizontalScrollAxisRange].value()
        val weeks = ChronoUnit.WEEKS.between(LocalDate.of(today.year, 1, 1), today)
        val todayX = with(rule.density) { (weeks * 28).toInt().dp.toPx() }
        assertTrue("today at $todayX, view starts at $left", todayX in left..(left + months.size.width))
    }
}
