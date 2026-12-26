package biz.qbsystems.droidthings.core

import java.io.File
import kotlin.math.abs

/** Why a file can't be converted. */
class LoraFormatException(val reason: Reason, cause: Throwable? = null) : Exception(reason.name, cause) {
    enum class Reason {
        /** Something else than two small matrices for each layer. */
        OTHER_KIND,

        /** Its layers are not those of the model that it should be for. */
        OTHER_MODEL,

        /** Damaged, or built in a way that nobody has seen before. */
        BROKEN,
    }
}

/**
 * Converts LoRAs from .safetensors to the format of Draw Things. This follows LoRAImporter.swift of
 * draw-things-community step by step, so that both give the same file.
 */
object LoraConverter {
    /** Civitai has one name for both sizes of Anima, which have 28 and 40 blocks. */
    fun animaVersion(source: File): String = SafeTensors(source).use { file ->
        val blocks = Regex("(?<!llm_adapter[._])blocks[._](\\d{1,3})[._]")
        val last = file.entries.keys.maxOfOrNull { blocks.find(it)?.groupValues?.get(1)?.toInt() ?: 0 } ?: 0
        if (last >= 28) "cosmos2.5_2.9b" else "cosmos2.5_2b"
    }

    /**
     * Writes the [target] for a model of this [version], in Draw Things' words. [onProgress] is called with numbers
     * from 0 to 1, and may throw to stop.
     */
    fun convert(source: File, target: File, version: String, onProgress: (Float) -> Unit = {}) {
        val table = requireNotNull(LayerTable.load(version)) { "No table for $version" }
        SafeTensors(source).use { file ->
            if (file.entries.keys.any { name -> OTHER_KINDS.any { it in name } }) throw LoraFormatException(LoraFormatException.Reason.OTHER_KIND)
            val work = try {
                Work(file, table, version).apply { plan() }
            } catch (e: IllegalArgumentException) {
                throw LoraFormatException(LoraFormatException.Reason.BROKEN, e)
            }
            // Text encoders of newer models are often there too, and Draw Things leaves them out. But most should fit.
            if (work.steps.isEmpty() || work.matched * 2 < work.pairs) throw LoraFormatException(LoraFormatException.Reason.OTHER_MODEL)
            TensorFile(target).use { output ->
                try {
                    work.write(output, onProgress)
                } catch (e: IllegalArgumentException) {
                    throw LoraFormatException(LoraFormatException.Reason.BROKEN, e)
                }
                output.finish()
            }
        }
    }

    private val OTHER_KINDS = listOf("hada_", "lokr_", "dora_scale", "oft_blocks", "oft_diag", "glora_", ".a1.weight", ".b1.weight", "boft_", "vera_")

    private enum class Half { UP, DOWN }

    private class Step(
        val entry: SafeTensors.Entry, val alpha: SafeTensors.Entry?, val target: LayerTable.Target, val half: Half,
        val diagonalUp: Boolean, val diagonalDown: Boolean, val name: (String) -> String,
    ) {
        /** Text encoders and the middle of three matrices are taken over as they are. */
        var plain = false
    }

    private class Work(private val file: SafeTensors, private val table: LayerTable, private val version: String) {
        private val states = normalized(file.entries)
        private val keys = states.keys.sorted()
        private val main = withShortNames(table.main)
        private val fixed = withShortNames(table.fixed)
        private val others = table.others.map { it.model to withShortNames(it.layers) }
        private val text1 = withShortTextNames(table.text1)
        private val text2 = withShortTextNames(table.text2)
        private val swapText = version == "sdxl_base_v0.9" && textEncodersAreSwapped()
        private val model = if (version == "v1" || version == "sdxl_base_v0.9") "unet" else "dit"
        private val fixedModel = if (model == "unet") "unet_fixed" else model

        val steps = mutableListOf<Step>()

        /** How many pairs of matrices the file has for the model itself, and how many of them have a place. */
        var pairs = 0
            private set
        var matched = 0
            private set

        private inner class Place(val key: String, val target: LayerTable.Target, val model: String, val isMain: Boolean)

