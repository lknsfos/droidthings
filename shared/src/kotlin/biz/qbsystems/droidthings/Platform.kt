package biz.qbsystems.droidthings

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.IntSize
import biz.qbsystems.droidthings.core.Civitai
import biz.qbsystems.droidthings.core.ClientDevice
import biz.qbsystems.droidthings.core.PixelImage
import biz.qbsystems.droidthings.core.ServerAddress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import java.io.File

/** What Android and the desktop do differently. */
interface Platform {
    /** Shown on the Mac as the device that asked for the image. */
    val deviceName: String
    val deviceType: ClientDevice

    /** "phone" or "computer", for messages. */
    val device: String
    val actions: ImageActions
    val picking: Picking

    fun imageBitmap(image: PixelImage): ImageBitmap
    fun writePng(image: PixelImage, file: File)

    /**
     * Writes any image as an upright JPEG without metadata, such as the place where a photo was taken.
     * Each side of it is at most [maxSize]. Throws an IOException if this is not an image.
     */
    fun importImage(data: ByteArray, target: File, maxSize: Int): IntSize

    /** Scales the image to cover this size and cuts off what is left over on both sides. */
    fun readImage(file: File, width: Int, height: Int): PixelImage

    /** Called on the main screen for as long as the app is open. */
    @Composable
    fun imagePickers(onPicked: (PickedImage) -> Unit): List<ImagePicker>

    /** Copies the image to a place outside the app. Returns what to tell the person, if anything. */
    suspend fun save(file: File): String?

    /** Hands the image to other apps. Returns what to tell the person, if anything. */
    suspend fun share(file: File): String?
    fun shareReport(report: String): String?

    /** Puts text on the clipboard. Returns what to tell the person, if the system does not say it by itself. */
    fun copyText(text: String): String?

    /** The text on the clipboard. */
    fun pasteText(): String?

    /** Hands text to other apps. Null where copying has to do. */
    val shareText: ((String) -> Unit)? get() = null

    fun discoverServers(): Flow<List<FoundServer>>

    /** The queue started, or a LoRA is being added. Android keeps the app awake until both have ended. */
    fun onWorkStarted()

    /** Asks to let the app work in the background. Null when the system does not limit it, or no longer does. */
    @Composable
    fun allowBackground(): (() -> Unit)? = null

    @Composable
    fun BackHandler(enabled: Boolean, onBack: () -> Unit)
}

/** How the lists of models and LoRAs are handled. Phones need nothing extra. */
open class Picking(
    /** Opens lists at their full height, because a half open sheet takes the mouse wheel for itself. */
    val byMouse: Boolean = false,
) {
    /** Shows that a list goes on, and moves it. */
    @Composable
    open fun Scrollbar(list: LazyListState, modifier: Modifier) = Unit
}

/** The labels of the two platform buttons above an image. */
data class ImageActions(val save: String, val share: String, val shareIcon: ImageVector, val shareReport: String)

data class FoundServer(val name: String, val address: ServerAddress) {
    companion object {
        /** Draw Things announces itself as "<name>_tls" or "<name>_notls". */
        const val SERVICE = "_dt-grpc._tcp."

        fun of(service: String, host: String, port: Int) = FoundServer(
            name = service.removeSuffix("_notls").removeSuffix("_tls"),
            address = ServerAddress(host, port, tls = !service.endsWith("_notls")),
        )
    }
}

/** Everything that lives as long as the app does. */
class Services(
    val platform: Platform, storage: TextStorage, files: File, cache: File, scope: CoroutineScope, civitai: String = Civitai.SITE,
) {
    val crashes = CrashReport(files)
    val settings by lazy { SettingsStore(storage) }
    val gallery by lazy { GalleryStore(File(files, "images"), platform) }
    val collections by lazy { CollectionStore(settings) }
    val sources by lazy { SourceStore(File(files, "sources"), platform) }
    val server by lazy { ServerRepository(File(cache, "configs.json"), platform, settings, scope) }
    val imports by lazy { LoraImports(platform, server, settings, File(cache, "lora"), scope, civitai) }
    val generator by lazy { Generator(platform, server, settings, gallery, sources, scope) }
}
