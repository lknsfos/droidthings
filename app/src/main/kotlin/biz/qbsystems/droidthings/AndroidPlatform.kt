package biz.qbsystems.droidthings

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.provider.MediaStore
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.FileProvider
import androidx.core.content.edit
import biz.qbsystems.droidthings.core.ClientDevice
import biz.qbsystems.droidthings.core.PixelImage
import biz.qbsystems.droidthings.ui.AppIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

class AndroidPlatform(private val context: Context) : Platform {
    override val deviceName: String = Build.MODEL ?: "Android"
    override val deviceType = ClientDevice.PHONE
    override val device = "phone"
    override val actions = ImageActions("Save to Photos", "Share", AppIcons.Share, "Share report")

    override fun imageBitmap(image: PixelImage): ImageBitmap = bitmap(image).asImageBitmap()

    override fun writePng(image: PixelImage, file: File) {
        file.outputStream().use { bitmap(image).compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun bitmap(image: PixelImage) =
        Bitmap.createBitmap(image.argb, image.width, image.height, Bitmap.Config.ARGB_8888)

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

    private fun choose(send: Intent) =
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    override fun discoverServers() = discoverServers(context)

    override fun onWorkStarted() = GenerationService.start(context)

    @Composable
    override fun BackHandler(enabled: Boolean, onBack: () -> Unit) =
        androidx.activity.compose.BackHandler(enabled, onBack)
}

class PreferencesStorage(context: Context) : TextStorage {
    private val preferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    override fun read(key: String): String? = preferences.getString(key, null)

    override fun write(key: String, value: String?) = preferences.edit { if (value == null) remove(key) else putString(key, value) }
}
