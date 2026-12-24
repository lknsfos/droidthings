package biz.qbsystems.droidthings

import biz.qbsystems.droidthings.core.Catalog
import biz.qbsystems.droidthings.core.GenerationConfig
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

private val pretty = Json { prettyPrint = true }

/**
 * Everything needed to make an image again, as text to copy and send. It is a Draw Things JSON
 * configuration with the prompts added. A source image can't travel along.
 */
fun settingsText(prompt: String, negativePrompt: String, config: GenerationConfig, seed: Long?): String = pretty.encodeToString(
    buildJsonObject {
        put("prompt", prompt)
        put("negativePrompt", negativePrompt)
        if (seed != null) put("seed", seed)
        for ((key, value) in config.toJson()) put(key, value)
    },
)

/** A draft made from [settingsText], and the names of what this Mac does not have. */
class ImportedSettings(val draft: Draft, val skipped: List<String>)

/**
 * Reads [settingsText] or a configuration copied from Draw Things, also with other text around it.
 * What the Mac lacks is left out. What the text does not mention stays as in [current].
 * Returns null if there are no settings in the text.
 */
fun importSettings(text: String, current: Draft, catalog: Catalog): ImportedSettings? {
    val start = text.indexOf('{')
    val end = text.lastIndexOf('}')
    if (start < 0 || end < start) return null
    val json = runCatching { Json.parseToJsonElement(text.substring(start, end + 1)) as? JsonObject }.getOrNull() ?: return null
    if (json.keys.none { it in setOf("prompt", "model", "steps", "guidanceScale", "sampler") }) return null
    fun text(key: String) = (json[key] as? JsonPrimitive)?.contentOrNull

    val skipped = mutableListOf<String>()
    // Without lists from the Mac, nothing is known to be missing.
    fun has(file: String, listed: List<String>) =
        (listed.isEmpty() && catalog.files.isEmpty()) || file in listed || file in catalog.files

    val wanted = text("model")?.takeIf { it.isNotBlank() }
    val hasModel = wanted == null || has(wanted, catalog.models.map { it.file })
    if (!hasModel) skipped += readableFile(wanted)
    val model = wanted?.takeIf { hasModel } ?: current.config.model

    val read = current.config.copy(model = model, loras = emptyList(), extras = JsonObject(emptyMap())).merge(json)
    val version = catalog.models.find { it.file == model }?.version
    val loras = read.loras.distinctBy { it.file }.filter { lora ->
        val info = catalog.loras.find { it.file == lora.file }
        // On another model than the one it was used with, a LoRA has to be made for that model.
        val fits = hasModel || info?.version == null || version == null || info.version == version
        (has(lora.file, catalog.loras.map { it.file }) && fits).also { if (!it) skipped += info?.name ?: readableFile(lora.file) }
    }
    val extras = read.extras.filter { (key, value) ->
        val file = (value as? JsonPrimitive)?.contentOrNull.orEmpty()
        val keep = key !in GenerationConfig.FILE_KEYS || file.isEmpty() || catalog.files.isEmpty() || file in catalog.files
        keep.also { if (!it) skipped += readableFile(file) }
    }
    return ImportedSettings(
        Draft(
            prompt = text("prompt") ?: current.prompt,
            negativePrompt = text("negativePrompt") ?: current.negativePrompt,
            config = read.copy(
                guidanceScale = read.guidanceScale.coerceIn(0f, 100f), shift = read.shift.coerceIn(0.01f, 100f),
                loras = loras.map { it.copy(weight = it.weight.coerceIn(-10f, 10f)) }, extras = JsonObject(extras),
            ),
            // Draw Things writes -1 for a random seed.
            seed = (json["seed"] as? JsonPrimitive)?.doubleOrNull?.toLong()?.takeIf { it in 0..0xffffffffL },
        ),
        skipped,
    )
}

/** "ink_wash_lora_f16.ckpt" becomes "ink_wash_lora_f16", for when the Mac does not tell the name. */
fun readableFile(file: String) = file.substringAfterLast('/').removeSuffix(".ckpt").removeSuffix(".safetensors")
