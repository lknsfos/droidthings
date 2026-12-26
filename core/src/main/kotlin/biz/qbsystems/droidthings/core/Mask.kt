package biz.qbsystems.droidthings.core

import kotlinx.serialization.Serializable
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

/** One line of a round brush, in pixels of the source image. [points] holds x and y in turn. */
@Serializable
data class BrushStroke(val points: List<Float>, val width: Float)

/** Says which part of a source image fills a new image of [width] by [height]: the middle, as large as it goes. */
class Crop(sourceWidth: Int, sourceHeight: Int, val width: Int, val height: Int) {
    /** Pixels of the new image for each pixel of the source. */
    val scale = max(width.toFloat() / sourceWidth, height.toFloat() / sourceHeight)
    private val left = (sourceWidth * scale - width) / 2
    private val top = (sourceHeight * scale - height) / 2

    fun x(sourceX: Float) = sourceX * scale - left
    fun y(sourceY: Float) = sourceY * scale - top
    fun sourceX(x: Float) = (x + left) / scale
    fun sourceY(y: Float) = (y + top) / scale
}

/** Which pixels are to be drawn anew, row by row. */
class Mask(val width: Int, val height: Int, val painted: BooleanArray) {
    val isEmpty get() = painted.none { it }

    companion object {
        /** What the strokes cover within the crop. */
        fun of(strokes: List<BrushStroke>, crop: Crop): Mask {
            val painted = BooleanArray(crop.width * crop.height)
            for (stroke in strokes) {
                val radius = stroke.width * crop.scale / 2
                val points = stroke.points.chunked(2).filter { it.size == 2 }.map { (x, y) -> crop.x(x) to crop.y(y) }
                for (i in points.indices) {
                    val (toX, toY) = points[i]
                    val (fromX, fromY) = points[max(0, i - 1)]
                    line(painted, crop.width, crop.height, fromX, fromY, toX, toY, radius)
                }
            }
            return Mask(crop.width, crop.height, painted)
        }

        /** Fills all pixels whose middle is within [radius] of the line. */
        private fun line(
            painted: BooleanArray, width: Int, height: Int, fromX: Float, fromY: Float, toX: Float, toY: Float, radius: Float,
        ) {
            val dx = toX - fromX
            val dy = toY - fromY
            val length = dx * dx + dy * dy
            val columns = floor(minOf(fromX, toX) - radius).toInt().coerceAtLeast(0)..ceil(maxOf(fromX, toX) + radius).toInt().coerceAtMost(width - 1)
            val rows = floor(minOf(fromY, toY) - radius).toInt().coerceAtLeast(0)..ceil(maxOf(fromY, toY) + radius).toInt().coerceAtMost(height - 1)
            for (row in rows) for (column in columns) {
                val x = column + 0.5f - fromX
                val y = row + 0.5f - fromY
                val along = if (length == 0f) 0f else ((x * dx + y * dy) / length).coerceIn(0f, 1f)
                val awayX = x - along * dx
                val awayY = y - along * dy
                if (awayX * awayX + awayY * awayY <= radius * radius) painted[row * width + column] = true
            }
        }
    }
}
