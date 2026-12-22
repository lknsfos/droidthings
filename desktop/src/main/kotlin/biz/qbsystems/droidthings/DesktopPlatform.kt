package biz.qbsystems.droidthings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.IntSize
import biz.qbsystems.droidthings.core.ClientDevice
import biz.qbsystems.droidthings.core.PixelImage
import biz.qbsystems.droidthings.ui.AppIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Color
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException
import java.net.InetAddress
import javax.imageio.ImageIO
import kotlin.math.roundToInt

class DesktopPlatform : Platform {
    override val deviceName: String by lazy {
        runCatching { InetAddress.getLocalHost().hostName }.getOrNull() ?: System.getProperty("os.name")
    }
    override val deviceType = ClientDevice.COMPUTER
    override val device = "computer"
    override val actions = ImageActions("Save as", "Copy", AppIcons.Copy, "Copy report")

    /** The parent of file dialogs. */
    var window: Frame? = null

    private var lastFolder: String? = null
    private val backActions = mutableListOf<() -> Unit>()

    override fun imageBitmap(image: PixelImage): ImageBitmap = picture(image).toComposeImageBitmap()

    override fun writePng(image: PixelImage, file: File) {
        if (!ImageIO.write(picture(image), "png", file)) throw IOException("No PNG writer")
    }

    private fun picture(image: PixelImage) = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_ARGB).apply {
        setRGB(0, 0, image.width, image.height, image.argb, 0, image.width)
    }

    override fun importImage(data: ByteArray, target: File, maxSize: Int): IntSize = decode(data).use { image ->
        val scale = minOf(1f, maxSize.toFloat() / maxOf(image.width, image.height))
        val size = IntSize((image.width * scale).roundToInt().coerceAtLeast(1), (image.height * scale).roundToInt().coerceAtLeast(1))
        draw(image, size.width, size.height).use {
            target.writeBytes(it.encodeToData(EncodedImageFormat.JPEG, 95)?.bytes ?: throw IOException("Could not write the image"))
        }
        size
    }

    override fun readImage(file: File, width: Int, height: Int): PixelImage = decode(file.readBytes()).use { image ->
        draw(image, width, height).use {
            val pixels = IntArray(width * height)
            it.toComposeImageBitmap().readPixels(pixels)
            PixelImage(width, height, pixels)
        }
    }

    /** Skia reads more formats than Java does, and turns photos upright. */
    private fun decode(data: ByteArray) = try {
        Image.makeFromEncoded(data)
    } catch (e: IllegalArgumentException) {
        throw IOException("Not an image", e)
    }

    /** Covers the whole size with the middle of the image. What is transparent becomes white. */
    private fun draw(image: Image, width: Int, height: Int): Image = Surface.makeRasterN32Premul(width, height).use { surface ->
        val scale = maxOf(width.toFloat() / image.width, height.toFloat() / image.height)
        val part = Rect.makeXYWH(
            (image.width - width / scale) / 2, (image.height - height / scale) / 2, width / scale, height / scale,
        )
        surface.canvas.clear(Color.WHITE)
        surface.canvas.drawImageRect(
            image, part, Rect.makeWH(width.toFloat(), height.toFloat()),
            FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR), null, true,
        )
        surface.makeImageSnapshot()
    }

    @Composable
    override fun imagePickers(onPicked: (PickedImage) -> Unit): List<ImagePicker> {
        val latest by rememberUpdatedState(onPicked)
        return remember { listOf(ImagePicker("Choose a file", AppIcons.Folder) { chooseFile()?.let { latest(it) } }) }
    }

    private fun chooseFile(): PickedImage? {
        val dialog = FileDialog(window, "Choose an image", FileDialog.LOAD).apply {
            directory = lastFolder
            // Linux uses the filter and Windows the pattern.
            setFilenameFilter { _, name -> name.substringAfterLast('.').lowercase() in IMAGE_TYPES }
            if (System.getProperty("os.name").startsWith("Windows")) file = IMAGE_TYPES.joinToString(";") { "*.$it" }
            isVisible = true
        }
        val name = dialog.file ?: return null
        lastFolder = dialog.directory
        return PickedImage("From a file") { File(dialog.directory, name).readBytes() }
    }

    override suspend fun save(file: File): String? {
        val dialog = FileDialog(window, "Save the image", FileDialog.SAVE).apply {
            directory = lastFolder
            this.file = file.name
            isVisible = true
        }
        val name = dialog.file ?: return null
        lastFolder = dialog.directory
        val target = saveTarget(File(dialog.directory, name))
        withContext(Dispatchers.IO) { file.copyTo(target, overwrite = true) }
        return "Saved to ${target.path}"
    }

    override suspend fun share(file: File): String {
        val picture = withContext(Dispatchers.IO) {
            val source = ImageIO.read(file) ?: throw IOException("Not an image")
            // Clipboards on Windows can't hold transparency.
            BufferedImage(source.width, source.height, BufferedImage.TYPE_INT_RGB).apply {
                createGraphics().run {
                    drawImage(source, 0, 0, null)
                    dispose()
                }
            }
        }
        copy(object : Transferable {
            override fun getTransferDataFlavors() = arrayOf(DataFlavor.imageFlavor)
            override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.imageFlavor
            override fun getTransferData(flavor: DataFlavor) = picture
        })
        return "Image copied"
    }

    override fun shareReport(report: String): String {
        copy(StringSelection(report))
        return "Report copied"
    }

    private fun copy(content: Transferable) = try {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(content, null)
    } catch (e: IllegalStateException) {
        throw IOException("The clipboard is busy", e)
    }

    override fun discoverServers() = findServers()

    override fun onWorkStarted() = Unit

    @Composable
    override fun BackHandler(enabled: Boolean, onBack: () -> Unit) {
        val latest by rememberUpdatedState(onBack)
        DisposableEffect(enabled) {
            val action = { latest() }
            if (enabled) backActions += action
            onDispose { backActions -= action }
        }
    }

    private companion object {
        val IMAGE_TYPES = listOf("jpg", "jpeg", "png", "webp", "bmp", "gif")
    }

    /** Runs what the back button does on a phone. */
    fun back(): Boolean {
        val action = backActions.lastOrNull() ?: return false
        action()
        return true
    }
}

/** Adds a missing .png. The dialog did not ask about that longer name, so an existing file is left alone. */
internal fun saveTarget(chosen: File): File {
    if (chosen.extension.equals("png", ignoreCase = true)) return chosen
    return generateSequence(1) { it + 1 }
        .map { File(chosen.path + (if (it == 1) "" else " ($it)") + ".png") }
        .first { !it.exists() }
}
