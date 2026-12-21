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

    @Test fun `uncompressed half float image`() = assertMatchesReference(Tensor.parse(resource("image_raw.bin")).toImage())

    @Test fun `fpzip compressed image`() = assertMatchesReference(Tensor.parse(resource("image_fpzip.bin")).toImage())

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

    @Test fun `half float edge values`() {
        assertEquals(1f, Tensor.halfToFloat(0x3c00))
        assertEquals(-2f, Tensor.halfToFloat(0xc000))
        assertEquals(5.9604645e-8f, Tensor.halfToFloat(1))
        assertEquals(65504f, Tensor.halfToFloat(0x7bff))
    }
}
