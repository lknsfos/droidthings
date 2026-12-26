package biz.qbsystems.droidthings.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Half floats with their dimensions, the first of which changes slowest. */
internal class HalfTensor(val shape: List<Int>, val data: ShortArray)

/** Reads tensors from a .safetensors file, one at a time. */
internal class SafeTensors(file: File) : Closeable {
    class Entry(val type: String, val shape: List<Int>, val offset: Long, val bytes: Long)

    private val input = RandomAccessFile(file, "r")
    val entries: Map<String, Entry>

    init {
        try {
            entries = readHeader()
        } catch (e: Exception) {
            input.close()
            // A header can have any mistake.
            throw if (e is RuntimeException) IOException("Not a .safetensors file", e) else e
        }
    }

    private fun readHeader(): Map<String, Entry> {
        require(input.length() > 8)
        val size = java.lang.Long.reverseBytes(input.readLong())
        require(size in 2..minOf(MAX_HEADER, input.length() - 8))
        val header = ByteArray(size.toInt()).also(input::readFully).decodeToString()
        val start = 8 + size
        return Json.parseToJsonElement(header).jsonObject.filterKeys { it != "__metadata__" }.mapValues { (name, value) ->
            val item = value as? JsonObject ?: throw IllegalArgumentException(name)
            val shape = item.getValue("shape").jsonArray.map { dimension -> dimension.jsonPrimitive.long.also { require(it in 0..Int.MAX_VALUE) }.toInt() }
            val (from, to) = item.getValue("data_offsets").jsonArray.map { it.jsonPrimitive.long }.also { require(it.size == 2) }
            require(from in 0..to && to <= input.length() - start) { "$name reaches beyond the end" }
            Entry(item.getValue("dtype").jsonPrimitive.content, shape, start + from, to - from)
        }
    }

    /** The first number of a tensor. */
    fun number(entry: Entry): Float = read(entry, 1).first()

    fun halves(entry: Entry): HalfTensor {
        val count = entry.shape.fold(1L) { product, size -> product * size }
        if (count > MAX_NUMBERS) throw IOException("A tensor with $count numbers")
        val data = ShortArray(count.toInt())
        var done = 0
        read(entry, data.size) { data[done++] = toHalf(it) }
        return HalfTensor(entry.shape, data)
    }

    private fun read(entry: Entry, count: Int): List<Float> = buildList { read(entry, count) { add(it) } }

    private inline fun read(entry: Entry, count: Int, sink: (Float) -> Unit) {
        val width = when (entry.type) {
            "F16", "BF16" -> 2
            "F32" -> 4
            "F64" -> 8
            else -> throw IOException("Numbers of type ${entry.type}")
        }
        if (entry.bytes < count.toLong() * width) throw IOException("A tensor is cut off")
        input.seek(entry.offset)
        val chunk = ByteArray(1 shl 16)
        val buffer = ByteBuffer.wrap(chunk).order(ByteOrder.LITTLE_ENDIAN)
        var left = count
        while (left > 0) {
            val now = minOf(left, chunk.size / width)
            input.readFully(chunk, 0, now * width)
            when (entry.type) {
                "F16" -> for (i in 0 until now) sink(Tensor.halfToFloat(buffer.getShort(2 * i).toInt()))
                "BF16" -> for (i in 0 until now) sink(Float.fromBits(buffer.getShort(2 * i).toInt() shl 16))
                "F32" -> for (i in 0 until now) sink(buffer.getFloat(4 * i))
                else -> for (i in 0 until now) sink(buffer.getDouble(8 * i).toFloat())
            }
            left -= now
        }
    }

    override fun close() = input.close()

    companion object {
        private const val MAX_HEADER = 50_000_000L
        private const val MAX_NUMBERS = 300_000_000L

        /** Cuts off what a half float has no room for, instead of rounding it. Draw Things does the same. */
        fun toHalf(value: Float): Short {
            val bits = value.toRawBits()
            val sign = (bits ushr 16) and 0x8000
            val size = bits and 0x7fffffff
            val half = when {
                size > 0x7f800000 -> 0x7e00
                size >= 0x47800000 -> 0x7c00
                size >= 0x38800000 -> (size - 0x38000000) ushr 13
                // Too small for a normal half float. A shift by more than 31 would start again at 0.
                else -> ((size and 0x7fffff) or 0x800000) ushr (126 - (size ushr 23)).coerceAtMost(31)
            }
            return (sign or half).toShort()
        }
    }
}
