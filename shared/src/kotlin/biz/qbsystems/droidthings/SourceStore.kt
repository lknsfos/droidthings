package biz.qbsystems.droidthings

import androidx.compose.ui.graphics.vector.ImageVector
import biz.qbsystems.droidthings.core.PixelImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import java.util.UUID

/** The image that a new one starts from. */
@Serializable
data class SourceImage(val file: String, val origin: String, val width: Int, val height: Int)

/** One way to bring in an image from outside the app. */
class ImagePicker(val label: String, val icon: ImageVector, val open: () -> Unit)

/** What the person picked. [origin] is for display, and [read] may take a while. */
class PickedImage(val origin: String, val read: () -> ByteArray)

/**
 * Copies of the source images, so that a job in the queue does not depend on a photo that may be
 * deleted in the meantime. They stay as long as the Create screen or the queue needs them.
 */
class SourceStore(private val folder: File, private val platform: Platform) {
    init {
        folder.mkdirs()
    }

    fun file(source: SourceImage) = File(folder, source.file)

    suspend fun add(picked: PickedImage): SourceImage = withContext(Dispatchers.IO) {
        val target = File(folder, "${UUID.randomUUID()}.jpg")
        try {
            val size = platform.importImage(picked.read(), target, MAX_SIZE)
            SourceImage(target.name, picked.origin, size.width, size.height)
        } catch (e: Throwable) {
            target.delete()
            throw e
        }
    }

    /** The middle of the image, in exactly this size. */
    suspend fun pixels(source: SourceImage, width: Int, height: Int): PixelImage =
        withContext(Dispatchers.IO) { platform.readImage(file(source), width, height) }

    fun keepOnly(used: List<SourceImage>) {
        val names = used.map { it.file }.toSet()
        folder.listFiles().orEmpty().filter { it.name !in names }.forEach { it.delete() }
    }

    private companion object {
        const val MAX_SIZE = 2048
    }
}
