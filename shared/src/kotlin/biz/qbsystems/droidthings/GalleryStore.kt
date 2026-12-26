package biz.qbsystems.droidthings

import biz.qbsystems.droidthings.core.BrushStroke
import biz.qbsystems.droidthings.core.GenerationConfig
import biz.qbsystems.droidthings.core.PixelImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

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
    val source: SourceImage? = null,
    val strength: Float? = null,
    /** Milliseconds from sending the job until the image arrived. Null for images from before 0.5.0. */
    val took: Long? = null,
    /** The part of the source image that was drawn anew. Empty is all of it. */
    val mask: List<BrushStroke> = emptyList(),
)

/** Finished images, kept in a folder of the app as a PNG and a JSON file each. */
class GalleryStore(private val folder: File, private val platform: Platform) {
    init {
        folder.mkdirs()
    }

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

    suspend fun add(item: GalleryItem, image: PixelImage) = withContext(Dispatchers.IO) {
        platform.writePng(image, file(item))
        // The details are written last, so a half written picture never shows up.
        details(item).writeText(json.encodeToString(item))
        state.update { items -> listOf(item) + items.filterNot { it.id == item.id } }
    }

    suspend fun delete(item: GalleryItem) = withContext(Dispatchers.IO) {
        details(item).delete()
        file(item).delete()
        state.update { items -> items.filterNot { it.id == item.id } }
    }
}
