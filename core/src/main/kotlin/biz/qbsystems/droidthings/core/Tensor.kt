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

    companion object {
        private const val HEADER = 68
        private const val CODEC_NONE = 0
        private const val CODEC_FPZIP = 0xf7217
        private const val MEMORY_CPU = 1
        private const val FORMAT_NCHW = 1
        private const val FORMAT_NHWC = 2
        private const val TYPE_UINT8 = 0x01000
        private const val TYPE_FLOAT32 = 0x04000
        private const val TYPE_FLOAT16 = 0x20000
        private const val MASK_DRAW: Byte = 2
        private const val MASK_KEEP: Byte = 3
        private const val MAX_VALUES = 64 * 1024 * 1024

        fun parse(bytes: ByteArray): Tensor {
            var values = FloatArray(0)
            val shape = read(bytes, { values = FloatArray(it.count) }) { i, v -> values[i] = v }
            return Tensor(shape.width, shape.height, shape.channels, values)
        }

        /** Decodes a final image, whose values run from -1 to 1, straight into pixels. */
        fun decodeImage(bytes: ByteArray): PixelImage {
            var pixels = IntArray(0)
            var channels = 0
            val shape = read(bytes, {
                require(it.channels == 1 || it.channels == 3 || it.channels == 4) { "Unexpected channel count ${it.channels}" }
                channels = it.channels
                pixels = IntArray(it.width * it.height) { 0xff shl 24 }
            }) { i, v ->
                val byte = if (v.isNaN()) 0 else Math.round((v + 1f) * 127.5f).coerceIn(0, 255)
                val p = i / channels
                when (i % channels) {
                    0 -> pixels[p] = (0xff shl 24) or if (channels == 1) byte * 0x010101 else byte shl 16
                    1 -> pixels[p] = pixels[p] or (byte shl 8)
                    2 -> pixels[p] = pixels[p] or byte
                    else -> pixels[p] = (pixels[p] and 0xffffff) or (byte shl 24)
                }
            }
            return PixelImage(shape.width, shape.height, pixels)
        }

        /** The reverse of [decodeImage], uncompressed and without transparency. */
        fun encodeImage(image: PixelImage): ByteArray {
            val buffer = ByteBuffer.allocate(HEADER + image.argb.size * 3 * 2).order(ByteOrder.LITTLE_ENDIAN)
            val header = intArrayOf(CODEC_NONE, MEMORY_CPU, FORMAT_NHWC, TYPE_FLOAT16, 0, 1, image.height, image.width, 3)
            header.forEach(buffer::putInt)
            buffer.position(HEADER)
            for (pixel in image.argb) {
                buffer.putShort(HALF_OF_BYTE[(pixel shr 16) and 0xff])
                buffer.putShort(HALF_OF_BYTE[(pixel shr 8) and 0xff])
                buffer.putShort(HALF_OF_BYTE[pixel and 0xff])
            }
            return buffer.array()
        }

        /** A mask as Draw Things reads it: height by width bytes, 2 for what is drawn anew and 3 for what stays. */
        fun encodeMask(mask: Mask): ByteArray {
            val buffer = ByteBuffer.allocate(HEADER + mask.painted.size).order(ByteOrder.LITTLE_ENDIAN)
            intArrayOf(CODEC_NONE, MEMORY_CPU, FORMAT_NCHW, TYPE_UINT8, 0, mask.height, mask.width).forEach(buffer::putInt)
            buffer.position(HEADER)
            for (painted in mask.painted) buffer.put(if (painted) MASK_DRAW else MASK_KEEP)
            return buffer.array()
        }

        /** 0 to 255 as half floats from -1 to 1. */
        private val HALF_OF_BYTE = ShortArray(256) { floatToHalf(it / 127.5f - 1f) }

        /** For numbers from -1 to 1. The ones too small for a normal half float become 0. */
        internal fun floatToHalf(value: Float): Short {
            val bits = value.toRawBits()
            val sign = (bits ushr 16) and 0x8000
            // Rounds to the nearest. A carry out of the mantissa rightly raises the exponent.
            val rounded = (bits and 0x7fffffff) + 0x1000
            val exponent = (rounded ushr 23) - 112
            return (if (exponent <= 0) sign else sign or (exponent shl 10) or ((rounded ushr 13) and 0x3ff)).toShort()
        }

        private class Shape(val width: Int, val height: Int, val channels: Int) {
            val count = width * height * channels
        }

        private fun read(bytes: ByteArray, begin: (Shape) -> Unit, sink: (Int, Float) -> Unit): Shape {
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
            val shape = Shape(width, height, channels)
            val n = shape.count
            when (codec) {
                CODEC_FPZIP -> Fpzip.decode(bytes, HEADER, MAX_VALUES, {
                    require(it == n) { "Tensor data does not match its shape" }
                    begin(shape)
                }, sink)
                CODEC_NONE -> {
                    val size = when (type) {
                        TYPE_FLOAT16 -> 2
                        TYPE_FLOAT32 -> 4
                        else -> throw IllegalArgumentException("Unsupported tensor type $type")
                    }
                    require(bytes.size - HEADER >= n.toLong() * size) { "Tensor data is truncated" }
                    begin(shape)
                    for (i in 0 until n) {
                        val at = HEADER + i * size
                        sink(i, if (size == 2) halfToFloat(buffer.getShort(at).toInt()) else buffer.getFloat(at))
                    }
                }
                else -> throw IllegalArgumentException("Unsupported tensor codec 0x${codec.toString(16)}")
            }
            return shape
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
