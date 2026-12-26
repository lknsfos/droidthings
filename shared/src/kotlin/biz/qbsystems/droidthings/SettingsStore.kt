package biz.qbsystems.droidthings

import biz.qbsystems.droidthings.core.BrushStroke
import biz.qbsystems.droidthings.core.GenerationConfig
import biz.qbsystems.droidthings.core.ServerAddress
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.math.ceil

/** What is on the Create screen. */
@Serializable
data class Draft(
    val prompt: String = "",
    val negativePrompt: String = "",
    val config: GenerationConfig = GenerationConfig(),
    /** Null picks a new random seed for every image. */
    val seed: Long? = null,
    val count: Int = 1,
    /** Null draws from the prompt alone. */
    val source: SourceImage? = null,
    /** How much of the source image is replaced, from 0 to 1. Null leaves the choice to [strengthFor]. */
    val strength: Float? = null,
    /** Where the source image changes. Empty is everywhere. It is painted on the source, so it fits every size of the new image. */
    val mask: List<BrushStroke> = emptyList(),
) {
    /** Another source image needs another mask. */
    fun startingFrom(source: SourceImage?) = copy(source = source, mask = emptyList())

    val isReady: Boolean get() = config.model.isNotEmpty() && prompt.isNotBlank()

    /**
     * Editing models get the source image as a reference and start from scratch. Others paint over it.
     * A painted area is there to be replaced, and with less it would mostly stay what it was.
     */
    fun strengthFor(edits: Boolean): Float = strength ?: if (edits || mask.isNotEmpty()) 1f else 0.6f

    /** Draw Things skips the first steps when it paints over an image. */
    val steps: Int
        get() = if (source == null) config.steps
        else ceil(config.steps * strengthFor(false) - 0.001f).toInt().coerceAtLeast(1)
}

/** Text kept under a name. Null removes it. */
interface TextStorage {
    fun read(key: String): String?
    fun write(key: String, value: String?)
}

class SettingsStore(private val storage: TextStorage) {
    private val json = Json { ignoreUnknownKeys = true }

    var address: ServerAddress?
        get() = read("address")
        set(value) = write("address", value)

    var draft: Draft?
        get() = read("draft")
        set(value) = write("draft", value)

    /** Jobs that were not finished when the app was closed. */
    var queue: List<QueueItem>
        get() = read("queue") ?: emptyList()
        set(value) = write("queue", value)

    /** True while the queue is worked on, so after a crash or a lost connection it is known to be unfinished. */
    var interrupted: Boolean
        get() = read("interrupted") ?: false
        set(value) = write("interrupted", value)

    /** Set once the hint about work in the background was closed. */
    var backgroundHintClosed: Boolean
        get() = read("backgroundHintClosed") ?: false
        set(value) = write("backgroundHintClosed", value)

    var collections: List<ImageCollection>
        get() = read("collections") ?: emptyList()
        set(value) = write("collections", value)

    var galleryAsGrid: Boolean
        get() = read("galleryAsGrid") ?: false
        set(value) = write("galleryAsGrid", value)

    var blurImages: Boolean
        get() = read("blurImages") ?: false
        set(value) = write("blurImages", value)

    /** Whether the Queue shows the image that is being made. */
    var queuePreview: Boolean
        get() = read("queuePreview") ?: false
        set(value) = write("queuePreview", value)

    /** Trigger words that the person typed, by the file of the LoRA. */
    var triggerWords: Map<String, String>
        get() = read("triggerWords") ?: emptyMap()
        set(value) = write("triggerWords", value)

    /** For the files that Civitai gives only to people with an account. */
    var civitaiKey: String?
        get() = read("civitaiKey")
        set(value) = write("civitaiKey", value)

    /** What the LoRAs are that this app put on the Mac, by file. Draw Things itself lists only their files. */
    var addedLoras: Map<String, JsonObject>
        get() = read("addedLoras") ?: emptyMap()
        set(value) = write("addedLoras", value)

    /** The settings last used with each model. */
    fun modelConfig(file: String): GenerationConfig? = read("model:$file")

    fun saveModelConfig(config: GenerationConfig) = write("model:${config.model}", config)

    fun forgetModelConfig(file: String) = storage.write("model:$file", null)

    private inline fun <reified T> read(key: String): T? =
        storage.read(key)?.let { runCatching { json.decodeFromString<T>(it) }.getOrNull() }

    private inline fun <reified T : Any> write(key: String, value: T?) =
        storage.write(key, value?.let { json.encodeToString(it) })
}
