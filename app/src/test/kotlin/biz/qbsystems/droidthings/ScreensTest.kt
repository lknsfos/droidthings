package biz.qbsystems.droidthings

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import biz.qbsystems.droidthings.core.Catalog
import biz.qbsystems.droidthings.core.GenerationConfig
import biz.qbsystems.droidthings.core.LoraInfo
import biz.qbsystems.droidthings.core.LoraSetting
import biz.qbsystems.droidthings.core.ModelInfo
import biz.qbsystems.droidthings.core.ServerAddress
import biz.qbsystems.droidthings.core.ServerInfo
import biz.qbsystems.droidthings.core.Stage
import biz.qbsystems.droidthings.ui.AppIcons
import biz.qbsystems.droidthings.ui.Blur
import biz.qbsystems.droidthings.ui.BlurButton
import biz.qbsystems.droidthings.ui.Collections
import biz.qbsystems.droidthings.ui.CreateActions
import biz.qbsystems.droidthings.ui.CreateScreen
import biz.qbsystems.droidthings.ui.CreateState
import biz.qbsystems.droidthings.ui.DroidThingsTheme
import biz.qbsystems.droidthings.ui.GalleryScreen
import biz.qbsystems.droidthings.ui.ImageScreen
import biz.qbsystems.droidthings.ui.LocalBlur
import biz.qbsystems.droidthings.ui.LoraSheet
import biz.qbsystems.droidthings.ui.Picture
import biz.qbsystems.droidthings.ui.PreviewPicture
import biz.qbsystems.droidthings.ui.QueueScreen
import biz.qbsystems.droidthings.ui.ServerScreen
import biz.qbsystems.droidthings.ui.Tab
import biz.qbsystems.droidthings.ui.TabBar
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.decode.BitmapFactoryDecoder
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs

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
    private val item = GalleryItem("a", 0, draft.prompt, "", model.name, config, 42, 1024, 768, took = 84_300)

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

    @Test fun copyPrompts() {
        var state by mutableStateOf(draft)
        val copied = mutableListOf<String>()
        show("create-negative", Tab.CREATE) {
            CreateScreen(CreateState(state, connected, catalog), CreateActions(edit = { change -> state = change(state) }, copyText = copied::add), it)
        }
        // In sight without opening the settings.
        compose.onNodeWithText("Negative prompt").assertIsDisplayed()
        compose.onNodeWithContentDescription("Copy negative prompt").assertIsNotEnabled()
        state = state.copy(negativePrompt = "blurry, low quality")
        compose.onNodeWithContentDescription("Copy prompt").performClick()
        compose.onNodeWithContentDescription("Copy negative prompt").performClick()
        shoot("create-negative")
        assertEquals(listOf(draft.prompt, "blurry, low quality"), copied)
    }

    @Test fun copyFromGallery() {
        val copied = mutableListOf<String>()
        val negative = item.copy(negativePrompt = "blurry, low quality, watermark, text, extra fingers, bad anatomy, jpeg artifacts")
        var whole by mutableStateOf(false)
        show("gallery-negative", Tab.GALLERY) {
            if (whole) ImageScreen(
                negative, File("x"), ImageActions("Save to Photos", "Share", AppIcons.Share, "Share report"), {}, {}, {}, {}, {}, {},
                onCopyText = copied::add,
            ) else GalleryScreen(listOf(negative), { File("x") }, false, {}, {}, it, onCopyText = copied::add)
        }
        compose.onNodeWithContentDescription("Copy prompt").assertDoesNotExist()
        compose.onNodeWithText(draft.prompt).performClick()
        shoot("gallery-negative")
        for (screen in 1..2) {
            compose.onNodeWithText("Negative: ${negative.negativePrompt}").assertIsDisplayed()
            compose.onNodeWithContentDescription("Copy prompt").performClick()
            compose.onNodeWithContentDescription("Copy negative prompt").performClick()
            whole = true
            compose.waitForIdle()
        }
        shoot("image-negative")
        assertEquals(listOf(negative.prompt, negative.negativePrompt, negative.prompt, negative.negativePrompt), copied)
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
    private val progress = Running("1", 1, 2, 8, Stage.SAMPLING, 5, preview, System.currentTimeMillis() + 41_000, System.currentTimeMillis() + 170_000)

    @Test fun running() {
        show("running", Tab.CREATE) { CreateScreen(CreateState(draft, connected, catalog, running = progress, waiting = 1), CreateActions(), it) }
        compose.onNodeWithText("Add to queue").assertIsEnabled()
        compose.onNodeWithContentDescription("Preview of the image being made").assertDoesNotExist()
    }

    @Test fun queue() {
        var retried = ""
        var open by mutableStateOf(false)
        val jobs = listOf(
            QueueItem("1", draft.copy(count = 2), model.name, model.version),
            QueueItem("2", draft.copy(prompt = "A quiet harbour"), model.name, model.version),
            QueueItem("3", draft.copy(prompt = "A paper boat"), model.name, model.version, error = "Can't reach Draw Things."),
        )
        show("queue", Tab.QUEUE) { QueueScreen(jobs, progress, {}, { id -> retried = id }, {}, {}, open, { open = it }, it) }
        val preview = "Preview of the image being made"
        compose.onNodeWithContentDescription(preview).assertDoesNotExist()
        compose.onNodeWithText("Preview").performClick()
        compose.onNodeWithContentDescription(preview).assertExists()
        shoot("queue-open")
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

    @Test fun searchLoras() {
        val many = List(9) { LoraInfo("m$it.ckpt", "Match $it", "z_image", 0.6f) }
        compose.setContent {
            DroidThingsTheme(true) { LoraSheet("Z Image", many, catalog.lorasFor(model).second, {}, {}) }
        }
        compose.onNodeWithText("Turbo").assertDoesNotExist()
        // What only another model has is found as well.
        compose.onNode(hasSetTextAction()).performTextInput("turbo")
        compose.onNodeWithText("Turbo").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextReplacement("zzz")
        // The ending of the file name does not count.
        compose.onNode(hasSetTextAction()).performTextReplacement("ckpt")
        compose.onNodeWithText("Nothing found for “ckpt”").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextReplacement("zzz")
        compose.onNodeWithText("Nothing found for “zzz”").assertIsDisplayed()
    }

    @Test fun backgroundHint() {
        var allowed = 0
        show("create-background", Tab.CREATE) {
            CreateScreen(
                CreateState(draft, connected, catalog, running = progress, backgroundLimited = true), CreateActions(allowBackground = { allowed++ }), it,
            )
        }
        compose.onNodeWithText("Allow").performClick()
        assertEquals(1, allowed)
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
        var reused = ""
        var started = ""
        val items = listOf(item.copy(prompt = "A quiet harbour"), item.copy(id = "b"), item.copy(id = "c", prompt = "A paper boat"))
        show("gallery", Tab.GALLERY) { GalleryScreen(items, { File("x") }, false, {}, { opened = it.id }, it, { reused = it.id }, { started = it.id }) }
        compose.onNodeWithText("Open image").assertDoesNotExist()
        compose.onNodeWithText(draft.prompt).performClick()
        compose.onNodeWithText("Made in 1 min 24 s").assertExists()
        shoot("gallery-open")
        compose.onNodeWithText("Open image").performClick()
        compose.onNodeWithText("Use these settings").performClick()
        compose.onNodeWithText("Start from this image").performClick()
        assertEquals(listOf("b", "b", "b"), listOf(opened, reused, started))
    }

    /** A photo with fine stripes, which have to be gone everywhere once images are blurred. */
    @Test fun blur() {
        val photo = File("build/stripes.png").absoluteFile
        val pixels = IntArray(900 * 900) { if (it % 900 / 45 % 2 == 0) 0xffffffff.toInt() else 0xff000000.toInt() }
        photo.outputStream().use { Bitmap.createBitmap(pixels, 900, 900, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
        // Robolectric lacks the decoder that Coil prefers.
        SingletonImageLoader.setUnsafe { ImageLoader.Builder(it).components { add(BitmapFactoryDecoder.Factory()) }.build() }
        var blurred by mutableStateOf(false)
        val stripes = BitmapFactory.decodeFile(photo.path).asImageBitmap()
        compose.setContent {
            DroidThingsTheme(true) {
                CompositionLocalProvider(LocalBlur provides Blur(blurred) { blurred = it }) {
                    Column {
                        BlurButton()
                        Picture(photo, "File", ContentScale.Crop, Modifier.size(300.dp))
                        PreviewPicture(stripes, "Preview", Modifier.size(300.dp))
                    }
                }
            }
        }
        /** The largest step between neighbouring pixels. */
        fun edge(name: String): Int {
            val image = compose.onNodeWithContentDescription(name).captureToImage().asAndroidBitmap()
            return (0 until image.width).map { Color.red(image.getPixel(it, image.height / 2)) }.zipWithNext { x, y -> abs(x - y) }.max()
        }
        fun waitFor(check: () -> Boolean) = compose.waitUntil(10_000) { shadowOf(Looper.getMainLooper()).idle(); check() }
        waitFor { edge("File") > 200 && edge("Preview") > 200 }
        shoot("blur-off")
        compose.onNodeWithContentDescription("Blur images").performClick()
        // An empty picture has no steps at all.
        waitFor { edge("File") in 1..20 && edge("Preview") in 1..20 }
        shoot("blur-on")
    }

    @Test fun timeLeft() {
        val clock = StepClock(0)
        clock.onStep(0, 5_000)
        assertEquals(null, clock.perStep)
        clock.onStep(1, 25_000)
        assertEquals(20_000L, clock.perStep)
        // The first step loaded the model. From here on only the others count.
        clock.onStep(2, 28_000)
        clock.onStep(4, 36_000)
        assertEquals(11_000L / 3, clock.perStep)
        clock.onStep(0, 40_000)
        assertEquals(null, clock.perStep)

        assertEquals(listOf("1 s", "45 s", "1 min 24 s", "2 min", "1 h 5 min"), listOf(200L, 45_000, 84_300, 120_000, 3_900_000).map(::durationText))
        assertEquals(listOf("5 s", "45 s", "1 min 20 s", "5 min"), listOf(900L, 41_000, 72_000, 250_000).map(::aboutText))
        val one = Running("1", 1, 1, 8)
        assertEquals(null, one.timeLeft(0))
        assertEquals("About 40 s left", one.copy(readyAt = 40_000).timeLeft(0))
        assertEquals("Almost done", one.copy(readyAt = 40_000).timeLeft(41_000))
        assertEquals("About 40 s left · 4 min for all 3", one.copy(count = 3, readyAt = 40_000, allReadyAt = 200_000).timeLeft(0))
        assertEquals("About 40 s left", one.copy(image = 3, count = 3, readyAt = 40_000, allReadyAt = 40_000).timeLeft(0))
    }

    @Test fun settingsAreKept() {
        val kept = mutableMapOf<String, String?>()
        val storage = object : TextStorage {
            override fun read(key: String) = kept[key]
            override fun write(key: String, value: String?) { kept[key] = value }
        }
        assertEquals(listOf(false, false), SettingsStore(storage).run { listOf(blurImages, queuePreview) })
        SettingsStore(storage).run { blurImages = true; queuePreview = true }
        assertEquals(listOf(true, true), SettingsStore(storage).run { listOf(blurImages, queuePreview) })
    }

    @Test fun image() {
        var copied = 0
        val actions = ImageActions("Save to Photos", "Share", AppIcons.Share, "Share report")
        show("image", Tab.GALLERY) {
            ImageScreen(
                item, File("x"), actions, {}, {}, {}, {}, {}, {}, loraName = { file -> catalog.loras.first { it.file == file }.name },
                onCopySettings = { copied++ }, onShareSettings = {},
            )
        }
        compose.onNodeWithText("LoRA: Ink Wash (0.8)").assertExists()
        compose.onNodeWithText("Share settings").assertExists()
        compose.onNodeWithText("Copy settings").performClick()
        assertEquals(1, copied)
    }

    @Test fun collections() {
        val kept = mutableMapOf<String, String?>()
        val storage = object : TextStorage {
            override fun read(key: String) = kept[key]
            override fun write(key: String, value: String?) { kept[key] = value }
        }
        val store = CollectionStore(SettingsStore(storage))
        var selected by mutableStateOf<String?>(null)
        val items = listOf(item.copy(prompt = "A quiet harbour"), item.copy(id = "b", prompt = "A paper boat"))
        show("collections", Tab.GALLERY) {
            val all by store.all.collectAsState()
            GalleryScreen(
                items, { File("x") }, false, {}, {}, it,
                collections = Collections(all, selected, { id -> selected = id }, store::toggle, store::create, store::rename, store::remove),
            )
        }
        compose.onAllNodesWithContentDescription("Add to favorites")[1].performClick()
        compose.onNodeWithText("Favorites").performClick()
        compose.onNodeWithText("A quiet harbour").assertDoesNotExist()
        // Robolectric never comes to rest while a dialog with a text field is open. The desktop tests type the names.
        compose.runOnIdle { store.create("Boats", "b") }
        compose.onNodeWithText("A paper boat").performClick()
        compose.onNodeWithText("Collections").assertExists()
        shoot("collections-open")
        compose.onNodeWithText("Boats").performClick()
        compose.onNodeWithText("A paper boat").assertExists()
        compose.onNodeWithText("A quiet harbour").assertDoesNotExist()
        compose.runOnIdle { store.rename(selected!!, "Ships") }
        compose.onNodeWithText("Ships").assertExists()

        // They survive a restart, and a deleted image leaves them.
        val again = CollectionStore(SettingsStore(storage))
        assertEquals(listOf("Favorites" to setOf("b"), "Ships" to setOf("b")), again.all.value.map { it.name to it.items })
        again.forget("b")
        assertEquals(listOf(emptySet<String>(), emptySet()), again.all.value.map { it.items })
        again.remove(ImageCollection.FAVORITES)
        assertEquals(2, again.all.value.size)

        compose.onNodeWithContentDescription("Change this collection").performClick()
        compose.onNodeWithText("Delete collection").performClick()
        compose.onNodeWithText("Delete").performClick()
        assertEquals(null, selected)
        compose.onNodeWithText("A quiet harbour").assertExists()
        assertEquals(listOf("Favorites"), store.all.value.map { it.name })
    }

    @Test fun settingsMenu() {
        var pasted = 0
        show("create-menu", Tab.CREATE) { CreateScreen(CreateState(draft, connected, catalog), CreateActions(pasteSettings = { pasted++ }), it) }
        compose.onNodeWithContentDescription("Copy or paste settings").performClick()
        compose.onNodeWithText("Share settings").assertDoesNotExist()
        compose.onNodeWithText("Paste settings").performClick()
        assertEquals(1, pasted)
    }
}