        private fun place(keys: List<String>): Place? {
            find(main, keys)?.let { (key, target) -> return Place(key, target, model, true) }
            find(fixed, keys)?.let { (key, target) -> return Place(key, target, fixedModel, false) }
            for ((name, layers) in others) find(layers, keys)?.let { (key, target) -> return Place(key, target, name, false) }
            return null
        }

        fun plan() {
            val diagonalUps = mutableSetOf<String>()
            val redefined = mutableListOf<Triple<String, String, LayerTable.Target>>()
            var used = mutableSetOf<String>()
            val upSources = mutableSetOf<SafeTensors.Entry>()
            val matchedSources = mutableSetOf<SafeTensors.Entry>()
            for (key in keys) {
                val parts = key.split("_")
                if (key.endsWith("lora_up.weight") && !key.startsWith("lora_te")) upSources += states.getValue(key)
                if (parts.size <= 2 || !key.endsWith("up.weight")) continue
                val names = upNames(parts)
                val entry = states.getValue(key)
                val place = place(names)
                if (place != null) {
                    matchedSources += entry
                    if (place.isMain && !used.add(place.key)) continue
                    val diagonal = place.target.to.size > 1 && !place.target.byInput && isDiagonal(file.halves(entry), place.target)
                    if (diagonal) diagonalUps += place.key
                    steps += Step(entry, alpha(key, "lora_up.weight"), place.target, Half.UP, diagonal, false) { "__${place.model}__[$it]__up__" }
                } else text(parts, names)?.let { (target, prefix) ->
                    steps += Step(entry, alpha(key, "lora_up.weight"), target, Half.UP, false, false) { "$prefix[$it]__up__" }.apply { plain = true }
                }
            }
            pairs = upSources.size
            matched = matchedSources.size

            used = mutableSetOf()
            for (key in keys) {
                val parts = key.split("_")
                if (parts.size <= 2) continue
                val isDown = key.endsWith("down.weight")
                val isMiddle = key.endsWith("mid.weight")
                val isWhole = key.endsWith(".diff") || key.endsWith(".diff_b")
                if (!isDown && !isMiddle && !isWhole) continue
                val names = downNames(parts)
                val entry = states.getValue(key)
                val place = place(names)
                if (place != null) {
                    val target = place.target
                    if (isDown) {
                        if (place.isMain && !used.add(place.key)) continue
                        val diagonal = target.to.size > 1 && target.byInput && isDiagonal(file.halves(entry), target)
                        if (diagonal) redefined += Triple(key.dropLast("lora_down.weight".length), place.model, target)
                        steps += Step(entry, null, target, Half.DOWN, place.key in diagonalUps, diagonal) { "__${place.model}__[$it]__down__" }
                    } else if (isMiddle) {
                        steps += Step(entry, null, target, Half.DOWN, false, false) { "__${place.model}__[$it]__mid__" }.apply { plain = true }
                    } else steps += Step(entry, null, target, Half.UP, false, false) { "__${place.model}__[$it]" }
                } else text(parts, names)?.let { (target, prefix) ->
                    val suffix = if (isDown) "__down__" else if (isWhole) "" else return@let
                    steps += Step(entry, null, target, Half.DOWN, false, false) { "$prefix[$it]$suffix" }.apply { plain = true }
                }
            }
            for ((base, name, target) in redefined) {
                val key = base + "lora_up.weight"
                val entry = states[key] ?: continue
                steps += Step(entry, alpha(key, "lora_up.weight"), target, Half.UP, false, true) { "__${name}__[$it]__up__" }
            }
        }

        private fun alpha(key: String, suffix: String) = states[key.dropLast(suffix.length) + "alpha"]

        private fun text(parts: List<String>, names: List<String>): Pair<LayerTable.Target, String>? {
            val second = (parts[1] == "te2") != swapText
            val target = find(if (second) text2 else text1, names)?.second ?: return null
            // Only the first of them is written.
            return LayerTable.Target(target.to.take(1)) to if (second) "__te2__text_model__" else "__text_model__"
        }

