package biz.qbsystems.droidthings

import android.content.Context
import androidx.core.content.edit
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
)

class SettingsStore(context: Context) {
    private val preferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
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

    fun forgetModelConfig(file: String) = preferences.edit { remove("model:$file") }

    private inline fun <reified T> read(key: String): T? =
        preferences.getString(key, null)?.let { runCatching { json.decodeFromString<T>(it) }.getOrNull() }

    private inline fun <reified T : Any> write(key: String, value: T?) =
        preferences.edit { if (value == null) remove(key) else putString(key, json.encodeToString(value)) }
}
