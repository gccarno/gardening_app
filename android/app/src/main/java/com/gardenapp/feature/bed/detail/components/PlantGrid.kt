package com.gardenapp.feature.bed.detail.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gardenapp.core.model.GridPlant
import com.gardenapp.core.ui.theme.textColorOn
import com.gardenapp.feature.bed.detail.INCHES_PER_CELL
import com.gardenapp.feature.bed.detail.cellSpan
import com.gardenapp.feature.bed.detail.cellToPlantMap

/** 1ft per cell. Cells fill the width, but stay big enough to tap and no bigger than a label needs. */
private val MIN_CELL: Dp = 56.dp
private val MAX_CELL: Dp = 128.dp

/** Test tag for the cell at (col, row) — used by the instrumented bed-grid test. */
fun bedCellTag(col: Int, row: Int) = "bed-cell-$col-$row"

// Plant colours by first letter, deterministic
private val PLANT_COLORS = listOf(
    Color(0xFF4CAF50), Color(0xFF8BC34A), Color(0xFFFF9800), Color(0xFFE91E63),
    Color(0xFF9C27B0), Color(0xFF2196F3), Color(0xFF00BCD4), Color(0xFFFF5722),
)
private fun plantColor(name: String) = PLANT_COLORS[name.hashCode().and(0x7FFFFFFF) % PLANT_COLORS.size]

/**
 * Interactive 1ft-cell grid for a raised bed.
 *
 * Grid positions are in inches: gridX/gridY are inch offsets.
 * At 12in/cell, column = gridX / 12, row = gridY / 12.
 *
 * The grid is drawn on a single canvas (so a plant can span several cells) with a
 * transparent, clickable Box per cell layered on top. The per-cell Boxes are what
 * make taps work: a single `combinedClickable` disambiguates click from long-click,
 * whereas stacked `detectTapGestures` modifiers fight over the same pointer-down.
 *
 * Tap cell        → onCellTap(gridX, gridY)  in inches
 * Long press cell → onCellLongPress(gridX, gridY) in inches
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PlantGrid(
    widthFt: Int,
    heightFt: Int,
    placed: List<GridPlant>,
    onCellTap: (gridX: Int, gridY: Int) -> Unit,
    onCellLongPress: (gridX: Int, gridY: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cols = widthFt
    val rows = heightFt

    val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
    val emptyFill = MaterialTheme.colorScheme.surfaceVariant
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelMedium.copy(textAlign = TextAlign.Center, letterSpacing = 0.sp)

    val cellToPlant = remember(placed) { cellToPlantMap(placed) }

    BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.Center) {
        val cell = (maxWidth / cols).coerceIn(MIN_CELL, MAX_CELL)
        Box(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .size(width = cell * cols, height = cell * rows)
                .drawWithCache {
                    val cellPx = cell.toPx()
                    val tiles = plantTiles(cols, rows, cellPx, cellToPlant, emptyFill, textMeasurer, labelStyle)
                    onDrawBehind { drawGrid(cols, rows, cellPx, emptyFill, gridColor, tiles) }
                },
        ) {
            Column {
                for (row in 0 until rows) {
                    Row {
                        for (col in 0 until cols) {
                            val gp = cellToPlant[Pair(col, row)]
                            Box(
                                modifier = Modifier
                                    .size(cell)
                                    .testTag(bedCellTag(col, row))
                                    .semantics {
                                        contentDescription =
                                            gp?.plantName ?: "Empty cell $col,$row"
                                    }
                                    .combinedClickable(
                                        onClick = {
                                            onCellTap(col * INCHES_PER_CELL, row * INCHES_PER_CELL)
                                        },
                                        onLongClick = {
                                            onCellLongPress(col * INCHES_PER_CELL, row * INCHES_PER_CELL)
                                        },
                                    ),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** One plant's rectangle and its name, laid out to fit inside. */
private class PlantTile(val rect: Rect, val color: Color, val fill: Color, val label: TextLayoutResult)

private fun Density.plantTiles(
    cols: Int,
    rows: Int,
    cellPx: Float,
    cellToPlant: Map<Pair<Int, Int>, GridPlant>,
    emptyFill: Color,
    textMeasurer: TextMeasurer,
    labelStyle: TextStyle,
): List<PlantTile> = cellToPlant.mapNotNull { (cell, gp) ->
    val (col, row) = cell
    // One tile per plant, from its top-left cell
    if (col != gp.gridX / INCHES_PER_CELL || row != gp.gridY / INCHES_PER_CELL) return@mapNotNull null
    if (col >= cols || row >= rows) return@mapNotNull null
    val span = cellSpan(gp.spacingIn)
    val rect = Rect(
        Offset(col * cellPx, row * cellPx),
        Size(span.coerceAtMost(cols - col) * cellPx, span.coerceAtMost(rows - row) * cellPx),
    ).deflate(1.dp.toPx())
    val color = plantColor(gp.plantName)
    val fill = color.copy(alpha = 0.7f).compositeOver(emptyFill)
    val inner = rect.deflate(2.dp.toPx())
    val box = Constraints(maxWidth = inner.width.toInt(), maxHeight = inner.height.toInt())
    fun label(size: Int) = textMeasurer.measure(
        text = gp.plantName,
        style = labelStyle.copy(color = textColorOn(fill), fontSize = size.sp, lineHeight = (size + 2).sp),
        overflow = TextOverflow.Ellipsis,
        constraints = box,
    )
    // The largest size that keeps every word whole; a name too long even for the smallest is cut short.
    val fitting = LABEL_SIZES.firstNotNullOfOrNull { size ->
        label(size).takeIf { it.multiParagraph.minIntrinsicWidth <= box.maxWidth && !it.hasVisualOverflow }
    }
    PlantTile(rect, color, fill, fitting ?: label(LABEL_SIZES.last))
}

/** Label sizes to try, in sp. */
private val LABEL_SIZES = 14 downTo 9

private fun DrawScope.drawGrid(
    cols: Int,
    rows: Int,
    cellPx: Float,
    emptyFill: Color,
    gridColor: Color,
    tiles: List<PlantTile>,
) {
    drawRect(emptyFill)
    for (c in 0..cols) {
        drawLine(gridColor, Offset(c * cellPx, 0f), Offset(c * cellPx, rows * cellPx), strokeWidth = 1f)
    }
    for (r in 0..rows) {
        drawLine(gridColor, Offset(0f, r * cellPx), Offset(cols * cellPx, r * cellPx), strokeWidth = 1f)
    }
    tiles.forEach { tile ->
        drawRect(tile.fill, tile.rect.topLeft, tile.rect.size)
        drawRect(tile.color, tile.rect.topLeft, tile.rect.size, style = Stroke(width = 2f))
        drawText(
            tile.label,
            topLeft = tile.rect.center - Offset(tile.label.size.width / 2f, tile.label.size.height / 2f),
        )
    }
}
