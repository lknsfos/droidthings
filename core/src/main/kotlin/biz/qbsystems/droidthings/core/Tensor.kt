package biz.qbsystems.droidthings.core

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Decoded pixels, packed as 0xAARRGGBB, row by row. */
class PixelImage(val width: Int, val height: Int, val argb: IntArray)

/**
 * A tensor as Draw Things sends it: a 4 byte codec id, a 64 byte ccv_nnc parameter block
 * (type, format, datatype, reserved, dim[12]) and then the data, in N, H, W, C order.
 */
class Tensor(val width: Int, val height: Int, val channels: Int, val values: FloatArray) {

    /** Final images hold values from -1 to 1. */
    fun toImage(): PixelImage {
        require(channels == 1 || channels == 3 || channels == 4) { "Unexpected channel count $channels" }
        val pixels = IntArray(width * height)
        var i = 0
        for (p in pixels.indices) {
            val r = toByte(values[i])
            val g = if (channels >= 3) toByte(values[i + 1]) else r
            val b = if (channels >= 3) toByte(values[i + 2]) else r
            val a = if (channels == 4) toByte(values[i + 3]) else 255
            pixels[p] = (a shl 24) or (r shl 16) or (g shl 8) or b
            i += channels
        }
        return PixelImage(width, height, pixels)
    }

    private fun toByte(v: Float) = if (v.isNaN()) 0 else Math.round((v + 1f) * 127.5f).coerceIn(0, 255)

    companion object {
        private const val HEADER = 68
        private const val CODEC_NONE = 0
        private const val CODEC_FPZIP = 0xf7217
        private const val TYPE_FLOAT32 = 0x04000
        private const val TYPE_FLOAT16 = 0x20000
        private const val MAX_VALUES = 64 * 1024 * 1024

        fun parse(bytes: ByteArray): Tensor {
            require(bytes.size > HEADER) { "Tensor is too short" }
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val codec = buffer.getInt(0)
            val type = buffer.getInt(12)
            val height = buffer.getInt(24)
            val width = buffer.getInt(28)
            val channels = buffer.getInt(32)
            require(width in 1..16384 && height in 1..16384 && channels in 1..256) {
                "Unexpected tensor shape $width x $height x $channels"
            }
            val count = width.toLong() * height * channels
            require(count <= MAX_VALUES) { "Tensor is too large" }
            val n = count.toInt()
            val values = when (codec) {
                CODEC_FPZIP -> Fpzip.decompress(bytes, HEADER, MAX_VALUES).data
                CODEC_NONE -> {
                    buffer.position(HEADER)
                    when (type) {
                        TYPE_FLOAT16 -> {
                            require(buffer.remaining() >= n * 2) { "Tensor data is truncated" }
                            val shorts = buffer.slice().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            FloatArray(n) { halfToFloat(shorts.get(it).toInt()) }
                        }
                        TYPE_FLOAT32 -> {
                            require(buffer.remaining() >= n * 4L) { "Tensor data is truncated" }
                            FloatArray(n).also { buffer.slice().order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it) }
                        }
                        else -> throw IllegalArgumentException("Unsupported tensor type $type")
                    }
                }
                else -> throw IllegalArgumentException("Unsupported tensor codec 0x${codec.toString(16)}")
            }
            require(values.size >= n) { "Tensor data is truncated" }
            return Tensor(width, height, channels, values)
        }

        internal fun halfToFloat(half: Int): Float {
            val sign = (half and 0x8000) shl 16
            val exponent = (half ushr 10) and 0x1f
            val mantissa = half and 0x3ff
            return when (exponent) {
                0 -> {
                    val v = mantissa * (1f / (1 shl 24))
                    if (sign != 0) -v else v
                }
                31 -> Float.fromBits(sign or 0x7f800000 or (mantissa shl 13))
                else -> Float.fromBits(sign or ((exponent + 112) shl 23) or (mantissa shl 13))
            }
        }
    }
}