        fun write(output: TensorFile, onProgress: (Float) -> Unit) {
            // A later one replaces an earlier one.
            val owners = HashMap<String, Int>()
            steps.forEachIndexed { index, step -> for (name in step.target.to) owners[step.name(name)] = index }
            val total = steps.sumOf { it.entry.bytes }.coerceAtLeast(1)
            var done = 0L
            steps.forEachIndexed { index, step ->
                if (step.target.to.any { owners[step.name(it)] == index }) {
                    var tensor = file.halves(step.entry)
                    step.alpha?.let { alpha ->
                        require(tensor.shape.size > 1)
                        val rank = tensor.shape[1].toFloat()
                        val strength = file.number(alpha)
                        val factor = strength / rank
                        if (abs(strength - rank) > 1e-5f) tensor = tensor.map { it * factor }
                    }
                    val parts = if (step.plain) step.target.to.map { it to tensor } else divide(tensor, step)
                    for ((name, part) in parts) step.name(name).let { if (owners[it] == index) output.write(it, part) }
                }
                done += step.entry.bytes
                onProgress(done.toFloat() / total)
            }
        }

        /** Looks at the first of two text encoders. Some files have them the other way round. */
        private fun textEncodersAreSwapped(): Boolean {
            fun width(name: String) = states.entries
                .firstOrNull { it.key.endsWith("encoder_layers_0_self_attn_k_proj.lora_down.weight") && name in it.key }?.value?.shape?.last()
            val first = width("_te1_")
            val second = width("_te2_")
            return when {
                first != null && second != null -> second != WIDE && first == WIDE
                second != null -> second == NARROW
                first != null -> first == WIDE
                else -> width("_te_") == WIDE
            }
        }
    }

    private const val WIDE = 1280
    private const val NARROW = 768

    /** Adds the names that the rest of this works with, `some_layer.lora_up.weight`, for all the ways to say the same. */
    private fun normalized(entries: Map<String, SafeTensors.Entry>): Map<String, SafeTensors.Entry> {
        val states = LinkedHashMap(entries)
        fun add(key: String, layer: String, up: Boolean, suffix: String, alpha: String = ".alpha") {
            if (up) states[key.dropLast(suffix.length) + alpha]?.let { states["$layer.alpha"] = it }
            states[layer + if (up) ".lora_up.weight" else ".lora_down.weight"] = states.getValue(key)
        }

        fun List<String>.withoutBase(): List<String> {
            val parts = toMutableList()
            if (parts[1] == "base_model") parts.removeAt(1)
            if (parts[0] == "base_model") parts.removeAt(0)
            return parts
        }

        fun each(up: String, down: String, action: (String, Boolean, String) -> Unit) {
            for (key in entries.keys) if (key.endsWith(up)) action(key, true, up) else if (key.endsWith(down)) action(key, false, down)
        }
        each(".lora_B.weight", ".lora_A.weight") { key, up, suffix ->
            val parts = key.split(".")
            if (parts.size >= 3) add(key, parts.withoutBase().dropLast(2).joinToString("_"), up, suffix)
        }
        each(".lora.up.weight", ".lora.down.weight") { key, up, suffix ->
            val parts = key.split(".")
            if (parts.size >= 4) add(key, parts.withoutBase().dropLast(3).joinToString("_"), up, suffix)
        }
        each(".lora_up.weight", ".lora_down.weight") { key, up, suffix ->
            val parts = key.split(".")
            if (parts.size >= 4) add(key, (if (parts[0] == "transformer") parts.drop(1) else parts).dropLast(2).joinToString("_"), up, suffix)
        }
        each("::lora::0", "::lora::1") { key, up, suffix ->
            val parts = key.split(".")
            if (parts.size > 2) add(key, parts.dropLast(1).joinToString("_"), up, suffix, "::alpha")
        }
        for (key in entries.keys) if (key.endsWith("::diff::0")) {
            val parts = key.split(".")
            if (parts.size > 2) states[(parts.dropLast(1).joinToString("_") + "." + parts.last()).dropLast(9) + ".diff"] = states.getValue(key)
        }
        each(".lora_B.default.weight", ".lora_A.default.weight") { key, up, suffix ->
            val parts = key.split(".")
            if (parts.size >= 3) add(key, parts.withoutBase().dropLast(3).joinToString("_"), up, suffix)
        }
        for (key in entries.keys) if (key.startsWith("lora_unet__")) states[key.drop(11)] = states.getValue(key)
        return states
    }

