package biz.qbsystems.droidthings.core

import com.google.flatbuffers.FlatBufferBuilder
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Samplers, in the order of the SamplerType enum on the server. */
enum class Sampler(val label: String) {
    DPMPP_2M_KARRAS("DPM++ 2M Karras"),
    EULER_A("Euler Ancestral"),
    DDIM("DDIM"),
    PLMS("PLMS"),
    DPMPP_SDE_KARRAS("DPM++ SDE Karras"),
    UNIPC("UniPC"),
    LCM("LCM"),
    EULER_A_SUBSTEP("Euler A Substep"),
    DPMPP_SDE_SUBSTEP("DPM++ SDE Substep"),
    TCD("TCD"),
    EULER_A_TRAILING("Euler A Trailing"),
    DPMPP_SDE_TRAILING("DPM++ SDE Trailing"),
    DPMPP_2M_AYS("DPM++ 2M AYS"),
    EULER_A_AYS("Euler A AYS"),
    DPMPP_SDE_AYS("DPM++ SDE AYS"),
    DPMPP_2M_TRAILING("DPM++ 2M Trailing"),
    DDIM_TRAILING("DDIM Trailing"),
    UNIPC_TRAILING("UniPC Trailing"),
    UNIPC_AYS("UniPC AYS"),
    TCD_TRAILING("TCD Trailing");

    companion object {
        fun of(id: Int) = entries.getOrElse(id) { UNIPC_TRAILING }
    }
}

@Serializable
data class LoraSetting(val file: String, val weight: Float = 0.6f, val mode: String = "all")

