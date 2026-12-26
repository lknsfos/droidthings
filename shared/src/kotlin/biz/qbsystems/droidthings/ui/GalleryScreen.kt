package biz.qbsystems.droidthings.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import biz.qbsystems.droidthings.GalleryItem
import biz.qbsystems.droidthings.ImageActions
import biz.qbsystems.droidthings.core.GenerationConfig
import biz.qbsystems.droidthings.core.Sampler
import biz.qbsystems.droidthings.durationText
import biz.qbsystems.droidthings.readableFile
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlin.math.exp

@Composable
fun GalleryScreen(
    items: List<GalleryItem>, file: (GalleryItem) -> File, asGrid: Boolean, onAsGrid: (Boolean) -> Unit,
    onOpen: (GalleryItem) -> Unit, modifier: Modifier = Modifier,
    onReuse: (GalleryItem) -> Unit = {}, onStart: (GalleryItem) -> Unit = {},
    loraName: (String) -> String = ::readableFile, onCopySettings: (GalleryItem) -> Unit = {},
    /** Null where text can only be copied. */
    onShareSettings: ((GalleryItem) -> Unit)? = null,
    onCopyText: (String) -> Unit = {},
    collections: Collections = Collections(),
    /** Set when an image is being chosen for the Create screen. */
    onCancel: (() -> Unit)? = null,
) {
    val shown = collections.current?.let { current -> items.filter { it.id in current.items } } ?: items
    var sorting by remember { mutableStateOf<GalleryItem?>(null) }
    sorting?.let { CollectionsDialog(it, collections) { sorting = null } }
    Column(modifier.padding(horizontal = 16.dp)) {
        Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onCancel != null) IconButton(onCancel) { Icon(AppIcons.Back, "Back") }
            Text(if (onCancel == null) "Gallery" else "Choose an image", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            if (onCancel == null) CollectionMenu(collections)
            BlurButton()
            ViewButton(AppIcons.List, "Show as list", !asGrid) { onAsGrid(false) }
            ViewButton(AppIcons.Grid, "Show as thumbnails", asGrid) { onAsGrid(true) }
        }
        if (items.isNotEmpty() && collections.all.isNotEmpty()) CollectionChips(collections, editable = onCancel == null)
        when {
            items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Images you make are kept here.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            shown.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Nothing here yet. Open an image under All and add it.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            asGrid -> LazyVerticalGrid(
                columns = GridCells.Adaptive(110.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp),
            ) {
                items(shown, key = { it.id }) { item ->
                    Box {
                        Thumbnail(item, file(item), Modifier.aspectRatio(1f).clickable { onOpen(item) })
                        if (collections.isFavorite(item)) Icon(
                            AppIcons.StarFilled, "Favorite",
                            Modifier.align(Alignment.TopEnd).padding(5.dp).background(Color.Black.copy(alpha = 0.55f), CircleShape)
                                .padding(4.dp).size(12.dp),
                            tint = Color.White,
                        )
                    }
                }
            }
            else -> {
                var expanded by rememberSaveable { mutableStateOf<String?>(null) }
                LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
                    items(shown, key = { it.id }) { item ->
                        GalleryRow(
                            item, file(item), item.id == expanded, loraName, { expanded = if (expanded == item.id) null else item.id },
                            onCopyText = onCopyText,
                            mark = { if (onCancel == null && collections.all.isNotEmpty()) FavoriteButton(item, collections) },
                        ) {
                            if (onCancel == null) {
                                RowAction("Open image") { onOpen(item) }
                                RowAction("Use these settings") { onReuse(item) }
                                RowAction("Start from this image") { onStart(item) }
                                if (collections.all.isNotEmpty()) RowAction("Collections") { sorting = item }
                                RowAction("Copy settings") { onCopySettings(item) }
                                onShareSettings?.let { share -> RowAction("Share settings") { share(item) } }
                            } else RowAction("Use this image") { onOpen(item) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ViewButton(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit) = IconToggleButton(selected, { onClick() }) {
    Icon(
        icon, label,
        tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun Thumbnail(item: GalleryItem, file: File, modifier: Modifier) = Picture(
    file, item.prompt, ContentScale.Crop,
    Modifier.clip(MaterialTheme.shapes.extraSmall).background(MaterialTheme.colorScheme.surfaceContainer).then(modifier),
)

/** One plain line. The icon stays too small to make out, and the details open on a tap. */
@Composable
private fun GalleryRow(
    item: GalleryItem, file: File, expanded: Boolean, loraName: (String) -> String, onToggle: () -> Unit,
    onCopyText: (String) -> Unit, mark: @Composable () -> Unit, actions: @Composable () -> Unit,
) = Column(
    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable(onClick = onToggle),
) {
    Row(Modifier.heightIn(min = 48.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Thumbnail(item, file, Modifier.size(24.dp))
        Spacer(Modifier.width(12.dp))
        Text(
            item.prompt, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
            maxLines = if (expanded) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis,
        )
        if (expanded && item.prompt.isNotBlank()) CopyButton("Copy prompt") { onCopyText(item.prompt) }
        mark()
    }
    if (expanded) {
        if (item.negativePrompt.isNotBlank()) NegativePrompt(item, onCopyText, Modifier.padding(start = 36.dp))
        Column(Modifier.padding(start = 36.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val config = item.config
            for (line in listOfNotNull(
                item.modelName,
                config.loraLine(loraName),
                "${item.width} × ${item.height} · ${config.steps} steps · guidance ${config.guidanceScale.short()}",
                item.sourceLine(),
                "${Sampler.of(config.sampler).label} · seed ${item.seed}",
                item.took?.let { "Made in ${durationText(it)}" },
                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(item.createdAt)),
            )) {
                Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) { actions() }
    }
}

@Composable
private fun RowAction(label: String, onClick: () -> Unit) =
    TextButton(onClick, contentPadding = PaddingValues(0.dp)) { Text(label) }

@Composable
private fun NegativePrompt(item: GalleryItem, onCopyText: (String) -> Unit, modifier: Modifier = Modifier) =
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(
            "Negative: ${item.negativePrompt}", Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        CopyButton("Copy negative prompt") { onCopyText(item.negativePrompt) }
    }

/** Every LoRA with its weight, or null without any. */
private fun GenerationConfig.loraLine(name: (String) -> String) =
    loras.takeIf { it.isNotEmpty() }?.joinToString(prefix = "LoRA: ") { "${name(it.file)} (${it.weight.short()})" }

private fun GalleryItem.sourceLine() =
    if (source == null) null else (if (mask.isEmpty()) "From an image" else "Part of an image") + strength?.let { " · change ${it.percent()}" }.orEmpty()

@Composable
fun ImageScreen(
    item: GalleryItem, file: File, actions: ImageActions, onClose: () -> Unit, onSave: () -> Unit, onShare: () -> Unit,
    onReuse: () -> Unit, onStart: () -> Unit, onDelete: () -> Unit, loraName: (String) -> String = ::readableFile,
    onCopySettings: () -> Unit = {}, onShareSettings: (() -> Unit)? = null, collections: Collections = Collections(),
    onCopyText: (String) -> Unit = {},
) = Surface(Modifier.fillMaxSize()) {
    var sorting by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var zoom by remember(item.id) { mutableFloatStateOf(1f) }
    var pan by remember(item.id) { mutableStateOf(Offset.Zero) }
    val transform = rememberTransformableState { zoomChange, panChange, _ ->
        zoom = (zoom * zoomChange).coerceIn(1f, 6f)
        pan = if (zoom == 1f) Offset.Zero else pan + panChange
    }

    Column(Modifier.safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(4.dp)) {
            IconButton(onClose) { Icon(AppIcons.Back, "Back") }
            Spacer(Modifier.weight(1f))
            BlurButton()
            if (collections.all.isNotEmpty()) {
                FavoriteButton(item, collections)
                IconButton({ sorting = true }) { Icon(AppIcons.Folder, "Collections") }
            }
            IconButton(onSave) { Icon(AppIcons.Save, actions.save) }
            IconButton(onShare) { Icon(actions.shareIcon, actions.share) }
            IconButton({ confirmDelete = true }) { Icon(AppIcons.Delete, "Delete") }
        }
        Box(
            Modifier.weight(1f).fillMaxWidth().clipToBounds().transformable(transform).pointerInput(item.id) {
                // The mouse wheel zooms on a computer.
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type != PointerEventType.Scroll) continue
                        zoom = (zoom * exp(-event.changes.first().scrollDelta.y * 0.15f)).coerceIn(1f, 6f)
                        if (zoom == 1f) pan = Offset.Zero
                    }
                }
            },
            contentAlignment = Alignment.Center,
        ) {
            Picture(
                file, item.prompt, ContentScale.Fit,
                Modifier.fillMaxSize().graphicsLayer {
                    scaleX = zoom
                    scaleY = zoom
                    translationX = pan.x
                    translationY = pan.y
                },
            )
        }
        Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)) {
            SelectionContainer {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(item.prompt, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        if (item.prompt.isNotBlank()) CopyButton("Copy prompt") { onCopyText(item.prompt) }
                    }
                    if (item.negativePrompt.isNotBlank()) NegativePrompt(item, onCopyText)
                    Text(
                        "${item.modelName} · ${item.width} × ${item.height} · ${item.config.steps} steps · " +
                            "guidance ${item.config.guidanceScale.short()} · ${Sampler.of(item.config.sampler).label} · seed ${item.seed}" +
                            item.sourceLine()?.let { " · $it" }.orEmpty() +
                            item.took?.let { " · made in ${durationText(it)}" }.orEmpty(),
                        Modifier.padding(top = 6.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    item.config.loraLine(loraName)?.let {
                        Text(
                            it, Modifier.padding(top = 6.dp),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                RowAction("Copy settings", onCopySettings)
                onShareSettings?.let { RowAction("Share settings", it) }
            }
        }
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val tight = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
            OutlinedButton(onReuse, Modifier.weight(1f), contentPadding = tight) { Text("Use these settings", maxLines = 1) }
            Button(onStart, Modifier.weight(1f), contentPadding = tight) { Text("Start from this image", maxLines = 1) }
        }
    }
    if (sorting) CollectionsDialog(item, collections) { sorting = false }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this image?") },
            text = { Text("It will be removed from DroidThings. Copies you saved elsewhere stay.") },
            confirmButton = { TextButton(onDelete) { Text("Delete") } },
            dismissButton = { TextButton({ confirmDelete = false }) { Text("Keep") } },
        )
    }
}
