package biz.qbsystems.droidthings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.awt.ComposePanel
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import kotlinx.coroutines.awaitCancellation
import java.awt.Dimension
import java.awt.EventQueue
import java.awt.Frame
import java.awt.KeyEventDispatcher
import java.awt.KeyEventPostProcessor
import java.awt.KeyboardFocusManager
import java.awt.Toolkit
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.KeyEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.io.File
import javax.swing.JFrame
import kotlin.system.exitProcess

/** Set to 1 to go through X11, should Wayland give trouble. */
internal const val FORCE_X11 = "DROIDTHINGS_X11"

internal fun wantsWayland(os: String, environment: (String) -> String?) =
    os == "Linux" && !environment("WAYLAND_DISPLAY").isNullOrEmpty() && environment(FORCE_X11).isNullOrEmpty()

/**
 * Draws to Wayland directly if possible. Through X11, the desktop would enlarge the picture on a scaled
 * screen, which looks blurry. Only JetBrains' Java can do this. Has to run before anything opens a window.
 */
internal fun startWayland(): Boolean {
    if (!wantsWayland(System.getProperty("os.name"), System::getenv)) return false
    if (runCatching { Class.forName("sun.awt.wl.WLToolkit", false, null) }.isFailure) return false
    System.setProperty("awt.toolkit.name", "WLToolkit")
    // The name of the .desktop file, from which the desktop takes the icon.
    System.setProperty("awt.app.id", "droidthings")
    // Compose can only draw on an X11 window by itself. This way it hands its picture to Java.
    System.setProperty("compose.swing.render.on.graphics", "true")
    System.setProperty("skiko.renderApi", "SOFTWARE")
    try {
        Toolkit.getDefaultToolkit()
    } catch (e: Throwable) {
        // This desktop lacks something that Java needs. Java can't change its mind, so start again on X11.
        val self = ProcessHandle.current().info()
        val command = self.command().orElse(null) ?: throw e
        ProcessBuilder(listOf(command) + self.arguments().orElse(emptyArray())).inheritIO()
            .apply { environment()[FORCE_X11] = "1" }.start()
        exitProcess(0)
    }
    return true
}

internal val onWayland get() = System.getProperty("awt.toolkit.name") == "WLToolkit"

internal fun hasGtk() = !java.lang.Boolean.getBoolean("sun.awt.disableGtkFileDialogs") &&
    listOf("/usr/lib64", "/usr/lib", "/lib64", "/lib").map(::File)
        // Debian and Ubuntu keep libraries one folder deeper, such as x86_64-linux-gnu.
        .flatMap { listOf(it) + it.listFiles { file -> file.name.endsWith("-linux-gnu") }.orEmpty() }
        .any { File(it, "libgtk-3.so.0").exists() }

/** What Compose's own Window does, for Wayland. */
@Composable
internal fun WaylandWindow(
    onCloseRequest: () -> Unit, state: WindowState, title: String, minimum: Dimension,
    onPreviewKeyEvent: (KeyEvent) -> Boolean, onKeyEvent: (KeyEvent) -> Boolean, onOpen: (Frame) -> Unit,
    content: @Composable () -> Unit,
) {
    val close by rememberUpdatedState(onCloseRequest)
    val preview by rememberUpdatedState(onPreviewKeyEvent)
    val key by rememberUpdatedState(onKeyEvent)
    val latest by rememberUpdatedState(content)
    // The app ends as soon as nothing runs in it. This leaves with the window.
    LaunchedEffect(Unit) { awaitCancellation() }
    DisposableEffect(Unit) {
        val frame = JFrame(title)
        val panel = ComposePanel()
        fun remember() {
            state.placement = if (frame.extendedState and Frame.MAXIMIZED_BOTH != 0) WindowPlacement.Maximized else WindowPlacement.Floating
            state.size = DpSize(frame.width.dp, frame.height.dp)
        }
        val before = KeyEventDispatcher { preview(it) }
        val after = KeyEventPostProcessor { !it.isConsumed && key(it) }
        val keys = KeyboardFocusManager.getCurrentKeyboardFocusManager()
        keys.addKeyEventDispatcher(before)
        keys.addKeyEventPostProcessor(after)
        frame.apply {
            defaultCloseOperation = JFrame.DO_NOTHING_ON_CLOSE
            minimumSize = minimum
            setSize(state.size.width.value.toInt(), state.size.height.value.toInt())
            if (state.placement == WindowPlacement.Maximized) extendedState = Frame.MAXIMIZED_BOTH
            addWindowListener(object : WindowAdapter() {
                override fun windowClosing(e: WindowEvent) = close()
            })
            addWindowStateListener { remember() }
            addComponentListener(object : ComponentAdapter() {
                override fun componentResized(e: ComponentEvent) = remember()
            })
            contentPane.add(panel)
        }
        onOpen(frame)
        panel.setContent { latest() }
        // Compose is still building this window's parent, and showing the frame runs more of it.
        EventQueue.invokeLater {
            frame.isVisible = true
            panel.requestFocusInWindow()
        }
        onDispose {
            keys.removeKeyEventDispatcher(before)
            keys.removeKeyEventPostProcessor(after)
            frame.dispose()
        }
    }
}