/** The settings of one request, apart from the prompt and the source image. */
@Serializable
data class GenerationConfig(
    val model: String = "",
    val width: Int = 1024,
    val height: Int = 1024,
    val steps: Int = 20,
    val guidanceScale: Float = 4.5f,
    val sampler: Int = Sampler.UNIPC_AYS.ordinal,
    val shift: Float = 1f,
    val loras: List<LoraSetting> = emptyList(),
    /**
     * Settings the app does not show, under the names of Draw Things' own JSON configurations
     * (for example "clipSkip"). They come from the recommended configuration of the model.
     */
    val extras: JsonObject = JsonObject(emptyMap()),
) {
    /** Merges a Draw Things JSON configuration into this one. The model is kept. */
    fun merge(settings: JsonObject): GenerationConfig {
        fun number(key: String) = (settings[key] as? JsonPrimitive)?.doubleOrNull
        return copy(
            width = snap(number("width")?.toInt() ?: width),
            height = snap(number("height")?.toInt() ?: height),
            steps = (number("steps")?.toInt() ?: steps).coerceIn(1, 150),
            guidanceScale = number("guidanceScale")?.toFloat() ?: guidanceScale,
            sampler = (number("sampler")?.toInt() ?: sampler).takeIf { it in Sampler.entries.indices } ?: sampler,
            shift = number("shift")?.toFloat() ?: shift,
            loras = (settings["loras"] as? JsonArray)?.mapNotNull(::parseLora) ?: loras,
            extras = JsonObject(extras + settings.filterKeys { it in EXTRA_KEYS }),
        )
    }

    /** Puts the original pixels back around a painted area. */
    internal fun keepingTheRest() = copy(extras = JsonObject(extras + ("preserveOriginalAfterInpaint" to JsonPrimitive(true))))

    /** The same settings as a Draw Things JSON configuration, which [merge] reads back. */
    fun toJson(): JsonObject = buildJsonObject {
        put("model", model)
        put("width", width)
        put("height", height)
        put("steps", steps)
        put("guidanceScale", guidanceScale)
        put("sampler", sampler)
        put("shift", shift)
        putJsonArray("loras") {
            for (lora in loras) addJsonObject {
                put("file", lora.file)
                put("weight", lora.weight)
                put("mode", lora.mode)
            }
        }
        for ((key, value) in extras) put(key, value)
    }

    /**
     * The FlatBuffer that Draw Things expects in ImageGenerationRequest.configuration.
     * [strength] says how much of a source image is replaced, from 0 to 1.
     */
    fun toFlatBuffer(seed: Long, strength: Float = 1f): ByteArray {
        val values = HashMap<String, JsonElement>(APP_DEFAULTS)
        values.putAll(extras)
        values["width"] = JsonPrimitive(width)
        values["height"] = JsonPrimitive(height)
        values["steps"] = JsonPrimitive(steps)
        values["guidanceScale"] = JsonPrimitive(guidanceScale)
        values["sampler"] = JsonPrimitive(sampler)
        values["shift"] = JsonPrimitive(shift)
        values["seed"] = JsonPrimitive(seed and 0xffffffffL)
        values["model"] = JsonPrimitive(model)
        values["strength"] = JsonPrimitive(strength)
        values["batchCount"] = JsonPrimitive(1)
        values["batchSize"] = JsonPrimitive(1)
        // This app makes still images, so video models are asked for a single frame.
        values["numFrames"] = JsonPrimitive(1)
        val causal = (values["causalInference"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
        if (causal <= 0) {
            values.remove("causalInference")
            values.remove("causalInferencePad")
        } else {
            values["causalInferenceEnabled"] = JsonPrimitive(true)
        }

        val builder = FlatBufferBuilder(1024)
        val strings = FIELDS.filter { it.type == Type.STRING }.mapNotNull { field ->
            (values[field.key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }
                ?.let { field.slot to builder.createString(it) }
        }
        val loraOffsets = loras.map { lora ->
            val file = builder.createString(lora.file)
            builder.startTable(3)
            builder.addOffset(0, file, 0)
            builder.addFloat(1, lora.weight, 0.6f.toDouble())
            builder.addByte(2, LORA_MODES.indexOf(lora.mode.lowercase()).coerceAtLeast(0).toByte(), 0)
            builder.endTable()
        }.toIntArray()
        builder.startVector(4, loraOffsets.size, 4)
        for (i in loraOffsets.indices.reversed()) builder.addOffset(loraOffsets[i])
        val loraVector = builder.endVector()

        builder.startTable(SLOT_COUNT)
        builder.forceDefaults(true)
        for ((slot, offset) in strings) builder.addOffset(slot, offset, 0)
        builder.addOffset(LORAS_SLOT, loraVector, 0)
        for (field in FIELDS) {
            val value = values[field.key] as? JsonPrimitive ?: continue
            if (value is JsonNull) continue
            val number = value.doubleOrNull
            when (field.type) {
                Type.STRING -> Unit
                Type.BOOL -> value.booleanOrNull?.let { builder.addBoolean(field.slot, it, false) }
                Type.FLOAT -> number?.let { builder.addFloat(field.slot, it.toFloat(), 0.0) }
                Type.INT -> number?.let { builder.addInt(field.slot, it.toLong().toInt(), 0) }
                Type.BYTE -> number?.let { builder.addByte(field.slot, it.toInt().toByte(), 0) }
                Type.PIXELS -> number?.let { builder.addShort(field.slot, (it.toInt() / 64).toShort(), 0) }
                Type.COMPRESSION ->
                    builder.addByte(field.slot, COMPRESSION.indexOf(value.content.lowercase()).coerceAtLeast(0).toByte(), 0)
                Type.CALIBRATION -> builder.addByte(field.slot, if (value.content.lowercase() == "lab") 1 else 0, 0)
            }
        }
        builder.finish(builder.endTable())
        return builder.sizedByteArray()
    }

    private enum class Type { INT, BYTE, BOOL, FLOAT, STRING, PIXELS, COMPRESSION, CALIBRATION }

    private class Field(val key: String, val slot: Int, val type: Type)

    companion object {
        fun snap(pixels: Int) = (Math.round(pixels / 64f) * 64).coerceIn(MIN_SIZE, MAX_SIZE)

        const val MIN_SIZE = 256
        const val MAX_SIZE = 2048

        /** Settings that name another file on the server. */
        val FILE_KEYS = setOf("refinerModel", "upscaler", "faceRestoration")

        private const val LORAS_SLOT = 20
        private const val SLOT_COUNT = 97
        private val LORA_MODES = listOf("all", "base", "refiner")
        private val COMPRESSION = listOf("disabled", "h264", "h265", "jpeg")

        /** JSON name, field number in config.fbs, and type. */
        private val FIELDS = listOf(
            Field("width", 1, Type.PIXELS),
            Field("height", 2, Type.PIXELS),
            Field("seed", 3, Type.INT),
            Field("steps", 4, Type.INT),
            Field("guidanceScale", 5, Type.FLOAT),
            Field("strength", 6, Type.FLOAT),
            Field("model", 7, Type.STRING),
            Field("sampler", 8, Type.BYTE),
            Field("batchCount", 9, Type.INT),
            Field("batchSize", 10, Type.INT),
            Field("hiresFix", 11, Type.BOOL),
            Field("hiresFixWidth", 12, Type.PIXELS),
            Field("hiresFixHeight", 13, Type.PIXELS),
            Field("hiresFixStrength", 14, Type.FLOAT),
            Field("upscaler", 15, Type.STRING),
            Field("imageGuidanceScale", 16, Type.FLOAT),
            Field("seedMode", 17, Type.BYTE),
            Field("clipSkip", 18, Type.INT),
            Field("maskBlur", 21, Type.FLOAT),
            Field("faceRestoration", 22, Type.STRING),
            Field("clipWeight", 25, Type.FLOAT),
            Field("negativePromptForImagePrior", 26, Type.BOOL),
            Field("imagePriorSteps", 27, Type.INT),
            Field("refinerModel", 28, Type.STRING),
            Field("originalImageHeight", 29, Type.INT),
            Field("originalImageWidth", 30, Type.INT),
            Field("cropTop", 31, Type.INT),
            Field("cropLeft", 32, Type.INT),
            Field("targetImageHeight", 33, Type.INT),
            Field("targetImageWidth", 34, Type.INT),
            Field("aestheticScore", 35, Type.FLOAT),
            Field("negativeAestheticScore", 36, Type.FLOAT),
            Field("zeroNegativePrompt", 37, Type.BOOL),
            Field("refinerStart", 38, Type.FLOAT),
            Field("negativeOriginalImageHeight", 39, Type.INT),
            Field("negativeOriginalImageWidth", 40, Type.INT),
            Field("numFrames", 46, Type.INT),
            Field("maskBlurOutset", 47, Type.INT),
            Field("sharpness", 48, Type.FLOAT),
            Field("shift", 49, Type.FLOAT),
            Field("stage2Steps", 50, Type.INT),
            Field("stage2Guidance", 51, Type.FLOAT),
            Field("stage2Shift", 52, Type.FLOAT),
            Field("tiledDecoding", 53, Type.BOOL),
            Field("decodingTileWidth", 54, Type.PIXELS),
            Field("decodingTileHeight", 55, Type.PIXELS),
            Field("decodingTileOverlap", 56, Type.PIXELS),
            Field("stochasticSamplingGamma", 57, Type.FLOAT),
            Field("preserveOriginalAfterInpaint", 58, Type.BOOL),
            Field("tiledDiffusion", 59, Type.BOOL),
            Field("diffusionTileWidth", 60, Type.PIXELS),
            Field("diffusionTileHeight", 61, Type.PIXELS),
            Field("diffusionTileOverlap", 62, Type.PIXELS),
            Field("upscalerScaleFactor", 63, Type.BYTE),
            Field("t5TextEncoder", 64, Type.BOOL),
            Field("separateClipL", 65, Type.BOOL),
            Field("clipLText", 66, Type.STRING),
            Field("separateOpenClipG", 67, Type.BOOL),
            Field("openClipGText", 68, Type.STRING),
            Field("speedUpWithGuidanceEmbed", 69, Type.BOOL),
            Field("guidanceEmbed", 70, Type.FLOAT),
            Field("resolutionDependentShift", 71, Type.BOOL),
            Field("teaCacheStart", 72, Type.INT),
            Field("teaCacheEnd", 73, Type.INT),
            Field("teaCacheThreshold", 74, Type.FLOAT),
            Field("teaCache", 75, Type.BOOL),
            Field("separateT5", 76, Type.BOOL),
            Field("t5Text", 77, Type.STRING),
            Field("teaCacheMaxSkipSteps", 78, Type.INT),
            Field("causalInferenceEnabled", 79, Type.BOOL),
            Field("causalInference", 80, Type.INT),
            Field("causalInferencePad", 81, Type.INT),
            Field("cfgZeroStar", 82, Type.BOOL),
            Field("cfgZeroInitSteps", 83, Type.INT),
            Field("compressionArtifacts", 84, Type.COMPRESSION),
            Field("compressionArtifactsQuality", 85, Type.FLOAT),
            Field("colorCalibration", 86, Type.CALIBRATION),
            Field("expandPromptToJson", 87, Type.BOOL),
            Field("usesSolAttention", 89, Type.BOOL),
            Field("solAttentionStart", 90, Type.INT),
            Field("solAttentionTau", 91, Type.FLOAT),
        )

        private val SHOWN_KEYS = setOf(
            "model", "width", "height", "steps", "guidanceScale", "sampler", "shift", "seed",
            "strength", "batchCount", "batchSize", "numFrames", "causalInferenceEnabled",
        )
        private val EXTRA_KEYS = FIELDS.map { it.key }.toSet() - SHOWN_KEYS

        /** Values that Draw Things starts from where they differ from the schema's defaults. */
        private val APP_DEFAULTS: Map<String, JsonElement> = mapOf(
            "hiresFixWidth" to JsonPrimitive(448),
            "hiresFixHeight" to JsonPrimitive(448),
            "seedMode" to JsonPrimitive(2),
            "maskBlur" to JsonPrimitive(1.5),
            "refinerStart" to JsonPrimitive(0.85),
        )

        private fun parseLora(element: JsonElement): LoraSetting? {
            val item = element as? JsonObject ?: return null
            val file = (item["file"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() } ?: return null
            return LoraSetting(
                file = file,
                weight = (item["weight"] as? JsonPrimitive)?.doubleOrNull?.toFloat() ?: 0.6f,
                mode = (item["mode"] as? JsonPrimitive)?.contentOrNull ?: "all",
            )
        }
    }
}

internal val LenientJson = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }
