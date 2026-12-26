package biz.qbsystems.droidthings.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import biz.qbsystems.droidthings.Connection
import biz.qbsystems.droidthings.GalleryItem
import biz.qbsystems.droidthings.ImagePicker
import biz.qbsystems.droidthings.MainViewModel
import biz.qbsystems.droidthings.settingsText
import biz.qbsystems.droidthings.readableFile
import biz.qbsystems.droidthings.Draft
import biz.qbsystems.droidthings.core.Catalog
import biz.qbsystems.droidthings.core.OnlineLora

enum class Tab(val label: String, val icon: ImageVector) {
    CREATE("Create", AppIcons.Create),
    QUEUE("Queue", AppIcons.Queue),
    GALLERY("Gallery", AppIcons.Gallery),
    SERVER("Mac", AppIcons.Computer),
}

/** [wide] puts the tabs on the left and keeps forms at a readable width. */
@Composable
fun MainScreen(viewModel: MainViewModel, wide: Boolean = false, onImport: (OnlineLora) -> Unit = viewModel.imports::add, onGenerate: () -> Unit) = DroidThingsTheme {
    val platform = viewModel.platform
    val address by viewModel.server.address.collectAsStateWithLifecycle()
    val connection by viewModel.server.connection.collectAsStateWithLifecycle()
    val draft by viewModel.draft.collectAsStateWithLifecycle()
    val running by viewModel.generator.running.collectAsStateWithLifecycle()
    val queue by viewModel.generator.queue.collectAsStateWithLifecycle()
    val info by viewModel.server.info.collectAsStateWithLifecycle()
    val tab by viewModel.tab.collectAsStateWithLifecycle()
    val asGrid by viewModel.galleryAsGrid.collectAsStateWithLifecycle()
    val blur by viewModel.blurImages.collectAsStateWithLifecycle()
    val queuePreview by viewModel.queuePreview.collectAsStateWithLifecycle()
    val importing by viewModel.imports.state.collectAsStateWithLifecycle()
    val triggerWords by viewModel.triggerWords.collectAsStateWithLifecycle()
    val crash by viewModel.crash.collectAsStateWithLifecycle()
    val items by viewModel.gallery.items.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()

    val collectionList by viewModel.collections.all.collectAsStateWithLifecycle()
    val collection by viewModel.collection.collectAsStateWithLifecycle()
    val collections = viewModel.collections.let {
        Collections(collectionList, collection, viewModel::showCollection, it::toggle, it::create, it::rename, it::remove)
    }

    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    val open = items.find { it.id == openId }
    var choosing by rememberSaveable { mutableStateOf(false) }
    val backgroundHint by viewModel.backgroundHint.collectAsStateWithLifecycle()
    val allowBackground = platform.allowBackground()
    val pickers = platform.imagePickers(viewModel::startFrom)
    val snackbar = remember { SnackbarHostState() }

    fun reuse(item: GalleryItem) {
        viewModel.reuse(item)
        openId = null
        viewModel.openTab(Tab.CREATE)
    }

    fun startFrom(item: GalleryItem) {
        viewModel.startFrom(item)
        openId = null
        viewModel.openTab(Tab.CREATE)
    }

    fun loraName(file: String) = info?.catalog?.loras?.find { it.file == file }?.name ?: readableFile(file)
    fun GalleryItem.settings() = settingsText(prompt, negativePrompt, config, seed)
    fun Draft.settings() = settingsText(prompt, negativePrompt, config, seed)

    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            viewModel.messageShown()
        }
    }
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { viewModel.watchServer() } }
    platform.BackHandler(enabled = open == null && !choosing && tab != Tab.CREATE && address != null) { viewModel.openTab(Tab.CREATE) }

    CompositionLocalProvider(
        LocalBlur provides Blur(blur, viewModel::blurImages), LocalPicking provides platform.picking,
    ) { Box(Modifier.fillMaxSize()) {
        Scaffold(
            bottomBar = { if (!wide) TabBar(tab, queue.size, viewModel::openTab) },
        ) { padding ->
            Row(Modifier.padding(padding).fillMaxSize()) {
                if (wide) TabRail(tab, queue.size, viewModel::openTab)
                val full = Modifier.weight(1f).fillMaxHeight()
                val form = if (wide) full.wrapContentWidth().widthIn(max = 760.dp).fillMaxWidth() else full
                when (tab) {
                    Tab.CREATE -> CreateScreen(
                        state = CreateState(
                            draft = draft,
                            connection = connection,
                            catalog = info?.catalog ?: Catalog(),
                            hasServer = address != null,
                            running = running,
                            waiting = queue.count { it.error == null && it.id != running?.id },
                            backgroundLimited = backgroundHint && allowBackground != null,
                            typedTriggerWords = triggerWords,
                            importing = importing,
                        ),
                        actions = CreateActions(
                            edit = viewModel::edit,
                            editConfig = viewModel::editConfig,
                            selectModel = viewModel::selectModel,
                            resetModel = viewModel::resetModel,
                            typeModel = viewModel::typeModel,
                            browse = viewModel::checkServer,
                            setTriggerWords = viewModel::setTriggerWords,
                            getLora = { viewModel.imports.open() },
                            stopImport = viewModel.imports::cancel,
                            closeImportFailure = viewModel.imports::closeFailure,
                            generate = onGenerate,
                            pasteSettings = viewModel::pasteSettings,
                            copySettings = { viewModel.copyText(draft.settings()) },
                            copyText = viewModel::copyText,
                            shareSettings = platform.shareText?.let { share -> { share(draft.settings()) } },
                            imagePickers = pickers + ImagePicker("From the DroidThings gallery", AppIcons.Grid) { choosing = true },
                            sourceFile = viewModel.sources::file,
                            openQueue = { viewModel.openTab(Tab.QUEUE) },
                            openServer = { viewModel.openTab(Tab.SERVER) },
                            allowBackground = { allowBackground?.invoke() },
                            closeBackgroundHint = viewModel::closeBackgroundHint,
                        ),
                        modifier = form,
                    )
                    Tab.QUEUE -> QueueScreen(
                        queue, running, viewModel.generator::remove, viewModel.generator::retry,
                        viewModel.generator::resume, viewModel.generator::clear, queuePreview, viewModel::showQueuePreview, form,
                    )
                    Tab.GALLERY -> GalleryScreen(
                        items, viewModel.gallery::file, asGrid, viewModel::showGalleryAsGrid, { openId = it.id }, full,
                        onReuse = ::reuse, onStart = ::startFrom, loraName = ::loraName, collections = collections,
                        onCopySettings = { viewModel.copyText(it.settings()) },
                        onShareSettings = platform.shareText?.let { share -> { share(it.settings()) } },
                        onCopyText = viewModel::copyText,
                    )
                    Tab.SERVER -> ServerScreen(address, connection, viewModel::connect, form, platform::discoverServers, importing.hasKey, viewModel.imports::setKey) {
                        crash?.let { CrashCard(platform.actions.shareReport, { viewModel.shareReport(it) }, viewModel::dismissCrash) }
                    }
                }
            }
        }
        if (choosing) {
            platform.BackHandler(true) { choosing = false }
            Surface(Modifier.fillMaxSize()) {
                GalleryScreen(
                    items, viewModel.gallery::file, asGrid, viewModel::showGalleryAsGrid,
                    onOpen = {
                        choosing = false
                        viewModel.startFrom(it)
                    },
                    modifier = Modifier.safeDrawingPadding(),
                    loraName = ::loraName,
                    collections = collections,
                    onCopyText = viewModel::copyText,
                    onCancel = { choosing = false },
                )
            }
        }
        if (open != null) {
            platform.BackHandler(true) { openId = null }
            ImageScreen(
                item = open,
                file = viewModel.gallery.file(open),
                actions = platform.actions,
                onClose = { openId = null },
                onSave = { viewModel.save(open) },
                onShare = { viewModel.share(open) },
                onReuse = { reuse(open) },
                onStart = { startFrom(open) },
                onDelete = {
                    openId = null
                    viewModel.delete(open)
                },
                loraName = ::loraName,
                collections = collections,
                onCopySettings = { viewModel.copyText(open.settings()) },
                onShareSettings = platform.shareText?.let { share -> { share(open.settings()) } },
                onCopyText = viewModel::copyText,
            )
        }
        if (importing.open) CivitaiDialog(
            importing, viewModel.imports::look, viewModel.imports::forgetFound, onImport, viewModel.imports::setKey, viewModel.imports::close,
        )
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    } }
}

