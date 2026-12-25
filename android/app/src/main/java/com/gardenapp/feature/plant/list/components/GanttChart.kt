package com.gardenapp.feature.plant.list.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gardenapp.core.model.Garden
import com.gardenapp.core.model.Plant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

private val MONTH_LABELS = listOf("Jan","Feb","Mar","Apr","May","Jun","Jul","Aug","Sep","Oct","Nov","Dec")
private const val WEEKS_TOTAL = 52
private const val HEADER_HEIGHT_DP = 32
private const val ROW_HEIGHT_DP = 36
private const val LABEL_WIDTH_DP = 120
private const val WEEK_WIDTH_DP = 28

@Composable
fun GanttChart(
    plants: List<Plant>,
    gardens: List<Garden>,
    modifier: Modifier = Modifier,
) {
    val today = remember { LocalDate.now() }
    // Week 0 = Jan 1 of current year
    val yearStart = remember { LocalDate.of(today.year, 1, 1) }

    val textMeasurer = rememberTextMeasurer()
    val colorScheme = MaterialTheme.colorScheme

    val todayWeek = ChronoUnit.WEEKS.between(yearStart, today).toFloat()
    // Open with today in view, two weeks in from the left edge.
    val initialScroll = with(LocalDensity.current) { ((todayWeek - 2) * WEEK_WIDTH_DP).dp.roundToPx() }
    val monthScroll = rememberScrollState(initialScroll.coerceAtLeast(0))
    val todayColor = Color(0x88FF5722.toInt())

    Column(modifier = modifier) {
        // Months stay put while the rows scroll under them; both share monthScroll.
        Box(
            modifier = Modifier
                .padding(start = LABEL_WIDTH_DP.dp)
                .horizontalScroll(monthScroll)
                .width((WEEKS_TOTAL * WEEK_WIDTH_DP).dp)
                .height(HEADER_HEIGHT_DP.dp)
                .drawBehind {
                    val weekPx = WEEK_WIDTH_DP.dp.toPx()
                    drawMonthHeaders(textMeasurer, yearStart, weekPx, size.height, colorScheme)
                    drawLine(
                        color = todayColor,
                        start = Offset(todayWeek * weekPx, 0f),
                        end = Offset(todayWeek * weekPx, size.height),
                        strokeWidth = 2.dp.toPx(),
                    )
                },
        )
        Row(modifier = Modifier.verticalScroll(rememberScrollState())) {
            // Fixed label column
            Column(modifier = Modifier.width(LABEL_WIDTH_DP.dp)) {
                plants.forEach { plant ->
                    Box(modifier = Modifier.height(ROW_HEIGHT_DP.dp).fillMaxWidth()) {
                        Text(
                            text = plant.name.take(16),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            modifier = Modifier.padding(start = 4.dp, top = 4.dp),
                        )
                    }
                }
            }

            // Scrollable chart area
            Box(
                modifier = Modifier
                    .horizontalScroll(monthScroll)
                    .width((WEEKS_TOTAL * WEEK_WIDTH_DP).dp)
                    .height((plants.size * ROW_HEIGHT_DP).dp)
                    .drawWithCache {
                        val weekPx = WEEK_WIDTH_DP.dp.toPx()
                        val rowPx = ROW_HEIGHT_DP.dp.toPx()

                        // Pre-compute frost week offsets
                        val frostWeeks = gardens.associate { garden ->
                            garden.id to Pair(
                                garden.lastFrostDate?.let { parseFrostWeek(it, yearStart) },
                                garden.firstFrostDate?.let { parseFrostWeek(it, yearStart) },
                            )
                        }

                        onDrawBehind {
                            // Draw alternating row backgrounds
                            plants.forEachIndexed { i, _ ->
                                if (i % 2 == 1) {
                                    drawRect(
                                        color = colorScheme.onSurface.copy(alpha = 0.04f),
                                        topLeft = Offset(0f, i * rowPx),
                                        size = Size(size.width, rowPx),
                                    )
                                }
                            }

                            // Draw today line
                            val todayX = todayWeek * weekPx
                            drawLine(
                                color = todayColor,
                                start = Offset(todayX, 0f),
                                end = Offset(todayX, size.height),
                                strokeWidth = 2.dp.toPx(),
                            )

                            // Frost lines, row by row: each plant follows its own garden
                            val dashEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 4f), 0f)
                            plants.forEachIndexed { i, plant ->
                                val (lastFrost, firstFrost) = frostWeeks[plant.gardenId] ?: return@forEachIndexed
                                listOf(lastFrost to Color(0xBB2196F3), firstFrost to Color(0xBBFF9800))
                                    .forEach { (week, color) ->
                                        if (week != null) drawLine(
                                            color = color,
                                            start = Offset(week * weekPx, i * rowPx),
                                            end = Offset(week * weekPx, (i + 1) * rowPx),
                                            strokeWidth = 1.5.dp.toPx(),
                                            pathEffect = dashEffect,
                                        )
                                    }
                            }

                            // Draw plant bars
                            plants.forEachIndexed { i, plant ->
                                val barTop = i * rowPx + rowPx * 0.2f
                                val barHeight = rowPx * 0.6f
                                drawPlantBar(plant, yearStart, weekPx, barTop, barHeight)
                            }
                        }
                    },
            )
        }
    }
}

