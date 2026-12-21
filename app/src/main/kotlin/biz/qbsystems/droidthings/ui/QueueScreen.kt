package biz.qbsystems.droidthings.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import biz.qbsystems.droidthings.QueueItem
import biz.qbsystems.droidthings.R
import biz.qbsystems.droidthings.Running

@Composable
fun QueueScreen(
    items: List<QueueItem>, running: Running?, onRemove: (String) -> Unit, onRetry: (String) -> Unit,
    onResume: () -> Unit, onClear: () -> Unit, modifier: Modifier = Modifier,
) = Column(modifier.padding(horizontal = 16.dp)) {
    Row(Modifier.fillMaxWidth().height(60.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Queue", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        if (items.size > 1) TextButton(onClear) { Text("Clear all") }
    }
    if (items.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Nothing is waiting. Finished images are in the Gallery.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return@Column
    }
    if (running == null && items.any { it.error == null }) {
        Button(onResume, Modifier.fillMaxWidth().padding(bottom = 12.dp)) { Text("Resume the queue") }
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
        items(items.sortedByDescending { it.id == running?.id }, key = { it.id }) { item ->
            JobCard(item, running?.takeIf { it.id == item.id }, { onRemove(item.id) }, { onRetry(item.id) })
        }
    }
}

@Composable
private fun JobCard(item: QueueItem, running: Running?, onRemove: () -> Unit, onRetry: () -> Unit) = Surface(
    color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth(),
) {
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                item.draft.prompt, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
            )
            IconButton(onRemove) {
                Icon(painterResource(R.drawable.ic_close), if (running != null) "Stop this job" else "Remove from the queue", Modifier.size(20.dp))
            }
        }
        val config = item.draft.config
        val left = item.draft.count - item.done
        Text(
            "${item.modelName} · ${config.width} × ${config.height} · ${config.steps} steps" + if (left > 1) " · $left images" else "",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (running != null) {
            running.preview?.let {
                Spacer(Modifier.height(12.dp))
                Image(
                    it.asImageBitmap(), "Preview of the image being made",
                    Modifier.fillMaxWidth().height(260.dp).clip(MaterialTheme.shapes.small), contentScale = ContentScale.Fit,
                )
            }
            Spacer(Modifier.height(12.dp))
            Text(running.label, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(8.dp))
            RunningBar(running)
        }
        if (item.error != null) {
            Spacer(Modifier.height(8.dp))
            Text(item.error, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            TextButton(onRetry, contentPadding = PaddingValues(0.dp)) { Text("Try again") }
        }
    }
}
