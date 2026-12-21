package biz.qbsystems.droidthings

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.provider.MediaStore
import androidx.core.content.FileProvider
import biz.qbsystems.droidthings.core.GenerationConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

@Serializable
data class GalleryItem(
    val id: String,
    val createdAt: Long,
    val prompt: String,
    val negativePrompt: String,
    val modelName: String,
    val config: GenerationConfig,
    val seed: Long,
    val width: Int,
    val height: Int,
)

/** Finished images, kept in the app's private storage as a PNG and a JSON file each. */
class GalleryStore(private val context: Context) {
    private val folder = File(context.filesDir, "images").apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true }
    private val state = MutableStateFlow<List<GalleryItem>>(emptyList())
    val items = state.asStateFlow()

    fun file(item: GalleryItem) = File(folder, "${item.id}.png")

    private fun details(item: GalleryItem) = File(folder, "${item.id}.json")

    suspend fun load() = withContext(Dispatchers.IO) {
        val found = folder.listFiles { f -> f.extension == "json" }.orEmpty()
            .mapNotNull { runCatching { json.decodeFromString<GalleryItem>(it.readText()) }.getOrNull() }
            .filter { file(it).exists() }
        state.update { current -> (current + found).distinctBy { it.id }.sortedByDescending { it.createdAt } }
    }

    suspend fun add(item: GalleryItem, bitmap: Bitmap) = withContext(Dispatchers.IO) {
        file(item).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        // The details are written last, so a half written picture never shows up.
        details(item).writeText(json.encodeToString(item))
        state.update { items -> listOf(item) + items.filterNot { it.id == item.id } }
    }

    suspend fun delete(item: GalleryItem) = withContext(Dispatchers.IO) {
        details(item).delete()
        file(item).delete()
        state.update { items -> items.filterNot { it.id == item.id } }
    }

    /** Copies the image to Pictures/DroidThings, where Photos and other apps see it. */
    suspend fun saveToPhotos(item: GalleryItem) = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "${item.id}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/DroidThings")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Could not create the photo")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("Could not write the photo")).use { out ->
                file(item).inputStream().use { it.copyTo(out) }
            }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        } catch (e: IOException) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    fun shareIntent(item: GalleryItem): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file(item))
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = android.content.ClipData.newRawUri(null, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, null)
    }
}
