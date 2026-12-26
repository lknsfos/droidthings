package biz.qbsystems.droidthings.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MaskTest {
    private fun Mask.at(x: Int, y: Int) = painted[y * width + x]

    @Test fun `a dot is round and in its place`() {
        val mask = Mask.of(listOf(BrushStroke(listOf(100f, 50f), 40f)), Crop(256, 256, 256, 256))
        assertTrue(abs(mask.painted.count { it } - PI * 400) < 30)
        assertTrue(mask.at(100, 50) && mask.at(82, 50) && mask.at(100, 68))
        assertFalse(mask.at(78, 50) || mask.at(115, 65) || mask.at(50, 100))
    }

    @Test fun `a line has no gaps, and may leave the image`() {
        val mask = Mask.of(listOf(BrushStroke(listOf(-50f, 128f, 128f, 128f, 400f, 128f), 20f)), Crop(256, 256, 256, 256))
        for (x in 0..255) assertTrue(mask.at(x, 128) && mask.at(x, 119) && !mask.at(x, 116))
    }

    @Test fun `follows the crop of the source image`() {
        // The middle 1000 of 2000 columns, at half the size.
        val crop = Crop(2000, 1000, 512, 512)
        val strokes = listOf(BrushStroke(listOf(1000f, 500f), 100f))
        val mask = Mask.of(strokes, crop)
        assertTrue(mask.at(256, 256) && mask.at(256 + 24, 256) && !mask.at(256 + 28, 256))
        assertEquals(500f, crop.sourceX(0f), 0.01f)
        assertEquals(700f, crop.sourceX(crop.x(700f)), 0.01f)
        assertEquals(300f, crop.sourceY(crop.y(300f)), 0.01f)
        // Painted on the left, which this shape cuts off, but another one shows.
        val left = listOf(BrushStroke(listOf(100f, 500f), 100f))
        assertTrue(Mask.of(left, crop).isEmpty)
        assertFalse(Mask.of(left, Crop(2000, 1000, 1024, 512)).isEmpty)
    }

    @Test fun `is written as bytes with two sizes`() {
        val data = Tensor.encodeMask(Mask(3, 2, booleanArrayOf(true, false, false, false, false, true)))
        assertEquals(68 + 6, data.size)
        // No codec, memory, format, 8 bit, reserved, height, width.
        assertEquals(listOf(0, 1, 1, 0x1000, 0, 2, 3, 0), List(8) { java.nio.ByteBuffer.wrap(data).order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt(it * 4) })
        assertEquals(listOf<Byte>(2, 3, 3, 3, 3, 2), data.drop(68))
    }
}
