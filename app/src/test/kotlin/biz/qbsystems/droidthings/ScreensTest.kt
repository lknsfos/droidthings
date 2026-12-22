package biz.qbsystems.droidthings

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import biz.qbsystems.droidthings.core.Catalog
import biz.qbsystems.droidthings.core.GenerationConfig
import biz.qbsystems.droidthings.core.LoraInfo
import biz.qbsystems.droidthings.core.LoraSetting
import biz.qbsystems.droidthings.core.ModelInfo
import biz.qbsystems.droidthings.core.ServerAddress
import biz.qbsystems.droidthings.core.ServerInfo
import biz.qbsystems.droidthings.core.Stage
import biz.qbsystems.droidthings.ui.AppIcons
import biz.qbsystems.droidthings.ui.CreateActions
import biz.qbsystems.droidthings.ui.CreateScreen
import biz.qbsystems.droidthings.ui.CreateState
import biz.qbsystems.droidthings.ui.DroidThingsTheme
import biz.qbsystems.droidthings.ui.GalleryScreen
import biz.qbsystems.droidthings.ui.ImageScreen
import biz.qbsystems.droidthings.ui.LoraSheet
import biz.qbsystems.droidthings.ui.QueueScreen
import biz.qbsystems.droidthings.ui.ServerScreen
import biz.qbsystems.droidthings.ui.Tab
import biz.qbsystems.droidthings.ui.TabBar
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Renders each screen to build/screens and checks the main button. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h860dp-xhdpi", application = android.app.Application::class)
class ScreensTest {
    @get:Rule val compose = createComposeRule()

    private val model = ModelInfo("z_image_turbo_1.0_q6p.ckpt", "Z Image Turbo 1.0", "z_image", 1024)
    private val catalog = Catalog(
        listOf(model),
        listOf(
            LoraInfo("ink.ckpt", "Ink Wash", "z_image", 0.8f), LoraInfo("film.ckpt", "Film Grain", "z_image", 0.6f),
            LoraInfo("xl.ckpt", "Offset Noise", "sdxl_base_v0.9", 0.6f), LoraInfo("f.ckpt", "Turbo", "flux1", 0.6f),
        ),
    )
    private val connected = Connection.Connected(ServerInfo(catalog, true))
    private val config = GenerationConfig(model.file, 1024, 768, 8, 1f, 17, 3f, listOf(LoraSetting("ink.ckpt", 0.8f)))
    private val draft = Draft("A lighthouse in a storm, long exposure, cold blue light", config = config)
    private val item = GalleryItem("a", 0, draft.prompt, "", model.name, config, 42, 1024, 768)

    private fun show(name: String, tab: Tab, dark: Boolean = true, content: @Composable (Modifier) -> Unit) {
        compose.setContent {
            DroidThingsTheme(dark) {
                Surface(Modifier.fillMaxSize()) {
                    Column {
                        content(Modifier.weight(1f))
                        TabBar(tab, 2) {}
                    }
                }
            }
        }
        shoot(name)
    }

