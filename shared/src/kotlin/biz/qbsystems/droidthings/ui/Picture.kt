package biz.qbsystems.droidthings.ui

import androidx.compose.foundation.Image
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntSize
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.size.Precision
import java.io.File

/** Whether pictures are blurred everywhere in the app, and how to change that. */
class Blur(val on: Boolean, val onChange: (Boolean) -> Unit)

val LocalBlur = compositionLocalOf { Blur(false) {} }

/** A blurred picture is drawn from a copy this many pixels wide, so that no detail is left to see. */
private const val BLURRED_SIZE = 12

@Composable
fun BlurButton() {
    val blur = LocalBlur.current
    IconToggleButton(blur.on, blur.onChange) {
        Icon(
            AppIcons.Hide, "Blur images",
            tint = if (blur.on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** All pictures go through here or [PreviewPicture]. */
@Composable
fun Picture(file: File, description: String, contentScale: ContentScale, modifier: Modifier = Modifier) {
    val blurred = LocalBlur.current.on
    val context = LocalPlatformContext.current
    val request = remember(file, blurred) {
        ImageRequest.Builder(context).data(file).apply {
            if (blurred) size(BLURRED_SIZE).precision(Precision.EXACT).memoryCacheKey("blurred:$file")
        }.build()
    }
    // A new image each time, so that the sharp one is not kept while the blurred one loads.
    key(blurred) {
        var loaded by remember(file) { mutableStateOf<Size?>(null) }
        AsyncImage(
            request, description, if (blurred) modifier.smooth(loaded) else modifier, contentScale = contentScale,
            onSuccess = { if (contentScale == ContentScale.Fit) loaded = it.painter.intrinsicSize },
        )
    }
}

@Composable
fun PreviewPicture(image: ImageBitmap, description: String, modifier: Modifier = Modifier) {
    val blurred = LocalBlur.current.on
    val shown = remember(image, blurred) { if (blurred) image.shrunk() else image }
    Image(shown, description, if (blurred) modifier.smooth(Size(shown.width.toFloat(), shown.height.toFloat())) else modifier, contentScale = ContentScale.Fit)
}

/**
 * Averages four copies, each moved by half a pixel of the small picture, which hides its pixels.
 * Modifier.blur does nothing before Android 12, and on 12 it stays empty when the picture loads after the first frame.
 *
 * [fitted] is the size of the small picture when it is drawn with [ContentScale.Fit]. Null is a picture that covers everything.
 */
private fun Modifier.smooth(fitted: Size?) = drawWithContent {
    val covered = if (fitted == null) size else fitted * minOf(size.width / fitted.width, size.height / fitted.height)
    val area = Rect(Offset((size.width - covered.width) / 2, (size.height - covered.height) / 2), covered)
    val shift = covered.minDimension / BLURRED_SIZE / 2
    val canvas = drawContext.canvas
    clipRect(area.left, area.top, area.right, area.bottom) {
        for (copy in 0..3) {
            canvas.saveLayer(area, Paint().apply { alpha = 1f / (copy + 1) })
            translate(if (copy % 2 == 0) -shift else shift, if (copy < 2) -shift else shift) {
                // Slightly larger, so that every copy still reaches all edges.
                scale((covered.width + 2 * shift) / covered.width, (covered.height + 2 * shift) / covered.height) {
                    this@drawWithContent.drawContent()
                }
            }
            canvas.restore()
        }
    }
}

/** Halves the image until it is small, which averages all pixels. */
internal fun ImageBitmap.shrunk(): ImageBitmap {
    var image = this
    while (maxOf(image.width, image.height) > BLURRED_SIZE) {
        val half = ImageBitmap((image.width / 2).coerceAtLeast(1), (image.height / 2).coerceAtLeast(1))
        Canvas(half).drawImageRect(
            image, dstSize = IntSize(half.width, half.height), paint = Paint().apply { filterQuality = FilterQuality.Low },
        )
        image = half
    }
    return image
}
