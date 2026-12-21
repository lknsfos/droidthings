package biz.qbsystems.droidthings.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** A community configuration published by Draw Things. */
class Recommendation(val name: String, val version: String?, val negative: String?, val settings: JsonObject) {
    internal val model = text("model")
    internal val loras = (settings["loras"] as? JsonArray).orEmpty()
        .mapNotNull { ((it as? JsonObject)?.get("file") as? JsonPrimitive)?.contentOrNull }

    internal fun text(key: String) =
        (settings[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }
}

class RecommendedSettings(private val all: List<Recommendation>) {
    val isEmpty get() = all.isEmpty()

    /**
     * Finds the closest configuration for a model, as the Draw Things app does: the same file,
     * then another quantization of it, then a parent model, then the same architecture.
     * Configurations that need a LoRA the server does not have are skipped, because their
     * step count and guidance only work with it.
     */
    fun find(model: ModelInfo, files: Set<String>): Recommendation? {
        val usable = all.filter { it.loras.all(files::contains) && isStill(it) }
        val stem = stem(model.file)
        // Prefer plain configurations over ones that also switch on LoRAs.
        val ordered = usable.sortedBy { it.loras.size }
        return ordered.firstOrNull { it.model == model.file }
            ?: ordered.firstOrNull { it.model != null && stem.isNotEmpty() && stem(it.model) == stem }
            ?: ordered.filter { it.model != null && stem(it.model).isNotEmpty() && stem.startsWith(stem(it.model) + "_") }
                .maxByOrNull { stem(it.model!!).length }
            ?: ordered.firstOrNull { it.version != null && it.version == model.version }
    }

    /** ControlNet setups need an input image, which text to image does not have. */
    private fun isStill(r: Recommendation) = (r.settings["controls"] as? JsonArray).isNullOrEmpty()

    fun configFor(model: ModelInfo, files: Set<String>): GenerationConfig {
        val base = GenerationConfig(model = model.file, width = model.defaultSize, height = model.defaultSize)
        val found = find(model, files) ?: return base
        // Drop references to helper models that are not on the server.
        val settings = found.settings.filterNot { (key, value) ->
            key in HELPER_MODELS && (value as? JsonPrimitive)?.contentOrNull !in files
        }
        return base.merge(JsonObject(settings))
    }

    companion object {
        const val URL = "https://models.drawthings.ai/configs.json"
        private val HELPER_MODELS = setOf("upscaler", "refinerModel", "faceRestoration")
        private val QUANTIZATIONS = setOf("f16", "svd", "q5p", "q6p", "q8p", "i5x", "i6x", "i8x", "bf16")

        fun parse(json: String): RecommendedSettings {
            val items = LenientJson.parseToJsonElement(json) as JsonArray
            return RecommendedSettings(items.mapNotNull { element ->
                val item = element as? JsonObject ?: return@mapNotNull null
                val settings = item["configuration"] as? JsonObject ?: return@mapNotNull null
                fun text(key: String) = (item[key] as? JsonPrimitive)?.contentOrNull
                Recommendation(text("name").orEmpty(), text("version"), text("negative"), settings)
            })
        }

        internal fun stem(file: String): String =
            file.substringBeforeLast('.').split('_').dropLastWhile { it in QUANTIZATIONS }.joinToString("_")
    }
}
