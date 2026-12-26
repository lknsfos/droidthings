package biz.qbsystems.droidthings.core

import kotlinx.serialization.json.Json
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random

/**
 * Writes LoRAs full of random numbers that have one or two of each kind of layer, named in all the ways that are in use.
 * They are always the same, so their conversion by Draw Things' own importer could be kept in resources/lora-expected.txt.
 */
internal object MadeUpLora {
    private class Item(val name: String, val type: String, val shape: List<Int>, val values: FloatArray)

    fun write(file: File, version: String) {
        val table = LayerTable.load(version)!!
        val random = Random(version.hashCode().toLong())
        val items = mutableListOf<Item>()
        val seen = HashMap<String, Int>()
        val covered = mutableSetOf<String>()

        fun numbers(shape: List<Int>, blank: (Int, Int) -> Boolean = { _, _ -> false }): FloatArray {
            val width = shape.drop(1).fold(1) { a, b -> a * b }
            return FloatArray(shape[0] * width) {
                if (blank(it / width, it % width)) 0f
                // Some are too small or too large for a normal half float.
                else (random.nextGaussian() * listOf(1e-3, 0.02, 1.0, 3e-6)[random.nextInt(4)]).toFloat()
            }
        }

        fun add(model: String, layers: Map<String, LayerTable.Target>, text: String? = null) {
            for ((key, target) in layers.toSortedMap()) {
                val count = target.to.size
                val bare = key.removePrefix("diffusion_model.")
                val kind = "$model$count${target.byInput}${key == bare}" + bare.replace(Regex("\\d+"), "#")
                if (target.to.any { "$model$it" in covered } || seen.merge(kind, 1, Int::plus)!! > 2) continue
                covered += target.to.map { model + it }
                val way = random.nextInt(6)
                val type = listOf("F32", "F16", "BF16")[random.nextInt(3)]
                // The sizes of both sides.
                val offsets = target.offsets
                val divided = when {
                    offsets != null && offsets.size > count -> offsets.last()
                    offsets != null -> offsets.last() + (offsets.last() - offsets[count - 2])
                    target.interleaved.isNotEmpty() -> target.heads * target.head * count
                    else -> 12 * count
                }
                val whole = !bare.endsWith(".weight") || (text == null && way == 5 && !target.byInput)
                val name = bare.substringBeforeLast('.')
                if (whole) {
                    // Changes of a whole tensor, as they are for biases.
                    val suffix = if (bare.endsWith(".bias")) "$name.diff_b" else if (bare.endsWith(".weight")) "$name.diff" else "$bare.diff"
                    val shape = listOf(divided) + if (bare.endsWith(".weight")) listOf(6) else emptyList()
                    if (text == null) items += Item("diffusion_model.$suffix", type, shape, numbers(shape))
                    continue
                }
                val separate = count > 1 && random.nextInt(3) == 0
                val rank = if (count > 1 && (separate || random.nextBoolean())) 2 * count else 1 + random.nextInt(4)
                val deep = model.startsWith("unet") && count == 1 && random.nextInt(3) == 0
                val up = listOf(if (target.byInput) 10 else divided, rank) + if (deep) listOf(1, 1) else emptyList()
                val down = listOf(rank, if (target.byInput) divided else 10) + if (deep) listOf(3, 3) else emptyList()
                fun part(at: Int, size: Int, bounds: List<Int>?) =
                    if (bounds == null) (at / (size / count)).coerceAtMost(count - 1) else (0 until count).last { bounds[it] <= at }
                // Where one LoRA was made from several, there are zeros between them.
                val upBlank = { row: Int, column: Int -> separate && !target.byInput && part(row, divided, offsets) != column / (rank / count) }
                val downBlank = { row: Int, column: Int -> separate && target.byInput && part(column, divided, offsets) != row / (rank / count) }
                val flat = name.replace('.', '_')
                val (upName, downName, alphaName) = when {
                    text != null -> "${text}_$flat".let { Triple("$it.lora_up.weight", "$it.lora_down.weight", "$it.alpha") }
                    way == 0 && model != "llm_adapter" -> "lora_unet_$flat".let { Triple("$it.lora_up.weight", "$it.lora_down.weight", "$it.alpha") }
                    way == 1 -> "transformer.$name".let { Triple("$it.lora.up.weight", "$it.lora.down.weight", "$it.alpha") }
                    way == 2 -> "base_model.model.$name".let { Triple("$it.lora_B.default.weight", "$it.lora_A.default.weight", "$it.alpha") }
                    way == 3 -> "transformer.$name".let { Triple("$it.lora_up.weight", "$it.lora_down.weight", "$it.alpha") }
                    else -> "diffusion_model.$name".let { Triple("$it.lora_B.weight", "$it.lora_A.weight", "$it.alpha") }
                }
                items += Item(upName, type, up, numbers(up, upBlank))
                items += Item(downName, type, down, numbers(down, downBlank))
                if (random.nextBoolean()) items += Item(alphaName, "F32", emptyList(), floatArrayOf(if (random.nextBoolean()) rank.toFloat() else 1.5f))
                if (deep && "lora_up" in upName) items += listOf(rank, rank, 3, 3).let { Item(upName.replace("lora_up", "lora_mid"), type, it, numbers(it)) }
            }
        }
        val unet = version == "v1" || version.startsWith("sdxl")
        add(if (unet) "unet" else "dit", table.main)
        add(if (unet) "unet_fixed" else "dit", table.fixed)
        for (other in table.others) add(other.model, other.layers.filterKeys { "diffusion_model.$it" !in table.main && "diffusion_model.$it" !in table.fixed })
        add("text1", table.text1, if (table.text2.isEmpty()) "lora_te" else "lora_te1")
        add("text2", table.text2, "lora_te2")
        save(file, items)
    }

    private fun save(file: File, items: List<Item>) {
        var at = 0L
        val header = items.joinToString(",", "{\"__metadata__\":{\"format\":\"pt\"},", "}") { item ->
            val from = at
            at += item.values.size * if (item.type == "F32") 4L else 2L
            "${Json.encodeToString(item.name)}:{\"dtype\":\"${item.type}\",\"shape\":[${item.shape.joinToString(",")}],\"data_offsets\":[$from,$at]}"
        }.encodeToByteArray()
        file.outputStream().buffered().use { output ->
            output.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(header.size.toLong()).array())
            output.write(header)
            for (item in items) {
                val bytes = ByteBuffer.allocate(item.values.size * if (item.type == "F32") 4 else 2).order(ByteOrder.LITTLE_ENDIAN)
                for (value in item.values) when (item.type) {
                    "F32" -> bytes.putFloat(value)
                    "F16" -> bytes.putShort(SafeTensors.toHalf(value))
                    else -> bytes.putShort((value.toRawBits() ushr 16).toShort())
                }
                output.write(bytes.array())
            }
        }
    }
}
