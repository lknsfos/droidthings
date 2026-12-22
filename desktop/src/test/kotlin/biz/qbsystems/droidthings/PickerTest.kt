package biz.qbsystems.droidthings

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import biz.qbsystems.droidthings.core.LoraInfo
import biz.qbsystems.droidthings.ui.DroidThingsTheme
import biz.qbsystems.droidthings.ui.LocalPicking
import biz.qbsystems.droidthings.ui.LoraSheet
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class PickerTest {
    private val loras = List(24) { LoraInfo("lora_$it.ckpt", "LoRA number $it", "z_image", 0.6f) }

    @Test fun wheelScrollsTheLoras() = runDesktopComposeUiTest(1080, 820) {
        setContent {
            DroidThingsTheme(true) {
                CompositionLocalProvider(LocalPicking provides MousePicking) {
                    Surface(Modifier.fillMaxSize()) { LoraSheet("Z Image", loras, emptyList(), {}, {}) }
                }
            }
        }
        fun shoot(name: String) {
            val image = onAllNodes(isRoot()).let { it[it.fetchSemanticsNodes().size - 1] }.captureToImage()
            File("build/screens").apply { mkdirs() }.resolve("$name.png")
                .writeBytes(Image.makeFromBitmap(image.asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
        waitForIdle()
        shoot("picker")
        onNodeWithText("LoRA number 1").performMouseInput {
            moveTo(center)
            repeat(60) { scroll(3f); advanceEventTime(50) }
        }
        waitForIdle()
        shoot("picker-scrolled")
        onNodeWithText("LoRA number 0").assertDoesNotExist()
        onNodeWithText("LoRA number 23").assertIsDisplayed()
    }
}