private fun parseFrostWeek(dateStr: String, yearStart: LocalDate): Float {
    return try {
        val parts = dateStr.split("-")
        val date = when (parts.size) {
            3 -> LocalDate.parse(dateStr)
            2 -> LocalDate.of(yearStart.year, parts[0].toInt(), parts[1].toInt())
            else -> return -1f
        }
        ChronoUnit.WEEKS.between(yearStart, date).toFloat()
    } catch (e: Exception) {
        -1f
    }
}

private fun DrawScope.drawMonthHeaders(
    textMeasurer: TextMeasurer,
    yearStart: LocalDate,
    weekPx: Float,
    headerPx: Float,
    colors: ColorScheme,
) {
    val labelStyle = TextStyle(fontSize = 9.sp, color = colors.onSurfaceVariant)
    for (month in 1..12) {
        val monthStart = LocalDate.of(yearStart.year, month, 1)
        val weekOffset = ChronoUnit.WEEKS.between(yearStart, monthStart).toFloat()
        val x = weekOffset * weekPx
        drawLine(
            color = colors.outlineVariant,
            start = Offset(x, 0f),
            end = Offset(x, headerPx),
            strokeWidth = 1f,
        )
        drawText(
            textMeasurer = textMeasurer,
            text = MONTH_LABELS[month - 1],
            topLeft = Offset(x + 2f, headerPx * 0.2f),
            style = labelStyle,
        )
    }
}

private fun DrawScope.drawPlantBar(
    plant: Plant,
    yearStart: LocalDate,
    weekPx: Float,
    barTop: Float,
    barHeight: Float,
) {
    val startDate = plant.plantedDate?.let {
        try { LocalDate.parse(it) } catch (e: Exception) { null }
    } ?: return

    val endDate = plant.expectedHarvest?.let {
        try { LocalDate.parse(it) } catch (e: Exception) { null }
    } ?: plant.daysToHarvest?.let { startDate.plusDays(it.toLong()) }
    ?: startDate.plusDays(60)

    val startWeek = ChronoUnit.WEEKS.between(yearStart, startDate).toFloat().coerceIn(-1f, 52f)
    val endWeek = ChronoUnit.WEEKS.between(yearStart, endDate).toFloat().coerceIn(0f, 53f)

    if (endWeek <= startWeek) return

    val color = statusColor(plant.status)
    drawRect(
        color = color,
        topLeft = Offset(startWeek * weekPx, barTop),
        size = Size((endWeek - startWeek) * weekPx, barHeight),
    )

    // Germination sub-bar
    plant.daysToGermination?.let { days ->
        val germEndWeek = (startWeek + days / 7f).coerceAtMost(endWeek)
        drawRect(
            color = color.copy(alpha = 0.4f),
            topLeft = Offset(startWeek * weekPx, barTop),
            size = Size((germEndWeek - startWeek) * weekPx, barHeight),
        )
    }
}

private fun statusColor(status: String?): Color = when (status?.lowercase()) {
    "growing", "active", "transplanted" -> Color(0xFF4CAF50)
    "harvested" -> Color(0xFF8BC34A)
    "dormant" -> Color(0xFF9E9E9E)
    "planning", "seeded" -> Color(0xFF2196F3)
    "germinated", "seedling" -> Color(0xFF03A9F4)
    else -> Color(0xFF9C27B0)
}
