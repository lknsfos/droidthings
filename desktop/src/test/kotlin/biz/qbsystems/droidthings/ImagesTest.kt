package biz.qbsystems.droidthings

import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ImagesTest {
    private val platform = DesktopPlatform()
    private val target = File(createTempDirectory().toFile(), "a.jpg")

    /** Red on the left third, green in the middle and blue on the right. */
    private fun bands(width: Int, height: Int, format: String, type: Int = BufferedImage.TYPE_INT_RGB): ByteArray {
        val image = BufferedImage(width, height, type)
        image.createGraphics().run {
            listOf(Color.RED, Color.GREEN, Color.BLUE).forEachIndexed { i, c ->
                color = c
                fillRect(i * width / 3, 0, width / 3 + 1, height)
            }
            dispose()
        }
        return ByteArrayOutputStream().also { ImageIO.write(image, format, it) }.toByteArray()
    }

    private fun assertColor(expected: Color, pixel: Int) {
        val actual = Color(pixel)
        assertTrue(abs(expected.red - actual.red) + abs(expected.green - actual.green) + abs(expected.blue - actual.blue) < 24, "$actual")
    }

    @Test fun `shrinks a large image and cuts the middle out`() {
        val size = platform.importImage(bands(3000, 1000, "png"), target, 2048)
        assertEquals(listOf(2048, 683), listOf(size.width, size.height))
        val wide = platform.readImage(target, 768, 256)
        assertColor(Color.RED, wide.argb[768 * 128 + 5])
        assertColor(Color.BLUE, wide.argb[768 * 128 + 762])
        val square = platform.readImage(target, 512, 512)
        assertEquals(512 * 512, square.argb.size)
        for (x in listOf(8, 256, 504)) assertColor(Color.GREEN, square.argb[512 * 256 + x])
    }

    @Test fun `turns a photo upright`() {
        // Orientation 6: the camera was held upright, so the left side belongs at the top.
        val exif = byteArrayOf(
            0xff.toByte(), 0xe1.toByte(), 0, 34, 'E'.code.toByte(), 'x'.code.toByte(), 'i'.code.toByte(), 'f'.code.toByte(), 0, 0,
            'M'.code.toByte(), 'M'.code.toByte(), 0, 42, 0, 0, 0, 8, 0, 1, 1, 0x12, 0, 3, 0, 0, 0, 1, 0, 6, 0, 0, 0, 0, 0, 0,
        )
        val jpeg = bands(600, 300, "jpg")
        val size = platform.importImage(jpeg.copyOf(2) + exif + jpeg.drop(2), target, 2048)
        assertEquals(listOf(300, 600), listOf(size.width, size.height))
        val image = platform.readImage(target, 256, 512)
        assertColor(Color.RED, image.argb[256 * 20 + 128])
        assertColor(Color.BLUE, image.argb[256 * 490 + 128])
    }

    @Test fun `transparent becomes white`() {
        val clear = BufferedImage(300, 300, BufferedImage.TYPE_INT_ARGB)
        platform.importImage(ByteArrayOutputStream().also { ImageIO.write(clear, "png", it) }.toByteArray(), target, 2048)
        assertColor(Color.WHITE, platform.readImage(target, 256, 256).argb[0])
    }

    @Test fun `other files are refused`() {
        assertFailsWith<IOException> { platform.importImage("hello".toByteArray(), target, 2048) }
        assertFailsWith<IOException> { platform.readImage(File("missing.jpg"), 256, 256) }
    }
}
