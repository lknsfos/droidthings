package biz.qbsystems.droidthings.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import biz.qbsystems.droidthings.GalleryItem
import biz.qbsystems.droidthings.R
import biz.qbsystems.droidthings.core.Sampler
import coil3.compose.AsyncImage
import java.io.File
import java.text.DateFormat
import java.util.Date

@Composable
fun GalleryScreen(
    items: List<GalleryItem>, file: (GalleryItem) -> File, asGrid: Boolean, onAsGrid: (Boolean) -> Unit,
    onOpen: (GalleryItem) -> Unit, modifier: Modifier = Modifier,
) {
    Column(modifier.padding(horizontal = 16.dp)) {
        Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Gallery", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            ViewButton(R.drawable.ic_list, "Show as list", !asGrid) { onAsGrid(false) }
            ViewButton(R.drawable.ic_grid, "Show as thumbnails", asGrid) { onAsGrid(true) }
        }
        when {
            items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Images you make are kept here.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            asGrid -> LazyVerticalGrid(
                columns = GridCells.Adaptive(110.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                items(items, key = { it.id }) { item ->
                    Thumbnail(item, file(item), Modifier.aspectRatio(1f).clickable { onOpen(item) })
                }
            }
            else -> LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
                items(items, key = { it.id }) { item -> GalleryRow(item, file(item)) { onOpen(item) } }
            }
        }
    }
}

@Composable
private fun ViewButton(icon: Int, label: String, selected: Boolean, onClick: () -> Unit) = IconToggleButton(selected, { onClick() }) {
    Icon(
        painterResource(icon), label,
        tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun Thumbnail(item: GalleryItem, file: File, modifier: Modifier) = AsyncImage(
    model = file,
    contentDescription = item.prompt,
    contentScale = ContentScale.Crop,
    modifier = Modifier.clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainer).then(modifier),
)

@Composable
private fun GalleryRow(item: GalleryItem, file: File, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable(onClick = onClick).padding(vertical = 8.dp),
) {
    Thumbnail(item, file, Modifier.size(76.dp))
    Spacer(Modifier.width(14.dp))
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(item.prompt, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val loras = item.config.loras.size
        for (line in listOf(
            item.modelName,
            "${item.width} × ${item.height} · ${item.config.steps} steps · guidance ${item.config.guidanceScale.short()}" +
                if (loras > 0) " · $loras LoRA" else "",
            "seed ${item.seed} · " + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(item.createdAt)),
        )) {
            Text(
                line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun ImageScreen(
    item: GalleryItem, file: File, onClose: () -> Unit, onSave: () -> Unit, onShare: () -> Unit,
    onReuse: () -> Unit, onDelete: () -> Unit,
) = Surface(Modifier.fillMaxSize()) {
    var confirmDelete by remember { mutableStateOf(false) }
    var zoom by remember(item.id) { mutableFloatStateOf(1f) }
    var pan by remember(item.id) { mutableStateOf(Offset.Zero) }
    val transform = rememberTransformableState { zoomChange, panChange, _ ->
        zoom = (zoom * zoomChange).coerceIn(1f, 6f)
        pan = if (zoom == 1f) Offset.Zero else pan + panChange
    }

    Column(Modifier.safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(4.dp)) {
            IconButton(onClose) { Icon(painterResource(R.drawable.ic_back), "Back") }
            Spacer(Modifier.weight(1f))
            IconButton(onSave) { Icon(painterResource(R.drawable.ic_save), "Save to Photos") }
            IconButton(onShare) { Icon(painterResource(R.drawable.ic_share), "Share") }
            IconButton({ confirmDelete = true }) { Icon(painterResource(R.drawable.ic_delete), "Delete") }
        }
        Box(
            Modifier.weight(1f).fillMaxWidth().clipToBounds().transformable(transform),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = file,
                contentDescription = item.prompt,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer {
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
                    Text(item.prompt, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "${item.modelName} · ${item.width} × ${item.height} · ${item.config.steps} steps · " +
                            "guidance ${item.config.guidanceScale.short()} · ${Sampler.of(item.config.sampler).label} · seed ${item.seed}",
                        Modifier.padding(top = 6.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Button(onReuse, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) { Text("Use these settings") }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this image?") },
            text = { Text("It will be removed from DroidThings. Copies saved to Photos stay.") },
            confirmButton = { TextButton(onDelete) { Text("Delete") } },
            dismissButton = { TextButton({ confirmDelete = false }) { Text("Keep") } },
        )
    }
}
