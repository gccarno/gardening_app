package com.gardenapp.feature.canvas.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import com.gardenapp.core.model.Bed
import com.gardenapp.core.model.CanvasPlant
import com.gardenapp.core.model.ViewTransform
import kotlin.math.abs

const val PIXELS_PER_FOOT = 80f

private val BED_COLORS = listOf(
    Color(0xFF4CAF50), Color(0xFF2196F3), Color(0xFFFF9800),
    Color(0xFF9C27B0), Color(0xFFF44336), Color(0xFF009688),
    Color(0xFF795548), Color(0xFFE91E63),
)

@Composable
fun PlannerCanvas(
    placedBeds: List<Bed>,
    canvasPlants: List<CanvasPlant>,
    transform: ViewTransform,
    selectedBedId: Int?,
    selectedPlantId: Int?,
    onTransformChange: (ViewTransform) -> Unit,
    onBedSelected: (Int?) -> Unit,
    onPlantSelected: (Int?) -> Unit,
    onBedMoveLocal: (Int, Offset) -> Unit,
    onPlantMoveLocal: (Int, Offset) -> Unit,
    onMoveCommit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val textMeasurer = rememberTextMeasurer()
    val primaryColor = MaterialTheme.colorScheme.primary
    val gridColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    // A backing keeps names readable on any bed or plant colour.
    val labelStyle = TextStyle(
        fontSize = 10.sp,
        color = MaterialTheme.colorScheme.onSurface,
        background = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
    )

    fun screenToWorld(screenPos: Offset) = Offset(
        x = (screenPos.x - transform.translateX) / (transform.scale * PIXELS_PER_FOOT),
        y = (screenPos.y - transform.translateY) / (transform.scale * PIXELS_PER_FOOT),
    )

    fun hitTestBed(worldPos: Offset): Bed? = placedBeds.lastOrNull { bed ->
        val x = bed.posX ?: return@lastOrNull false
        val y = bed.posY ?: return@lastOrNull false
        worldPos.x in x..(x + bed.widthFt) && worldPos.y in y..(y + bed.heightFt)
    }

    fun hitTestPlant(worldPos: Offset): CanvasPlant? = canvasPlants.lastOrNull { p ->
        val dx = worldPos.x - p.posX
        val dy = worldPos.y - p.posY
        (dx * dx + dy * dy) <= p.radiusFt * p.radiusFt
    }

    // The gesture handlers below live as long as the screen. Restarting them when the
    // state changes would drop a drag or pinch after its first step.
    val currentTransform by rememberUpdatedState(transform)
    val onTap by rememberUpdatedState { screenPos: Offset ->
        val wp = screenToWorld(screenPos)
        val hitBed = hitTestBed(wp)
        val hitPlant = hitTestPlant(wp)
        when {
            hitBed != null -> onBedSelected(if (selectedBedId == hitBed.id) null else hitBed.id)
            hitPlant != null -> onPlantSelected(if (selectedPlantId == hitPlant.id) null else hitPlant.id)
            else -> { onBedSelected(null); onPlantSelected(null) }
        }
    }
    // Moves the selected item; false when nothing is selected.
    val moveSelected by rememberUpdatedState { worldDelta: Offset ->
        when {
            selectedBedId != null -> { onBedMoveLocal(selectedBedId, worldDelta); true }
            selectedPlantId != null -> { onPlantMoveLocal(selectedPlantId, worldDelta); true }
            else -> false
        }
    }
    val currentOnTransformChange by rememberUpdatedState(onTransformChange)
    val currentOnMoveCommit by rememberUpdatedState(onMoveCommit)

    Box(modifier = modifier
        // Tap → select/deselect
        .pointerInput(Unit) { detectTapGestures { onTap(it) } }
        // One finger moves the selected item or pans; two fingers zoom and pan.
        // One handler for both: as two, the pinch detector consumed the drags.
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                // Several events can arrive before the next recomposition.
                var live = currentTransform
                var pan = Offset.Zero
                var zoom = 1f
                var pastSlop = false
                do {
                    val event = awaitPointerEvent()
                    val panStep = event.calculatePan()
                    val zoomStep = event.calculateZoom()
                    if (!pastSlop) {
                        pan += panStep
                        zoom *= zoomStep
                        val zoomMotion = abs(1 - zoom) * event.calculateCentroidSize(useCurrent = false)
                        pastSlop = pan.getDistance() > viewConfiguration.touchSlop ||
                            zoomMotion > viewConfiguration.touchSlop
                    }
                    if (pastSlop) {
                        val pinching = event.changes.count { it.pressed } > 1
                        if (pinching || !moveSelected(panStep / (live.scale * PIXELS_PER_FOOT))) {
                            val scale = (live.scale * zoomStep).coerceIn(0.3f, 2f)
                            val ratio = scale / live.scale
                            val centroid = event.calculateCentroid(useCurrent = false)
                                .takeIf { it.isSpecified } ?: Offset.Zero
                            live = ViewTransform(
                                scale = scale,
                                translateX = centroid.x - ratio * (centroid.x - live.translateX) + panStep.x,
                                translateY = centroid.y - ratio * (centroid.y - live.translateY) + panStep.y,
                            )
                            currentOnTransformChange(live)
                        }
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                    }
                } while (event.changes.any { it.pressed })
                currentOnMoveCommit()
            }
        },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            withTransform({
                translate(transform.translateX, transform.translateY)
                scale(transform.scale, transform.scale, Offset.Zero)
            }) {
                drawGrid(gridColor)
                drawBeds(placedBeds, selectedBedId, primaryColor, textMeasurer, labelStyle)
                drawCanvasPlants(canvasPlants, selectedPlantId, primaryColor, textMeasurer, labelStyle)
            }
        }
    }
}

