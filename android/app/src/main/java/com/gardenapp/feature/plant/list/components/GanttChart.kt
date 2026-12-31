package com.gardenapp.feature.plant.list.components

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.gardenapp.core.model.Garden
import com.gardenapp.core.model.Plant
import java.time.LocalDate
import java.time.MonthDay
import java.time.temporal.ChronoUnit

private val MONTH_LABELS = listOf("Jan","Feb","Mar","Apr","May","Jun","Jul","Aug","Sep","Oct","Nov","Dec")
private const val HEADER_HEIGHT_DP = 32
private const val ROW_HEIGHT_DP = 36
private const val LABEL_WIDTH_DP = 120
private const val WEEK_WIDTH_DP = 28

/** The chart covers this many months either side of today. */
private const val MONTHS_EACH_WAY = 12L

val FROST_SEASON_COLOR = Color(0x332196F3)

@Composable
fun GanttChart(
    plants: List<Plant>,
    gardens: List<Garden>,
    modifier: Modifier = Modifier,
) {
    val today = remember { LocalDate.now() }
    val start = remember { today.minusMonths(MONTHS_EACH_WAY).withDayOfMonth(1) }
    val end = remember { today.plusMonths(MONTHS_EACH_WAY + 1).withDayOfMonth(1) }
    val chartWidth = weeksBetween(start, end).times(WEEK_WIDTH_DP).dp
    val rows = remember(plants, gardens) { timelineRows(plants, gardens) }

    val textMeasurer = rememberTextMeasurer()
    val colorScheme = MaterialTheme.colorScheme
    val todayWeek = weeksBetween(start, today)
    val todayColor = Color(0x88FF5722.toInt())

    BoxWithConstraints(modifier = modifier) {
        // Open with today in the middle.
        val initialScroll = with(LocalDensity.current) {
            ((todayWeek * WEEK_WIDTH_DP).dp - (maxWidth - LABEL_WIDTH_DP.dp) / 2).roundToPx()
        }
        val monthScroll = rememberScrollState(initialScroll.coerceAtLeast(0))

        Column {
            // Months stay put while the rows scroll under them; both share monthScroll.
            Box(
                modifier = Modifier
                    .padding(start = LABEL_WIDTH_DP.dp)
                    .horizontalScroll(monthScroll)
                    .width(chartWidth)
                    .height(HEADER_HEIGHT_DP.dp)
                    .drawBehind {
                        val weekPx = WEEK_WIDTH_DP.dp.toPx()
                        drawMonthHeaders(textMeasurer, start, end, weekPx, size.height, colorScheme)
                        drawLine(
                            color = todayColor,
                            start = Offset(todayWeek * weekPx, 0f),
                            end = Offset(todayWeek * weekPx, size.height),
                            strokeWidth = 2.dp.toPx(),
                        )
                    },
            )
            Row(modifier = Modifier.verticalScroll(rememberScrollState())) {
                // Fixed label column, above the chart so a bed's heading can run across it
                Column(modifier = Modifier.width(LABEL_WIDTH_DP.dp).zIndex(1f)) {
                    rows.forEach { row ->
                        when (row) {
                            is TimelineRow.Heading -> Box(
                                modifier = Modifier
                                    .height(ROW_HEIGHT_DP.dp)
                                    .fillMaxWidth()
                                    .background(colorScheme.surfaceVariant),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                Text(
                                    text = row.text,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .wrapContentWidth(Alignment.Start, unbounded = true)
                                        .widthIn(max = this@BoxWithConstraints.maxWidth)
                                        .padding(horizontal = 4.dp),
                                )
                            }
                            is TimelineRow.PlantLine -> Box(
                                modifier = Modifier.height(ROW_HEIGHT_DP.dp).fillMaxWidth(),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                Text(
                                    text = row.plant.name,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 4.dp),
                                )
                            }
                        }
                    }
                }

                // Scrollable chart area
                Box(
                    modifier = Modifier
                        .horizontalScroll(monthScroll)
                        .width(chartWidth)
                        .height((rows.size * ROW_HEIGHT_DP).dp)
                        .drawWithCache {
                            val weekPx = WEEK_WIDTH_DP.dp.toPx()
                            val rowPx = ROW_HEIGHT_DP.dp.toPx()
                            val dashEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 4f), 0f)
                            val frostByGarden = gardens.associate { it.id to frostMarks(it, start, end) }

                            onDrawBehind {
                                rows.forEachIndexed { i, row ->
                                    val top = i * rowPx
                                    if (row !is TimelineRow.PlantLine) {
                                        drawRect(colorScheme.surfaceVariant, Offset(0f, top), Size(size.width, rowPx))
                                        return@forEachIndexed
                                    }
                                    // Frost, row by row: each plant follows its own garden
                                    frostByGarden[row.plant.gardenId]?.let { frost ->
                                        frost.seasons.forEach { (from, to) ->
                                            drawRect(
                                                color = FROST_SEASON_COLOR,
                                                topLeft = Offset(from * weekPx, top),
                                                size = Size((to - from) * weekPx, rowPx),
                                            )
                                        }
                                        frost.days.forEach { (week, color) ->
                                            drawLine(
                                                color = color,
                                                start = Offset(week * weekPx, top),
                                                end = Offset(week * weekPx, top + rowPx),
                                                strokeWidth = 1.5.dp.toPx(),
                                                pathEffect = dashEffect,
                                            )
                                        }
                                    }
                                    drawPlantBar(row.plant, start, weekPx, top + rowPx * 0.2f, rowPx * 0.6f)
                                }

                                val todayX = todayWeek * weekPx
                                drawLine(
                                    color = todayColor,
                                    start = Offset(todayX, 0f),
                                    end = Offset(todayX, size.height),
                                    strokeWidth = 2.dp.toPx(),
                                )
                            }
                        },
                )
            }
        }
    }
}