@Composable
fun TabBar(selected: Tab, queued: Int, onSelect: (Tab) -> Unit) = NavigationBar {
    for (tab in Tab.entries) {
        NavigationBarItem(
            selected = tab == selected,
            onClick = { onSelect(tab) },
            icon = { TabIcon(tab, queued) },
            label = { Text(tab.label) },
        )
    }
}

@Composable
private fun TabRail(selected: Tab, queued: Int, onSelect: (Tab) -> Unit) = NavigationRail(
    containerColor = MaterialTheme.colorScheme.surfaceContainer,
) {
    Spacer(Modifier.height(8.dp))
    for (tab in Tab.entries) {
        NavigationRailItem(
            selected = tab == selected,
            onClick = { onSelect(tab) },
            icon = { TabIcon(tab, queued) },
            label = { Text(tab.label) },
        )
    }
}

@Composable
private fun TabIcon(tab: Tab, queued: Int) = BadgedBox({ if (tab == Tab.QUEUE && queued > 0) Badge { Text("$queued") } }) {
    Icon(tab.icon, contentDescription = null)
}

fun Connection.shortLabel(): String = when (this) {
    Connection.NotSetUp -> "Not connected"
    Connection.Connecting -> "Connecting"
    is Connection.Connected -> "Connected"
    is Connection.Failed -> "Can't connect"
}
