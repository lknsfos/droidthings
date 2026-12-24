package biz.qbsystems.droidthings

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.MediaStore
import android.provider.Settings
import android.util.Size
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import androidx.core.content.FileProvider
import androidx.core.content.edit
import androidx.core.graphics.applyCanvas
import androidx.core.graphics.createBitmap
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import biz.qbsystems.droidthings.core.ClientDevice
import biz.qbsystems.droidthings.core.PixelImage
import biz.qbsystems.droidthings.ui.AppIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.roundToInt

class AndroidPlatform(private val context: Context) : Platform {
    override val deviceName: String = Build.MODEL ?: "Android"
    override val deviceType = ClientDevice.PHONE
    override val device = "phone"
    override val picking = Picking()
    override val actions = ImageActions("Save to Photos", "Share", AppIcons.Share, "Share report")

    override fun imageBitmap(image: PixelImage): ImageBitmap = bitmap(image).asImageBitmap()

    override fun writePng(image: PixelImage, file: File) {
        file.outputStream().use { bitmap(image).compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun bitmap(image: PixelImage) =
        Bitmap.createBitmap(image.argb, image.width, image.height, Bitmap.Config.ARGB_8888)

    override fun importImage(data: ByteArray, target: File, maxSize: Int): IntSize {
        // Turns photos upright by itself.
        val bitmap = decode(ImageDecoder.createSource(ByteBuffer.wrap(data))) { size ->
            val scale = minOf(1f, maxSize.toFloat() / maxOf(size.width, size.height))
            setTargetSize((size.width * scale).roundToInt().coerceAtLeast(1), (size.height * scale).roundToInt().coerceAtLeast(1))
        }
        // JPEG has no transparency, which would turn black.
        val solid = if (!bitmap.hasAlpha()) bitmap else createBitmap(bitmap.width, bitmap.height).applyCanvas {
            drawColor(Color.WHITE)
            drawBitmap(bitmap, 0f, 0f, null)
        }
        target.outputStream().use { solid.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        return IntSize(solid.width, solid.height)
    }

    override fun readImage(file: File, width: Int, height: Int): PixelImage {
        val bitmap = decode(ImageDecoder.createSource(file)) { size ->
            val scale = maxOf(width.toFloat() / size.width, height.toFloat() / size.height)
            val scaledWidth = (size.width * scale).roundToInt().coerceAtLeast(width)
            val scaledHeight = (size.height * scale).roundToInt().coerceAtLeast(height)
            setTargetSize(scaledWidth, scaledHeight)
            val left = (scaledWidth - width) / 2
            val top = (scaledHeight - height) / 2
            crop = Rect(left, top, left + width, top + height)
        }
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        return PixelImage(width, height, pixels)
    }

    private fun decode(source: ImageDecoder.Source, prepare: ImageDecoder.(Size) -> Unit): Bitmap =
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            decoder.prepare(info.size)
        }

    @Composable
    override fun imagePickers(onPicked: (PickedImage) -> Unit): List<ImagePicker> {
        val latest by rememberUpdatedState(onPicked)
        // Always the same file, because Android may end the app while the camera is open.
        val photo = remember { File(context.cacheDir, "camera/photo.jpg") }
        val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
            if (!taken) photo.delete()
            else latest(PickedImage("Photo") { photo.readBytes().also { photo.delete() } })
        }
        val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) latest(PickedImage("From this phone") { read(uri) })
        }
        return remember {
            listOf(
                ImagePicker("Take a photo", AppIcons.Camera) {
                    photo.parentFile?.mkdirs()
                    try {
                        camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.files", photo))
                    } catch (_: ActivityNotFoundException) {
                        Toast.makeText(context, "No camera app found", Toast.LENGTH_LONG).show()
                    }
                },
                ImagePicker("Choose from this phone", AppIcons.Gallery) {
                    photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
            )
        }
    }

    private fun read(uri: Uri): ByteArray = try {
        (context.contentResolver.openInputStream(uri) ?: throw IOException("Nothing to read")).use { it.readBytes() }
    } catch (e: SecurityException) {
        throw IOException("Not allowed to read this image", e)
    }

    /** Copies the image to Pictures/DroidThings, where Photos and other apps see it. */
    override suspend fun save(file: File): String = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, file.name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/DroidThings")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Could not create the photo")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("Could not write the photo")).use { out ->
                file.inputStream().use { it.copyTo(out) }
            }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        } catch (e: IOException) {
            resolver.delete(uri, null, null)
            throw e
        }
        "Saved to Pictures/DroidThings"
    }

    override suspend fun share(file: File): String? {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        choose(
            Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri(null, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            },
        )
        return null
    }

    override fun shareReport(report: String): String? {
        choose(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report))
        return null
    }

    private val clipboard by lazy { context.getSystemService(ClipboardManager::class.java) }

    override fun copyText(text: String): String? {
        clipboard.setPrimaryClip(ClipData.newPlainText("DroidThings", text))
        // Newer Android shows what was copied.
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) null else "Copied"
    }

    override fun pasteText(): String? =
        clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()

    override val shareText: (String) -> Unit = { text ->
        choose(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text))
    }

    private fun choose(send: Intent) =
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    override fun discoverServers() = discoverServers(context)

    override fun onWorkStarted() = try {
        GenerationService.start(context)
    } catch (_: IllegalStateException) {
        // Android refuses when the app was left a moment ago. The job then runs for as long as it can.
    }

    @SuppressLint("BatteryLife")
    @Composable
    override fun allowBackground(): (() -> Unit)? {
        val power = remember { context.getSystemService(PowerManager::class.java) }
        var allowed by remember { mutableStateOf(power.isIgnoringBatteryOptimizations(context.packageName)) }
        LifecycleResumeEffect(Unit) {
            allowed = power.isIgnoringBatteryOptimizations(context.packageName)
            onPauseOrDispose {}
        }
        if (allowed) return null
        return {
            val ask = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:${context.packageName}".toUri())
            try {
                context.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(context, "Turn off battery saving for DroidThings in the system settings", Toast.LENGTH_LONG).show()
            }
        }
    }

    @Composable
    override fun BackHandler(enabled: Boolean, onBack: () -> Unit) =
        androidx.activity.compose.BackHandler(enabled, onBack)
}

class PreferencesStorage(context: Context) : TextStorage {
    private val preferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    override fun read(key: String): String? = preferences.getString(key, null)

    override fun write(key: String, value: String?) = preferences.edit { if (value == null) remove(key) else putString(key, value) }
}
