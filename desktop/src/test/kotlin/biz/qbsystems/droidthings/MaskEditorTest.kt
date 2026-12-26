package biz.qbsystems.droidthings

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import biz.qbsystems.droidthings.core.BrushStroke
import biz.qbsystems.droidthings.core.Crop
import biz.qbsystems.droidthings.core.GenerationConfig
import biz.qbsystems.droidthings.core.Mask
import biz.qbsystems.droidthings.ui.CreateActions
import biz.qbsystems.droidthings.ui.CreateScreen
import biz.qbsystems.droidthings.ui.CreateState
import biz.qbsystems.droidthings.ui.DroidThingsTheme
import biz.qbsystems.droidthings.ui.MaskEditor
import java.io.File
import kotlin.math.abs
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class MaskEditorTest {
    private val source = SourceImage("x.jpg", "Photo", 2000, 1000)

    @Test fun `paints in the place that was touched`() = runDesktopComposeUiTest(900, 1200) {
        var strokes by mutableStateOf(emptyList<BrushStroke>())
        var closed = false
        setContent {
            DroidThingsTheme(true) { MaskEditor(File("x"), source, GenerationConfig("m", 512, 512), strokes, { strokes = it }, { closed = true }) }
        }
        onNodeWithText("Undo").assertIsNotEnabled()
        val canvas = onNodeWithContentDescription("Paint here")
        canvas.performTouchInput {
            down(Offset(width * 0.25f, height * 0.5f))
            for (step in 1..20) moveTo(Offset(width * (0.25f + 0.025f * step), height * 0.5f))
            up()
        }
        canvas.performTouchInput { click(Offset(width * 0.5f, height * 0.1f)) }
        assertEquals(listOf(false, true), strokes.map { it.points.size == 2 })
        // The new image shows columns 500 to 1500 of the source.
        val (x, y) = strokes[0].points
        assertTrue(abs(x - 750) < 3 && abs(y - 500) < 3, "$x, $y")
        val mask = Mask.of(strokes, Crop(2000, 1000, 512, 512))
        fun at(x: Double, y: Double) = mask.painted[(y * 512).toInt() * 512 + (x * 512).toInt()]
        assertTrue(at(0.25, 0.5) && at(0.5, 0.5) && at(0.74, 0.5) && at(0.5, 0.1))
        assertTrue(!at(0.1, 0.5) && !at(0.9, 0.5) && !at(0.5, 0.3))
        onNodeWithText("Undo").performClick()
        assertEquals(1, strokes.size)
        onNodeWithText("Clear").performClick()
        assertEquals(0, strokes.size)
        onNodeWithText("Done").performClick()
        assertTrue(closed)
    }

    @Test fun `the mask goes with its source image`() = runDesktopComposeUiTest(900, 1600) {
        val stroke = BrushStroke(listOf(1f, 2.5f), 30f)
        var draft by mutableStateOf(Draft("a cat", config = GenerationConfig("m"), source = source, mask = listOf(stroke)))
        assertEquals(draft, Json.decodeFromString<Draft>(Json.encodeToString(draft)))
        setContent {
            DroidThingsTheme(true) { Surface(Modifier.fillMaxSize()) {
                CreateScreen(CreateState(draft, Connection.NotSetUp), CreateActions(edit = { change -> draft = change(draft) }))
            } }
        }
        onNodeWithText("Only what you painted").assertExists()
        assertEquals(listOf(1f, 0.6f, 0.3f), listOf(draft, draft.copy(mask = emptyList()), draft.copy(strength = 0.3f)).map { it.strengthFor(false) })
        onNodeWithContentDescription("Change the whole image").performClick()
        assertEquals(emptyList(), draft.mask)
        draft = draft.copy(mask = listOf(stroke))
        onNodeWithContentDescription("Remove the source image").performClick()
        assertEquals(emptyList(), draft.mask)
        onNodeWithText("Area to change").assertDoesNotExist()
    }
}
