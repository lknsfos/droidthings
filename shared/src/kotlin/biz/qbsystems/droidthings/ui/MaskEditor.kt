package biz.qbsystems.droidthings.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import biz.qbsystems.droidthings.SourceImage
import biz.qbsystems.droidthings.core.BrushStroke
import biz.qbsystems.droidthings.core.Crop
import biz.qbsystems.droidthings.core.GenerationConfig
import java.io.File
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Paints on the part of the source image that the new one shows. Every stroke counts at once, so closing loses nothing. */
@Composable
fun MaskEditor(
    file: File, source: SourceImage, config: GenerationConfig, strokes: List<BrushStroke>,
    onChange: (List<BrushStroke>) -> Unit, onClose: () -> Unit,
) = Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
    Surface(Modifier.fillMaxSize()) {
        // As a part of the shorter side, so that the brush looks the same on every image.
        var brush by rememberSaveable { mutableFloatStateOf(0.12f) }
        Column(
            Modifier.safeDrawingPadding().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Area to change", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                BlurButton()
            }
            Text(
                "Paint over what should change, a little past its edges, and describe in the prompt what belongs there.", Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Box(Modifier.weight(1f), Alignment.Center) {
                Box(Modifier.aspectRatio(config.width.toFloat() / config.height).clipToBounds()) {
                    Picture(file, "Source image", ContentScale.Crop, Modifier.fillMaxSize())
                    MaskCanvas(Crop(source.width, source.height, config.width, config.height), strokes, brush, onChange)
                }
            }
            Column(Modifier.widthIn(max = 600.dp)) {
                ValueSlider("Brush size", brush, 0.02f..0.4f, 0.01f, Float::percent) { brush = it }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ onChange(strokes.dropLast(1)) }, enabled = strokes.isNotEmpty()) { Text("Undo") }
                    TextButton({ onChange(emptyList()) }, enabled = strokes.isNotEmpty()) { Text("Clear") }
                    Spacer(Modifier.weight(1f))
                    Button(onClose) { Text("Done") }
                }
            }
        }
    }
}

/** Rare in photos, so that it stands out. */
private val PAINT = Color(0xFFFF2BD6)

@Composable
private fun MaskCanvas(crop: Crop, strokes: List<BrushStroke>, brush: Float, onChange: (List<BrushStroke>) -> Unit) {
    var current by remember { mutableStateOf<BrushStroke?>(null) }
    val latest by rememberUpdatedState(strokes)
    val change by rememberUpdatedState(onChange)
    Canvas(
        Modifier.fillMaxSize().semantics { contentDescription = "Paint here" }
            // In a layer of its own, so that strokes over each other don't get darker.
            .graphicsLayer(alpha = 0.6f, compositingStrategy = CompositingStrategy.Offscreen)
            .pointerInput(crop.width, crop.height, brush) {
                val zoom = size.width.toFloat() / crop.width
                val width = brush * minOf(crop.width, crop.height) / crop.scale
                fun place(at: Offset) = listOf(crop.sourceX(at.x / zoom), crop.sourceY(at.y / zoom)).map { (it * 10).roundToInt() / 10f }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    var stroke = BrushStroke(place(down.position), width)
                    current = stroke
                    try {
                        drag(down.id) {
                            it.consume()
                            val (x, y) = place(it.position)
                            val (lastX, lastY) = stroke.points.takeLast(2)
                            // Closer points would only make the saved mask longer.
                            if (hypot(x - lastX, y - lastY) >= width / 12) {
                                stroke = stroke.copy(points = stroke.points + x + y)
                                current = stroke
                            }
                        }
                    } finally {
                        current = null
                    }
                    change(latest + stroke)
                }
            },
    ) {
        val zoom = size.width / crop.width
        for (stroke in strokes + listOfNotNull(current)) {
            val points = stroke.points.chunked(2).map { (x, y) -> Offset(crop.x(x) * zoom, crop.y(y) * zoom) }
            val width = stroke.width * crop.scale * zoom
            if (points.size == 1) drawCircle(PAINT, width / 2, points[0])
            else drawPath(
                Path().apply {
                    moveTo(points[0].x, points[0].y)
                    for (point in points.drop(1)) lineTo(point.x, point.y)
                },
                PAINT, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }
}
