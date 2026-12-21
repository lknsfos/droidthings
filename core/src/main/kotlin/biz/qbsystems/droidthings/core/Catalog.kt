package biz.qbsystems.droidthings.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull

data class ModelInfo(val file: String, val name: String, val version: String?, val defaultSize: Int)

data class LoraInfo(val file: String, val name: String, val version: String?, val weight: Float)

/** What the server has on disk. Empty when "Model Browsing" is off in Draw Things. */
data class Catalog(
    val models: List<ModelInfo> = emptyList(),
    val loras: List<LoraInfo> = emptyList(),
    val files: Set<String> = emptySet(),
) {
    fun lorasFor(model: ModelInfo?): List<LoraInfo> =
        if (model?.version == null) loras else loras.filter { it.version == null || it.version == model.version }

    companion object {
        internal fun parse(models: ByteArray, loras: ByteArray, files: List<String>) = Catalog(
            models = entries(models).mapNotNull { item ->
                val file = item.text("file") ?: return@mapNotNull null
                val scale = (item["default_scale"] as? JsonPrimitive)?.intOrNull ?: 16
                ModelInfo(file, item.text("name") ?: file, item.text("version"), GenerationConfig.snap(scale * 64))
            }.distinctBy { it.file }.sortedBy { it.name.lowercase() },
            loras = entries(loras).mapNotNull { item ->
                val file = item.text("file") ?: return@mapNotNull null
                val weight = ((item["weight"] as? JsonObject)?.get("value") as? JsonPrimitive)?.floatOrNull
                LoraInfo(file, item.text("name") ?: file, item.text("version"), weight ?: 0.6f)
            }.distinctBy { it.file }.sortedBy { it.name.lowercase() },
            files = files.toSet(),
        )

        private fun entries(json: ByteArray): List<JsonObject> =
            if (json.isEmpty()) emptyList()
            else runCatching { LenientJson.parseToJsonElement(json.decodeToString()) as JsonArray }
                .getOrNull().orEmpty().filterIsInstance<JsonObject>()

        private fun JsonObject.text(key: String) =
            (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    }
}
