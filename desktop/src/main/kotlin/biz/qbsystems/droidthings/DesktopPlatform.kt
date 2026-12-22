package biz.qbsystems.droidthings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import biz.qbsystems.droidthings.core.ClientDevice
import biz.qbsystems.droidthings.core.PixelImage
import biz.qbsystems.droidthings.ui.AppIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
