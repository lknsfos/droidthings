package biz.qbsystems.droidthings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runDesktopComposeUiTest
import biz.qbsystems.droidthings.core.Catalog
import biz.qbsystems.droidthings.core.GenerationConfig
import biz.qbsystems.droidthings.core.LoraInfo
import biz.qbsystems.droidthings.core.LoraSetting
import biz.qbsystems.droidthings.ui.CreateActions
import biz.qbsystems.droidthings.ui.CreateState
import biz.qbsystems.droidthings.ui.DroidThingsTheme
import biz.qbsystems.droidthings.ui.SettingsPanel
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class TriggerWordsTest {
    @Test fun `adds only what is missing`() {
        assertEquals("ink style, sumi-e, a pink car", "a pink car".withTriggerWords("ink style, sumi-e"))
        assertEquals("sumi-e, a car, Ink Style", "a car, Ink Style".withTriggerWords("ink style,sumi-e, "))
        assertEquals("ink, a pink car", "a pink car".withTriggerWords("ink"))
        assertEquals("ink", "".withTriggerWords("ink, INK"))
        assertTrue("an INK drawing".hasTriggerWords("ink"))
        assertFalse("a pink car".hasTriggerWords("ink"))
        assertEquals("a cat", "a cat".withTriggerWords(" , "))
    }

    @Test fun `typed words are kept after a restart`() {
        val file = Files.createTempDirectory("droidthings").resolve("settings.json").toFile()
        SettingsStore(FileStorage(file)).triggerWords = mapOf("a.ckpt" to "one, two")
        assertEquals(mapOf("a.ckpt" to "one, two"), SettingsStore(FileStorage(file)).triggerWords)
    }

    @Test fun `types words for one LoRA and adds those of another`() = runDesktopComposeUiTest(900, 1400) {
        val config = GenerationConfig("m.ckpt", loras = listOf(LoraSetting("ink.ckpt"), LoraSetting("fog.ckpt")))
        val catalog = Catalog(loras = listOf(LoraInfo("ink.ckpt", "Ink", null, 1f, triggerWords = "sumi-e"), LoraInfo("fog.ckpt", "Fog", null, 1f)))
        var state by mutableStateOf(CreateState(Draft("a cat", config = config), Connection.NotSetUp, catalog))
        val actions = CreateActions(
            edit = { change -> state = state.copy(draft = change(state.draft)) },
            setTriggerWords = { file, words -> state = state.copy(typedTriggerWords = state.typedTriggerWords + (file to words)) },
        )
        setContent { DroidThingsTheme(true) { Surface(Modifier.fillMaxSize()) { Column { SettingsPanel(state, actions) } } } }
        onNodeWithText("Add to prompt").performClick()
        assertEquals("sumi-e, a cat", state.draft.prompt)
        onNodeWithText("In the prompt").assertIsNotEnabled()
        onNodeWithText("Set trigger words").performClick()
        onNode(hasSetTextAction() and androidx.compose.ui.test.hasText("Trigger words")).performTextReplacement("thick fog")
        onNodeWithText("Save").performClick()
        onNodeWithText("Add to prompt").performClick()
        assertEquals("thick fog, sumi-e, a cat", state.draft.prompt)
    }
}
