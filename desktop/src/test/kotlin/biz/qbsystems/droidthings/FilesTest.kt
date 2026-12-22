package biz.qbsystems.droidthings

import biz.qbsystems.droidthings.core.PixelImage
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class FilesTest {
    private val folder = Files.createTempDirectory("droidthings").toFile()

    @AfterTest fun clean() {
        folder.deleteRecursively()
    }

    @Test fun `settings survive a restart`() {
        val file = File(folder, "settings.json")
        SettingsStore(FileStorage(file)).apply {
            draft = Draft("Привет, \"маяк\"", count = 3)
            galleryAsGrid = true
        }
        val again = SettingsStore(FileStorage(file))
        assertEquals("Привет, \"маяк\"", again.draft?.prompt)
        assertEquals(3, again.draft?.count)
        assertEquals(true, again.galleryAsGrid)
        assertNull(again.address)
    }

    @Test fun `a damaged settings file does not stop the app`() {
        val file = File(folder, "settings.json").apply { writeText("{\"draft\": ") }
        assertNull(SettingsStore(FileStorage(file)).draft)
    }

    @Test fun `the data folder follows the system`() {
        val none = { _: String -> null }
        assertEquals(File("/home/a/.local/share/droidthings"), dataFolder("Linux", none, "/home/a"))
        assertEquals(File("/data/droidthings"), dataFolder("Linux", { if (it == "XDG_DATA_HOME") "/data" else null }, "/home/a"))
        assertEquals(File("/roaming/DroidThings"), dataFolder("Windows 11", { if (it == "APPDATA") "/roaming" else null }, "/x"))
    }

    @Test fun `only one copy runs`() {
        assertNotNull(lock(folder)).use { assertNull(lock(folder)) }
    }

    @Test fun `a missing extension never replaces another file`() {
        assertEquals(File(folder, "a.PNG"), saveTarget(File(folder, "a.PNG")))
        assertEquals(File(folder, "a.png"), saveTarget(File(folder, "a")))
        File(folder, "a.png").writeText("x")
        assertEquals(File(folder, "a (2).png"), saveTarget(File(folder, "a")))
    }

    @Test fun `pixels are written as they came`() {
        val file = File(folder, "p.png")
        val pixels = intArrayOf(0xffff0000.toInt(), 0xff00ff00.toInt(), 0xff0000ff.toInt(), 0x80123456.toInt())
        DesktopPlatform().writePng(PixelImage(2, 2, pixels), file)
        assertEquals(pixels.toList(), ImageIO.read(file).getRGB(0, 0, 2, 2, null, 0, 2).toList())
    }

    @Test fun `Wayland is used where it runs`() {
        fun wants(os: String, vararg set: Pair<String, String>) = wantsWayland(os, mapOf(*set)::get)
        assertEquals(true, wants("Linux", "WAYLAND_DISPLAY" to "wayland-0", "DISPLAY" to ":0"))
        assertEquals(false, wants("Linux", "DISPLAY" to ":0"))
        assertEquals(false, wants("Linux", "WAYLAND_DISPLAY" to "wayland-0", FORCE_X11 to "1"))
        assertEquals(false, wants("Windows 11", "WAYLAND_DISPLAY" to "wayland-0"))
    }
}
