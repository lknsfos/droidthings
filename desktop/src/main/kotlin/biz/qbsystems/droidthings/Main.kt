package biz.qbsystems.droidthings

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.awt.awtEventOrNull
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import biz.qbsystems.droidthings.ui.DroidThingsTheme
import biz.qbsystems.droidthings.ui.MainScreen
import biz.qbsystems.droidthings.ui.Tab
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import java.awt.Dimension
import java.awt.event.KeyEvent
import java.io.File
import java.nio.channels.FileLock
import javax.imageio.ImageIO
import javax.swing.JOptionPane

private const val WINDOW = "window"

/** Kept here so that it is not garbage collected, which would let a second copy start. */
private var lock: FileLock? = null

fun main() {
    val wayland = startWayland()
    val folder = dataFolder(System.getProperty("os.name"), System::getenv, System.getProperty("user.home"))
    createPrivate(folder)
    lock = lock(folder)
    if (lock == null) {
        JOptionPane.showMessageDialog(null, "DroidThings is already open.", "DroidThings", JOptionPane.INFORMATION_MESSAGE)
        return
    }

    val platform = DesktopPlatform()
    val storage = FileStorage(File(folder, "settings.json"))
    val services = Services(
        platform, storage, folder, File(folder, "cache"), CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    )
    val version = System.getProperty("jpackage.app-version") ?: "dev"
    services.crashes.install("DroidThings $version, ${System.getProperty("os.name")} ${System.getProperty("os.version")}")
    val viewModel = MainViewModel(services)
    viewModel.server.refresh()

    application {
        val saved = remember { storage.read(WINDOW)?.split(' ').orEmpty() }
        val asked = remember {
            DpSize((saved.getOrNull(0)?.toIntOrNull() ?: 1080).dp, (saved.getOrNull(1)?.toIntOrNull() ?: 820).dp)
        }
        val state = rememberWindowState(
            placement = if (saved.getOrNull(2) == "max") WindowPlacement.Maximized else WindowPlacement.Floating,
            size = asked,
        )
        var opened by remember { mutableStateOf(asked) }
        var confirmQuit by remember { mutableStateOf(false) }
        val icon = remember {
            BitmapPainter(ImageIO.read(DesktopPlatform::class.java.getResource("/icon.png")).toComposeImageBitmap())
        }

        fun quit() {
            val maximized = state.placement != WindowPlacement.Floating
            // The size of a maximized window is not worth remembering. Neither is one nobody changed: some
            // Linux desktops open windows a little smaller than asked, so it would shrink on every start.
            val size = if (maximized || state.size == opened) asked else state.size
            storage.write(WINDOW, "${size.width.value.toInt()} ${size.height.value.toInt()}" + if (maximized) " max" else "")
            services.settings.draft = viewModel.draft.value
            services.generator.pause()
            exitApplication()
        }

        fun onKey(event: KeyEvent?): Boolean = when {
            event?.id != KeyEvent.KEY_PRESSED -> false
            event.keyCode == KeyEvent.VK_ESCAPE -> platform.back()
            event.isControlDown && event.keyCode == KeyEvent.VK_ENTER -> {
                val ready = viewModel.tab.value == Tab.CREATE && viewModel.server.address.value != null && viewModel.draft.value.isReady
                if (ready) viewModel.generate()
                ready
            }
            else -> false
        }

        fun close() {
            if (viewModel.generator.running.value != null) confirmQuit = true else quit()
        }

        @Composable
        fun Content() {
            LaunchedEffect(Unit) {
                delay(1000)
                opened = state.size
            }
            MainScreen(viewModel, wide = state.size.width >= 700.dp || state.placement != WindowPlacement.Floating) { viewModel.generate() }
            if (confirmQuit) DroidThingsTheme {
                AlertDialog(
                    onDismissRequest = { confirmQuit = false },
                    title = { Text("Quit while an image is being made?") },
                    text = { Text("The Mac stops this image. The job stays in the queue, and you can resume it next time.") },
                    confirmButton = { TextButton(::quit) { Text("Quit") } },
                    dismissButton = { TextButton({ confirmQuit = false }) { Text("Keep working") } },
                )
            }
        }

        val minimum = Dimension(420, 560)
        if (wayland) WaylandWindow(
            ::close, state, "DroidThings", minimum, onPreviewKeyEvent = { it.isControlDown && onKey(it) }, onKeyEvent = ::onKey,
            onOpen = { platform.window = it },
        ) { Content() }
        else Window(
            onCloseRequest = ::close, state = state, title = "DroidThings", icon = icon,
            onPreviewKeyEvent = { it.isCtrlPressed && onKey(it.awtEventOrNull) }, onKeyEvent = { onKey(it.awtEventOrNull) },
        ) {
            platform.window = window
            window.minimumSize = minimum
            Content()
        }
    }
}