    /** Adds `blocks_0_attn.weight` for `diffusion_model.blocks.0.attn.weight`. */
    private fun withShortNames(layers: Map<String, LayerTable.Target>) = HashMap(layers).apply {
        for ((key, target) in layers) {
            val parts = key.split(".")
            fun short(from: Int) {
                this[parts.subList(from, parts.size - 1).joinToString("_") + "." + parts.last()] = target
            }
            when {
                parts[0] == "model" -> {
                    if (parts.size > 3) short(2)
                    if (parts.size > 2) short(1)
                }
                parts[0] == "diffusion_model" -> if (parts.size > 2) short(1)
                parts.size > 1 -> short(0)
            }
        }
    }

    private fun withShortTextNames(layers: Map<String, LayerTable.Target>) = HashMap(layers).apply {
        for ((key, target) in layers) {
            val parts = key.split(".")
            for (from in 0..2) if (parts.size - 1 > from) this[parts.subList(from, parts.size - 1).joinToString("_") + "." + parts.last()] = target
        }
    }

    /** The name as it is, and without one or two words like "lora_unet" at the beginning. */
    private fun upNames(parts: List<String>): List<String> = (0..2).mapNotNull { from ->
        val words = parts.drop(from).joinToString("_").split(".")
        if (words.size < 2) null else words.dropLast(if (words.size > 2) 2 else 1).joinToString(".") + ".weight"
    }

    private fun downNames(parts: List<String>): List<String> = (0..2).flatMap { from ->
        val words = parts.drop(from).joinToString("_").split(".")
        if (words.size < 2) return@flatMap emptyList()
        val name = words.dropLast(if (words.size > 2) 2 else 1).joinToString(".")
        if (words.size > 2 && (words.last() == "diff" || words.last() == "diff_b")) {
            val whole = name + "." + words[words.size - 2]
            listOf(whole, whole + if (words.last() == "diff_b") ".bias" else ".weight")
        } else listOf("$name.weight")
    }

    private fun find(layers: Map<String, LayerTable.Target>, keys: List<String>): Pair<String, LayerTable.Target>? {
        for (key in keys) {
            layers[key]?.let { return key to it }
            val parts = key.split(".")
            fun short(from: Int): Pair<String, LayerTable.Target>? {
                val name = parts.drop(from).joinToString(".")
                return layers[name]?.let { name to it }
            }
            if (parts[0] == "model") {
                if (parts.size > 3 && parts[1] == "diffusion_model") short(2)?.let { return it }
                if (parts.size > 2) short(1)?.let { return it }
            } else if (parts[0] == "diffusion_model" && parts.size > 2) short(1)?.let { return it }
        }
        return null
    }

    /** Where each part begins and ends along a side of this [size]. */
    private fun LayerTable.Target.bounds(size: Int): List<IntRange> {
        val each = size / to.size
        return to.indices.map { i ->
            val from = offsets?.get(i) ?: (i * each)
            val end = if (offsets == null) (i + 1) * each else offsets.getOrNull(i + 1) ?: size
            require(from in 0..end && end <= size)
            from until end
        }
    }

    private fun evenly(size: Int, count: Int) = List(count) { it * (size / count) until (it + 1) * (size / count) }

    /**
     * Whether several LoRAs, one for each part, were put together into one. Then all numbers are 0 that would connect
     * one part with another.
     */
    private fun isDiagonal(tensor: HalfTensor, target: LayerTable.Target): Boolean {
        val shape = tensor.shape
        val count = target.to.size
        if (shape.size != 2 || shape[1] % count != 0) return false
        // Unlike elsewhere, the last part takes what is left over.
        fun parts(size: Int) = target.bounds(size).let { if (target.offsets == null) it.dropLast(1) + listOf(it.last().first until size) else it }
        val rows = if (target.byInput) evenly(shape[0], count) else parts(shape[0])
        val columns = if (target.byInput) parts(shape[1]) else evenly(shape[1], count)
        for (i in 0 until count) for (j in 0 until count) if (i != j) {
            for (row in rows[i]) for (column in columns[j]) if (tensor.data[row * shape[1] + column] != 0.toShort()) return false
        }
        return true
    }

