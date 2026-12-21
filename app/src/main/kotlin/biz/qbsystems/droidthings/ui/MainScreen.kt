package biz.qbsystems.droidthings.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import biz.qbsystems.droidthings.Connection
import biz.qbsystems.droidthings.MainViewModel
import biz.qbsystems.droidthings.R
import biz.qbsystems.droidthings.core.Catalog

enum class Tab(val label: String, val icon: Int) {
    CREATE("Create", R.drawable.ic_create),
    QUEUE("Queue", R.drawable.ic_queue),
    GALLERY("Gallery", R.drawable.ic_gallery),
    SERVER("Mac", R.drawable.ic_computer),
}

@Composable
fun MainScreen(viewModel: MainViewModel, onGenerate: () -> Unit) = DroidThingsTheme {
    val context = LocalContext.current
    val address by viewModel.server.address.collectAsStateWithLifecycle()
    val connection by viewModel.server.connection.collectAsStateWithLifecycle()
    val draft by viewModel.draft.collectAsStateWithLifecycle()
    val running by viewModel.generator.running.collectAsStateWithLifecycle()
    val queue by viewModel.generator.queue.collectAsStateWithLifecycle()
    val info by viewModel.server.info.collectAsStateWithLifecycle()
    val tab by viewModel.tab.collectAsStateWithLifecycle()
    val asGrid by viewModel.galleryAsGrid.collectAsStateWithLifecycle()
    val crash by viewModel.crash.collectAsStateWithLifecycle()
    val items by viewModel.gallery.items.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()

    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    val open = items.find { it.id == openId }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            viewModel.messageShown()
        }
    }
    BackHandler(enabled = tab != Tab.CREATE && address != null) { viewModel.openTab(Tab.CREATE) }

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            bottomBar = { TabBar(tab, queue.size, viewModel::openTab) },
        ) { padding ->
            val modifier = Modifier.padding(padding).fillMaxSize()
            when (tab) {
                Tab.CREATE -> CreateScreen(
                    state = CreateState(
                        draft = draft,
                        connection = connection,
                        catalog = info?.catalog ?: Catalog(),
                        hasServer = address != null,
                        running = running,
                        waiting = queue.count { it.error == null && it.id != running?.id },
                    ),
                    actions = CreateActions(
                        edit = viewModel::edit,
                        editConfig = viewModel::editConfig,
                        selectModel = viewModel::selectModel,
                        resetModel = viewModel::resetModel,
                        typeModel = viewModel::typeModel,
                        generate = onGenerate,
                        openQueue = { viewModel.openTab(Tab.QUEUE) },
                        openServer = { viewModel.openTab(Tab.SERVER) },
                    ),
                    modifier = modifier,
                )
                Tab.QUEUE -> QueueScreen(
                    queue, running, viewModel.generator::remove, viewModel.generator::retry,
                    viewModel.generator::resume, viewModel.generator::clear, modifier,
                )
                Tab.GALLERY -> GalleryScreen(
                    items, viewModel.gallery::file, asGrid, viewModel::showGalleryAsGrid, { openId = it.id }, modifier,
                )
                Tab.SERVER -> ServerScreen(address, connection, viewModel::connect, modifier, crash, viewModel::dismissCrash)
            }
        }
        if (open != null) {
            BackHandler { openId = null }
            ImageScreen(
                item = open,
                file = viewModel.gallery.file(open),
                onClose = { openId = null },
                onSave = { viewModel.saveToPhotos(open) },
                onShare = { context.startActivity(viewModel.gallery.shareIntent(open)) },
                onReuse = {
                    viewModel.reuse(open)
                    openId = null
                    viewModel.openTab(Tab.CREATE)
                },
                onDelete = {
                    openId = null
                    viewModel.delete(open)
                },
            )
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
fun TabBar(selected: Tab, queued: Int, onSelect: (Tab) -> Unit) = NavigationBar {
    for (tab in Tab.entries) {
        NavigationBarItem(
            selected = tab == selected,
            onClick = { onSelect(tab) },
            icon = {
                BadgedBox({ if (tab == Tab.QUEUE && queued > 0) Badge { Text("$queued") } }) {
                    Icon(painterResource(tab.icon), contentDescription = null)
                }
            },
            label = { Text(tab.label) },
        )
    }
}

fun Connection.shortLabel(): String = when (this) {
    Connection.NotSetUp -> "Not connected"
    Connection.Connecting -> "Connecting"
    is Connection.Connected -> "Connected"
    is Connection.Failed -> "Can't connect"
}