private fun weeksBetween(from: LocalDate, to: LocalDate): Float = ChronoUnit.DAYS.between(from, to) / 7f

/** One garden's frost, in weeks from the chart's start: shaded stretches and the dated lines. */
private class FrostMarks(val seasons: List<Pair<Float, Float>>, val days: List<Pair<Float, Color>>)

private fun frostMarks(garden: Garden, start: LocalDate, end: LocalDate): FrostMarks {
    val last = parseFrostDay(garden.lastFrostDate)
    val first = parseFrostDay(garden.firstFrostDate)
    fun yearly(day: MonthDay?, color: Color) =
        if (day == null) emptyList()
        else (start.year..end.year).map { day.atYear(it) }.filter { it in start..end }
            .map { weeksBetween(start, it) to color }
    return FrostMarks(
        seasons = if (last == null || first == null) emptyList() else frostSeasons(last, first, start, end).map {
            weeksBetween(start, maxOf(it.start, start)) to weeksBetween(start, minOf(it.endInclusive, end))
        },
        days = yearly(last, Color(0xBB2196F3)) + yearly(first, Color(0xBBFF9800)),
    )
}

private fun DrawScope.drawMonthHeaders(
    textMeasurer: TextMeasurer,
    start: LocalDate,
    end: LocalDate,
    weekPx: Float,
    headerPx: Float,
    colors: ColorScheme,
) {
    val labelStyle = TextStyle(fontSize = 9.sp, color = colors.onSurfaceVariant)
    generateSequence(start) { it.plusMonths(1) }.takeWhile { it < end }.forEach { month ->
        val x = weeksBetween(start, month) * weekPx
        drawLine(
            color = colors.outlineVariant,
            start = Offset(x, 0f),
            end = Offset(x, headerPx),
            strokeWidth = 1f,
        )
        val name = MONTH_LABELS[month.monthValue - 1]
        drawText(
            textMeasurer = textMeasurer,
            text = if (month.monthValue == 1) "$name ${month.year}" else name,
            topLeft = Offset(x + 2f, headerPx * 0.2f),
            style = labelStyle,
        )
    }
}

private fun DrawScope.drawPlantBar(
    plant: Plant,
    chartStart: LocalDate,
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

    val chartWeeks = size.width / weekPx
    val startWeek = weeksBetween(chartStart, startDate).coerceIn(0f, chartWeeks)
    val endWeek = weeksBetween(chartStart, endDate).coerceIn(0f, chartWeeks)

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
