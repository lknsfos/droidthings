package biz.qbsystems.droidthings.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DecodingTest {
    private fun resource(name: String) = checkNotNull(javaClass.getResourceAsStream("/$name")).readBytes()

    private fun assertMatchesReference(image: PixelImage) {
        val rgb = resource("image_rgb.bin")
        assertEquals(96, image.width)
        assertEquals(64, image.height)
        image.argb.forEachIndexed { i, pixel ->
            val expected = (0xff shl 24) or ((rgb[i * 3].toInt() and 255) shl 16) or
                ((rgb[i * 3 + 1].toInt() and 255) shl 8) or (rgb[i * 3 + 2].toInt() and 255)
            assertEquals(expected, pixel, "pixel $i")
        }
    }

    @Test fun `uncompressed half float image`() = assertMatchesReference(Tensor.decodeImage(resource("image_raw.bin")))

    @Test fun `fpzip compressed image`() = assertMatchesReference(Tensor.decodeImage(resource("image_fpzip.bin")))

    @Test fun `lossless fpzip with several fields`() {
        val result = Fpzip.decompress(resource("full_fpzip.bin"))
        assertEquals(listOf(3, 5, 7, 2), listOf(result.nx, result.ny, result.nz, result.nf))
        val expected = ByteBuffer.wrap(resource("full_values.bin")).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        result.data.forEachIndexed { i, v -> assertEquals(expected[i].toRawBits(), v.toRawBits(), "value $i") }
    }

    @Test fun `damaged data is rejected`() {
        assertFailsWith<IllegalArgumentException> { Tensor.parse(ByteArray(10)) }
        assertFailsWith<IllegalArgumentException> { Tensor.parse(resource("image_raw.bin").copyOf(5000)) }
        assertFailsWith<IllegalArgumentException> { Tensor.parse(resource("image_fpzip.bin").copyOf(5000)) }
    }

    @Test fun `an encoded image decodes to the same pixels`() {
        val image = PixelImage(16, 48, IntArray(16 * 48) { (0xff shl 24) or (it % 256 shl 16) or (it / 3 shl 8) or (255 - it % 256) })
        val back = Tensor.decodeImage(Tensor.encodeImage(image))
        assertEquals(listOf(16, 48), listOf(back.width, back.height))
        assertEquals(image.argb.toList(), back.argb.toList())
        // Same header as the server writes, apart from the size.
        val header = { bytes: ByteArray -> ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).let { b -> List(17) { b.getInt(it * 4) } } }
        assertEquals(header(resource("image_raw.bin")).toMutableList().also { it[6] = 48; it[7] = 16 }, header(Tensor.encodeImage(image)))
    }

    @Test fun `floats become half floats`() {
        for (v in listOf(0f, 1f, -1f, 0.5f, 0.99996f, -0.3333f, 0.003921628f)) {
            assertEquals(v, Tensor.halfToFloat(Tensor.floatToHalf(v).toInt()), 0.0005f)
        }
    }

    @Test fun `half float edge values`() {
        assertEquals(1f, Tensor.halfToFloat(0x3c00))
        assertEquals(-2f, Tensor.halfToFloat(0xc000))
        assertEquals(5.9604645e-8f, Tensor.halfToFloat(1))
        assertEquals(65504f, Tensor.halfToFloat(0x7bff))
    }
}