private fun DrawScope.drawGrid(gridColor: Color) {
    val pxPerFt = PIXELS_PER_FOOT
    val cols = (size.width / pxPerFt).toInt() + 2
    val rows = (size.height / pxPerFt).toInt() + 2
    for (c in 0..cols) drawLine(gridColor, Offset(c * pxPerFt, 0f), Offset(c * pxPerFt, size.height))
    for (r in 0..rows) drawLine(gridColor, Offset(0f, r * pxPerFt), Offset(size.width, r * pxPerFt))
}

private fun DrawScope.drawBeds(
    beds: List<Bed>,
    selectedBedId: Int?,
    primaryColor: Color,
    textMeasurer: TextMeasurer,
    labelStyle: TextStyle,
) {
    val pxPerFt = PIXELS_PER_FOOT
    beds.forEachIndexed { i, bed ->
        val x = (bed.posX ?: 0f) * pxPerFt
        val y = (bed.posY ?: 0f) * pxPerFt
        val w = bed.widthFt * pxPerFt
        val h = bed.heightFt * pxPerFt
        val color = BED_COLORS[i % BED_COLORS.size]
        val isSelected = bed.id == selectedBedId

        drawRect(color.copy(alpha = 0.7f), topLeft = Offset(x, y), size = Size(w, h))

        val strokeColor = if (isSelected) primaryColor else Color.White.copy(alpha = 0.8f)
        val strokeWidth = if (isSelected) 3f else 1.5f
        val pathEffect = if (isSelected)
            PathEffect.dashPathEffect(floatArrayOf(12f, 6f), 0f) else null
        drawRect(strokeColor, topLeft = Offset(x, y), size = Size(w, h),
            style = Stroke(width = strokeWidth, pathEffect = pathEffect))

        // Label. Draw the measured layout: drawText(textMeasurer, …) sizes its text from
        // the space left of the canvas edge and throws once that is negative.
        val label = bed.name
        val measured = textMeasurer.measure(label, labelStyle)
        drawText(
            textLayoutResult = measured,
            topLeft = Offset(x + w / 2 - measured.size.width / 2, y + h / 2 - measured.size.height / 2),
        )
        // Dimensions sub-label
        val dimLabel = "${bed.widthFt.toInt()}×${bed.heightFt.toInt()}ft"
        val dimMeasured = textMeasurer.measure(dimLabel, labelStyle.copy(fontSize = 8.sp))
        drawText(
            textLayoutResult = dimMeasured,
            topLeft = Offset(x + w / 2 - dimMeasured.size.width / 2, y + h / 2 + measured.size.height / 2),
        )
    }
}

private fun DrawScope.drawCanvasPlants(
    plants: List<CanvasPlant>,
    selectedPlantId: Int?,
    primaryColor: Color,
    textMeasurer: TextMeasurer,
    labelStyle: TextStyle,
) {
    val pxPerFt = PIXELS_PER_FOOT
    plants.forEach { plant ->
        val cx = plant.posX * pxPerFt
        val cy = plant.posY * pxPerFt
        val r = plant.radiusFt * pxPerFt
        val isSelected = plant.id == selectedPlantId

        val color = plant.color?.let { parseHexColor(it) } ?: Color(0xFF66BB6A)
        drawCircle(color.copy(alpha = 0.75f), radius = r, center = Offset(cx, cy))

        val strokeColor = if (isSelected) primaryColor else Color.White.copy(alpha = 0.8f)
        val strokeWidth = if (isSelected) 3f else 1.5f
        drawCircle(strokeColor, radius = r, center = Offset(cx, cy), style = Stroke(width = strokeWidth))

        // Label
        val label = (plant.label ?: plant.name).take(12)
        val measured = textMeasurer.measure(label, labelStyle.copy(fontSize = 8.sp))
        drawText(
            textLayoutResult = measured,
            topLeft = Offset(cx - measured.size.width / 2f, cy - measured.size.height / 2f),
        )
    }
}

private fun parseHexColor(hex: String): Color = try {
    val clean = hex.trimStart('#')
    val long = java.lang.Long.parseLong(clean.padStart(8, 'F'), 16)
    Color(long.toInt())
} catch (e: Exception) {
    Color(0xFF66BB6A)
}