    private fun shoot(name: String) {
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File("build/screens").apply { mkdirs() }.resolve("$name.png").outputStream()
            .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun ready() {
        var pressed = 0
        show("create", Tab.CREATE) { CreateScreen(CreateState(draft, connected, catalog), CreateActions(generate = { pressed++ }), it) }
        compose.onNodeWithText("Generate").assertIsEnabled().performClick()
        assertEquals(1, pressed)
    }

    @Test fun source() {
        var state by mutableStateOf(draft.copy(source = SourceImage("x.jpg", "Photo", 1536, 2048)))
        var picked = 0
        val editing = model.copy(file = "edit.ckpt", edits = true)
        val models = catalog.copy(models = listOf(model, editing))
        show("create-source", Tab.CREATE) {
            val actions = CreateActions(edit = { change -> state = change(state) }, imagePickers = listOf(ImagePicker("Take a photo", AppIcons.Camera) { picked++ }))
            CreateScreen(CreateState(state, connected, models), actions, it)
        }
        compose.onNodeWithText("60%").assertExists()
        // The image itself is shown only when asked for.
        compose.onNodeWithContentDescription("Source image").assertDoesNotExist()
        state = state.copy(config = config.copy(model = editing.file))
        compose.onNodeWithText("100%").assertExists()
        compose.onNodeWithText("Photo · 1536 × 2048").performClick()
        compose.onNodeWithText("Take a photo").performClick()
        assertEquals(1, picked)
        compose.onNodeWithText("Photo · 1536 × 2048").performClick()
        compose.onNodeWithText("Show").performClick()
        compose.onNodeWithContentDescription("Source image").assertExists()
        compose.onNodeWithText("Close").performClick()
        compose.onNodeWithContentDescription("Remove the source image").performClick()
        assertEquals(null, state.source)
        compose.onNodeWithText("Add a photo or an image").assertExists()
    }

    @Test fun offline() {
        val waiting = draft.copy(source = SourceImage("x.jpg", "Photo", 1536, 2048))
        show("create-offline", Tab.CREATE) { CreateScreen(CreateState(waiting, Connection.Connecting), CreateActions(), it) }
        compose.onNodeWithText("Automatic").assertExists()
    }

    @Test fun steps() {
        val source = draft.copy(source = SourceImage("x.jpg", "Photo", 10, 10), config = config.copy(steps = 20))
        assertEquals(listOf(20, 12, 1, 20), listOf(source.copy(source = null), source, source.copy(strength = 0.05f), source.copy(strength = 1f)).map { it.steps })
    }

    @Test fun oldSettings() {
        val old = Json.decodeFromString<Draft>("""{"prompt":"a","config":{"model":"m"}}""")
        assertEquals(Draft("a", config = GenerationConfig("m")), old)
    }

    @Test fun choose() {
        var chosen = ""
        show("choose", Tab.CREATE) { GalleryScreen(listOf(item), { File("x") }, false, {}, { chosen = it.id }, it, onCancel = {}) }
        compose.onNodeWithText(draft.prompt).performClick()
        compose.onNodeWithText("Use this image").performClick()
        assertEquals("a", chosen)
    }

    @Test fun lightTheme() = show("create-light", Tab.CREATE, dark = false) {
        CreateScreen(CreateState(draft, connected, catalog), CreateActions(), it)
    }

    @Test fun needsPrompt() {
        show("create-empty", Tab.CREATE) { CreateScreen(CreateState(Draft(config = config), connected, catalog), CreateActions(), it) }
        compose.onNodeWithText("Generate").assertIsNotEnabled()
    }

    private val preview =
        Bitmap.createBitmap(IntArray(128 * 96) { (0xff shl 24) or ((it % 128) shl 17) or 0x4060 }, 128, 96, Bitmap.Config.ARGB_8888).asImageBitmap()
    private val progress = Running("1", 1, 2, 8, Stage.SAMPLING, 5, preview)

    @Test fun running() {
        show("running", Tab.CREATE) { CreateScreen(CreateState(draft, connected, catalog, running = progress, waiting = 1), CreateActions(), it) }
        compose.onNodeWithText("Add to queue").assertIsEnabled()
        compose.onNodeWithContentDescription("Preview of the image being made").assertDoesNotExist()
    }

    @Test fun queue() {
        var retried = ""
        val jobs = listOf(
            QueueItem("1", draft.copy(count = 2), model.name, model.version),
            QueueItem("2", draft.copy(prompt = "A quiet harbour"), model.name, model.version),
            QueueItem("3", draft.copy(prompt = "A paper boat"), model.name, model.version, error = "Can't reach Draw Things."),
        )
        show("queue", Tab.QUEUE) { QueueScreen(jobs, progress, {}, { id -> retried = id }, {}, {}, it) }
        compose.onNodeWithText("Try again").performClick()
        assertEquals("3", retried)
    }

    @Test fun loras() {
        compose.setContent {
            DroidThingsTheme(true) {
                val (matching, others) = catalog.lorasFor(model)
                LoraSheet("Z Image", matching, others, {}, {}, expanded = true)
            }
        }
        compose.onNodeWithText("Film Grain").assertExists()
        compose.onNodeWithText("SDXL").assertExists()
    }

    @Test @Config(qualifiers = "w400dp-h2100dp-xhdpi")
    fun settings() = show("settings", Tab.CREATE) {
        CreateScreen(CreateState(draft, connected, catalog), CreateActions(), it, expanded = true)
    }

    @Test fun server() = show("server", Tab.SERVER) {
        ServerScreen(ServerAddress("192.168.1.20"), connected, {}, it)
    }

    @Test fun gallery() {
        var opened = ""
        val items = listOf(item.copy(prompt = "A quiet harbour"), item.copy(id = "b"), item.copy(id = "c", prompt = "A paper boat"))
        show("gallery", Tab.GALLERY) { GalleryScreen(items, { File("x") }, false, {}, { opened = it.id }, it) }
        compose.onNodeWithText("Open image").assertDoesNotExist()
        compose.onNodeWithText(draft.prompt).performClick()
        shoot("gallery-open")
        compose.onNodeWithText("Open image").performClick()
        assertEquals("b", opened)
    }

    @Test fun image() = show("image", Tab.GALLERY) { ImageScreen(item, File("x"), ImageActions("Save to Photos", "Share", AppIcons.Share, "Share report"), {}, {}, {}, {}, {}, {}) }
}
