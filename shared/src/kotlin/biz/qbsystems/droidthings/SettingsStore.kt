package biz.qbsystems.droidthings

import biz.qbsystems.droidthings.core.GenerationConfig
import biz.qbsystems.droidthings.core.ServerAddress
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What is on the Create screen. */
@Serializable
data class Draft(
    val prompt: String = "",
    val negativePrompt: String = "",
    val config: GenerationConfig = GenerationConfig(),
    /** Null picks a new random seed for every image. */
    val seed: Long? = null,
    val count: Int = 1,
) {
    val isReady: Boolean get() = config.model.isNotEmpty() && prompt.isNotBlank()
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

    var galleryAsGrid: Boolean
        get() = read("galleryAsGrid") ?: false
        set(value) = write("galleryAsGrid", value)

    /** The settings last used with each model. */
    fun modelConfig(file: String): GenerationConfig? = read("model:$file")

    fun saveModelConfig(config: GenerationConfig) = write("model:${config.model}", config)

    fun forgetModelConfig(file: String) = storage.write("model:$file", null)

    private inline fun <reified T> read(key: String): T? =
        storage.read(key)?.let { runCatching { json.decodeFromString<T>(it) }.getOrNull() }

    private inline fun <reified T : Any> write(key: String, value: T?) =
        storage.write(key, value?.let { json.encodeToString(it) })
}
