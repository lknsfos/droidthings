package biz.qbsystems.droidthings

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runDesktopComposeUiTest
import biz.qbsystems.droidthings.core.GenerationConfig
import biz.qbsystems.droidthings.ui.Collections
import biz.qbsystems.droidthings.ui.DroidThingsTheme
import biz.qbsystems.droidthings.ui.GalleryScreen
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class CollectionsTest {
    private val image = GalleryItem("a", 0, "A paper boat", "", "Z Image", GenerationConfig("z.ckpt"), 1, 64, 64)

    @Test fun `an image goes into a new collection, which gets another name`() = runDesktopComposeUiTest(1080, 820) {
        val file = Files.createTempDirectory("droidthings").resolve("settings.json").toFile()
        val store = CollectionStore(SettingsStore(FileStorage(file)))
        setContent {
            val all by store.all.collectAsState()
            var selected by remember { mutableStateOf<String?>(null) }
            DroidThingsTheme(true) {
                Surface(Modifier.fillMaxSize()) {
                    GalleryScreen(
                        listOf(image), { File("x") }, false, {}, {},
                        collections = Collections(all, selected, { selected = it }, store::toggle, store::create, store::rename, store::remove),
                    )
                }
            }
        }
        onNodeWithText("A paper boat").performClick()
        onNodeWithText("Collections").performClick()
        onNode(hasSetTextAction()).performTextInput("Boats")
        onNodeWithText("Add").performClick()
        // Without a press on Add the name counts as well. A name that exists makes no second collection.
        onNode(hasSetTextAction()).performTextInput(" boats ")
        onNodeWithText("Done").performClick()
        onNodeWithText("Boats").performClick()
        onNodeWithContentDescription("Change this collection").performClick()
        onNodeWithText("Rename").performClick()
        onNode(hasSetTextAction()).performTextReplacement("Ships")
        onNodeWithText("Save").performClick()
        waitForIdle()

        val again = CollectionStore(SettingsStore(FileStorage(file)))
        assertEquals(listOf("Favorites" to emptySet(), "Ships" to setOf("a")), again.all.value.map { it.name to it.items })
    }
}