    /** What goes to each of the parts. */
    private fun divide(source: HalfTensor, step: Step): List<Pair<String, HalfTensor>> {
        val target = step.target
        val names = target.to
        var tensor = if (target.scale != 1f || target.shift != 0f) source.map { it * target.scale + target.shift } else source
        if (step.half == Half.UP) {
            if (names.size > 1) tensor = HalfTensor(tensor.shape.filter { it != 1 }, tensor.data)
            val parts = when {
                names.size == 1 -> listOf(tensor)
                !target.byInput && step.diagonalUp ->
                    target.bounds(tensor.shape[0]).zip(evenly(tensor.shape[1], names.size)) { rows, columns -> tensor.slice(rows, columns) }
                !target.byInput -> target.bounds(tensor.size(0)).map { tensor.slice(it) }
                step.diagonalDown -> evenly(tensor.size(1), names.size).map { tensor.slice(0 until tensor.shape[0], it) }
                else -> names.map { tensor }
            }
            return names.mapIndexed { i, name -> name to if (i in target.interleaved) interleave(parts[i], target) else parts[i] }
        }
        val parts = when {
            names.size == 1 -> listOf(tensor)
            target.byInput && step.diagonalDown ->
                evenly(tensor.shape[0], names.size).zip(target.bounds(tensor.shape[1])) { rows, columns -> tensor.slice(rows, columns) }
            target.byInput && tensor.shape.size == 1 -> target.bounds(tensor.shape[0]).map { tensor.slice(it) }
            target.byInput -> target.bounds(tensor.size(1)).map { tensor.slice(0 until tensor.shape[0], it) }
            step.diagonalUp -> evenly(tensor.shape[0], names.size).map { tensor.slice(it) }
            else -> names.map { tensor }
        }
        return names.zip(parts)
    }

    private fun HalfTensor.size(dimension: Int) = shape.getOrNull(dimension) ?: throw IllegalArgumentException("Only ${shape.size} dimensions")

    private inline fun HalfTensor.map(change: (Float) -> Float) =
        HalfTensor(shape, ShortArray(data.size) { SafeTensors.toHalf(change(Tensor.halfToFloat(data[it].toInt()))) })

    private fun HalfTensor.slice(rows: IntRange): HalfTensor {
        val row = if (shape[0] == 0) 0 else data.size / shape[0]
        return HalfTensor(listOf(rows.count()) + shape.drop(1), data.copyOfRange(rows.first * row, (rows.last + 1) * row))
    }

    private fun HalfTensor.slice(rows: IntRange, columns: IntRange): HalfTensor {
        require(shape.size == 2)
        val width = columns.count()
        val result = ShortArray(rows.count() * width)
        for ((i, row) in rows.withIndex()) {
            val from = row * shape[1] + columns.first
            data.copyInto(result, i * width, from, from + width)
        }
        return HalfTensor(listOf(rows.count(), width), result)
    }

    /** Puts the first halves of all pairs in a head next to their second halves. */
    private fun interleave(tensor: HalfTensor, target: LayerTable.Target): HalfTensor {
        val (heads, head) = target.heads to target.head
        if (heads <= 0 || head <= 0) return tensor
        val part = target.part ?: head
        require(part in 2..head && part % 2 == 0 && tensor.data.size % (heads * head) == 0)
        val width = tensor.data.size / (heads * head)
        val result = tensor.data.copyOf()
        for (h in 0 until heads) for (i in 0 until part / 2) for (side in 0..1) {
            val from = (h * head + side * (part / 2) + i) * width
            tensor.data.copyInto(result, (h * head + 2 * i + side) * width, from, from + width)
        }
        // Draw Things keeps the dimensions only where a part of each head stays as it was.
        return HalfTensor(if (part == head) listOf(heads * head, width) else tensor.shape, result)
    }
}
