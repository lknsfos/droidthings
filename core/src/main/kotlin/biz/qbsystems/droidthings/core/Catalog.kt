package biz.qbsystems.droidthings.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull

/** A readable name for the architecture ids that Draw Things uses, such as "sdxl_base_v0.9". */
fun architectureName(version: String?): String = when {
    version == null -> "Unknown"
    version == "v1" -> "SD 1.5"
    version == "v2" -> "SD 2"
    version == "ssd_1b" -> "SSD-1B"
    version == "sdxl_base_v0.9" -> "SDXL"
    version == "sdxl_refiner_v0.9" -> "SDXL Refiner"
    version == "sd3" -> "SD 3"
    version == "sd3_large" -> "SD 3.5 Large"
    version == "flux1" -> "FLUX.1"
    version == "flux2" -> "FLUX.2"
    version.startsWith("flux2_") -> "FLUX.2 ${version.removePrefix("flux2_").uppercase()}"
    version.startsWith("wan_v") -> "Wan ${version.removePrefix("wan_v").replace('_', ' ').uppercase()}"
    else -> version.split('_').joinToString(" ") { part -> part.replaceFirstChar { it.uppercase() } }
}

data class ModelInfo(
    val file: String, val name: String, val version: String?, val defaultSize: Int,
    /** Follows an instruction such as "make it winter" and keeps the rest of the source image by itself. */
    val edits: Boolean = false,
)

data class LoraInfo(
    val file: String, val name: String, val version: String?, val weight: Float,
    /** Turns a plain model into one that edits. */
    val edits: Boolean = false,
    /** Words that wake the LoRA up when they are in the prompt. Often the Mac knows none. */
    val triggerWords: String = "",
    /** Set when the Mac has the file but does not know what it is. It then has to be told with every request. */
    val specification: JsonObject? = null,
)

/** What the server has on disk. Empty when "Model Browsing" is off in Draw Things. */
data class Catalog(
    val models: List<ModelInfo> = emptyList(),
    val loras: List<LoraInfo> = emptyList(),
    val files: Set<String> = emptySet(),
) {
    /** LoRAs made for the architecture of the model, and all the others. */
    fun lorasFor(model: ModelInfo?): Pair<List<LoraInfo>, List<LoraInfo>> =
        if (model?.version == null) loras to emptyList()
        else loras.partition { it.version == null || it.version == model.version }

    /** Whether this model, with these LoRAs, edits. */
    fun edits(config: GenerationConfig) = models.any { it.file == config.model && it.edits } ||
        loras.any { lora -> lora.edits && config.loras.any { it.file == lora.file } }

    /** Adds LoRAs that arrived on the Mac as a bare file. [known] says what they are, by file. */
    fun withLoras(known: Map<String, JsonObject>): Catalog {
        val added = known.filterKeys { file -> file in files && loras.none { it.file == file } }.values
            .mapNotNull { spec -> lora(spec)?.copy(specification = spec) }
        return if (added.isEmpty()) this else copy(loras = (loras + added).sortedBy { it.name.lowercase() })
    }

    companion object {
        /** Draw Things' names for the ways in which a model can look at the source image while it draws. */
        private val EDITING = setOf("editing", "kontext", "kontext_kv", "qwenimage_edit_plus", "qwenimage_edit_2511")

        internal fun parse(models: ByteArray, loras: ByteArray, files: List<String>) = Catalog(
            models = entries(models).mapNotNull { item ->
                val file = item.text("file") ?: return@mapNotNull null
                val scale = (item["default_scale"] as? JsonPrimitive)?.intOrNull ?: 16
                ModelInfo(file, item.text("name") ?: file, item.text("version"), GenerationConfig.snap(scale * 64), item.text("modifier") in EDITING)
            }.distinctBy { it.file }.sortedBy { it.name.lowercase() },
            loras = entries(loras).mapNotNull(::lora).distinctBy { it.file }.sortedBy { it.name.lowercase() },
            files = files.toSet(),
        )

        internal fun lora(item: JsonObject): LoraInfo? {
            val file = item.text("file") ?: return null
            val weight = ((item["weight"] as? JsonObject)?.get("value") as? JsonPrimitive)?.floatOrNull
            return LoraInfo(
                file, item.text("name") ?: file, item.text("version"), weight ?: 0.6f, item.text("modifier") in EDITING,
                item.text("prefix")?.trim().orEmpty(),
            )
        }

        internal fun entries(json: ByteArray): List<JsonObject> =
            if (json.isEmpty()) emptyList()
            else runCatching { LenientJson.parseToJsonElement(json.decodeToString()) as JsonArray }
                .getOrNull().orEmpty().filterIsInstance<JsonObject>()

        internal fun JsonObject.text(key: String) =
            (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    }
}
