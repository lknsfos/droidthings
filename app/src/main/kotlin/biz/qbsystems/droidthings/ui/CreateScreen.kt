package biz.qbsystems.droidthings.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import biz.qbsystems.droidthings.Connection
import biz.qbsystems.droidthings.Draft
import biz.qbsystems.droidthings.GalleryItem
import biz.qbsystems.droidthings.R
import biz.qbsystems.droidthings.Running
import biz.qbsystems.droidthings.core.Catalog
import biz.qbsystems.droidthings.core.GenerationConfig
import biz.qbsystems.droidthings.core.ModelInfo
import coil3.compose.AsyncImage
import java.io.File
import kotlin.math.abs
import kotlin.math.sqrt

data class CreateState(
    val draft: Draft,
    val connection: Connection,
    val running: Running? = null,
    val latest: GalleryItem? = null,
    val latestFile: File? = null,
    val error: String? = null,
) {
    val catalog: Catalog get() = (connection as? Connection.Connected)?.info?.catalog ?: Catalog()
    val model: ModelInfo? get() = catalog.models.find { it.file == draft.config.model }
    val canGenerate get() = connection is Connection.Connected && draft.config.model.isNotEmpty() && draft.prompt.isNotBlank()
}

class CreateActions(
    val edit: ((Draft) -> Draft) -> Unit = {},
    val editConfig: ((GenerationConfig) -> GenerationConfig) -> Unit = {},
    val selectModel: (ModelInfo) -> Unit = {},
    val resetModel: (ModelInfo) -> Unit = {},
    val typeModel: (String) -> Unit = {},
    val generate: () -> Unit = {},
    val cancel: () -> Unit = {},
    val dismissError: () -> Unit = {},
    val openImage: (GalleryItem) -> Unit = {},
    val openServer: () -> Unit = {},
)

@Composable
fun CreateScreen(state: CreateState, actions: CreateActions, modifier: Modifier = Modifier, expanded: Boolean = false) {
    var pickModel by rememberSaveable { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(expanded) }

    Column(modifier.imePadding()) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ConnectionRow(state.connection, actions.openServer)
            Canvas(state, actions.openImage)
            state.error?.let { ErrorCard(it, actions.dismissError) }
            OutlinedTextField(
                value = state.draft.prompt,
                onValueChange = { text -> actions.edit { it.copy(prompt = text) } },
                label = { Text("Describe the image") },
                minLines = 3,
                maxLines = 8,
                shape = MaterialTheme.shapes.medium,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth(),
            )
            ModelRow(state, actions) { pickModel = true }
            ShapeRow(state.draft.config, actions.editConfig)
            Row(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                    .clickable { showSettings = !showSettings }.padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.ic_tune), null, Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Settings", style = MaterialTheme.typography.titleSmall)
                    Text(
                        state.draft.config.summary(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(painterResource(R.drawable.ic_expand), null, Modifier.size(20.dp).rotate(if (showSettings) 180f else 0f))
            }
            AnimatedVisibility(showSettings) { SettingsPanel(state, actions) }
            Spacer(Modifier.height(4.dp))
        }
        BottomAction(state, actions)
    }
    if (pickModel) {
        ModelSheet(
            models = state.catalog.models,
            selected = state.draft.config.model,
            onSelect = {
                actions.selectModel(it)
                pickModel = false
            },
            onDismiss = { pickModel = false },
        )
    }
}

private fun GenerationConfig.summary() =
    listOfNotNull(
        "$width × $height",
        "$steps steps",
        "guidance ${guidanceScale.short()}",
        loras.size.takeIf { it > 0 }?.let { if (it == 1) "1 LoRA" else "$it LoRAs" },
    ).joinToString(" · ")

@Composable
private fun ConnectionRow(connection: Connection, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(top = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text("DroidThings", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
    Row(
        Modifier.clip(CircleShape).clickable(onClick = onClick)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(8.dp).background(
                when (connection) {
                    is Connection.Connected -> androidx.compose.ui.graphics.Color(0xFF3FAE6B)
                    is Connection.Failed -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.outline
                },
                CircleShape,
            ),
        )
        Spacer(Modifier.width(8.dp))
        Text(connection.shortLabel(), style = MaterialTheme.typography.labelLarge)
    }
}

/** The picture area. It takes the shape of the image that is being made. */
@Composable
private fun Canvas(state: CreateState, onOpen: (GalleryItem) -> Unit) {
    val running = state.running
    val latest = state.latest
    val config = state.draft.config
    val ratio = if (running == null && latest != null) latest.width.toFloat() / latest.height
    else config.width.toFloat() / config.height
    Box(Modifier.fillMaxWidth().heightIn(max = 420.dp), contentAlignment = Alignment.Center) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.aspectRatio(ratio, matchHeightConstraintsFirst = ratio < 1f),
        ) {
            when {
                running != null -> {
                    val preview = running.preview
                    if (preview != null) {
                        Image(
                            preview.asImageBitmap(), "Preview of the image being made",
                            Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                        )
                    } else {
                        EmptyCanvas(running.label)
                    }
                }
                latest != null -> AsyncImage(
                    model = state.latestFile,
                    contentDescription = latest.prompt,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().clickable(onClickLabel = "Open") { onOpen(latest) },
                )
                else -> EmptyCanvas("Your image appears here")
            }
        }
    }
}

@Composable
private fun EmptyCanvas(text: String) = Column(
    Modifier.fillMaxSize().padding(16.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
) {
    Icon(
        painterResource(R.drawable.ic_create), null,
        Modifier.size(36.dp), tint = MaterialTheme.colorScheme.outline,
    )
    Spacer(Modifier.height(10.dp))
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun ErrorCard(message: String, onDismiss: () -> Unit) = Surface(
    color = MaterialTheme.colorScheme.errorContainer,
    contentColor = MaterialTheme.colorScheme.onErrorContainer,
    shape = MaterialTheme.shapes.medium,
) {
    Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(message, Modifier.weight(1f).padding(vertical = 12.dp), style = MaterialTheme.typography.bodyMedium)
        IconButton(onDismiss) { Icon(painterResource(R.drawable.ic_close), "Dismiss", Modifier.size(20.dp)) }
    }
}

@Composable
private fun ModelRow(state: CreateState, actions: CreateActions, onPick: () -> Unit) {
    val connected = state.connection is Connection.Connected
    if (connected && state.catalog.models.isEmpty()) {
        OutlinedTextField(
            value = state.draft.config.model,
            onValueChange = actions.typeModel,
            label = { Text("Model file") },
            supportingText = { Text("Turn on Model Browsing in Draw Things to pick from a list.") },
            singleLine = true,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth(),
        )
        return
    }
    Surface(
        onClick = onPick,
        enabled = connected,
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Model", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    state.model?.name ?: state.draft.config.model.ifEmpty { "Connect to your Mac to see its models" },
                    style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(painterResource(R.drawable.ic_expand), null, Modifier.size(20.dp))
        }
    }
}

private val SHAPES = listOf(
    "1:1" to 1f, "4:3" to 4f / 3, "3:4" to 3f / 4, "3:2" to 3f / 2, "2:3" to 2f / 3, "16:9" to 16f / 9, "9:16" to 9f / 16,
)

/** Changes the shape and keeps the number of pixels, which is what models care about. */
internal fun GenerationConfig.withRatio(ratio: Float): GenerationConfig {
    val area = width.toFloat() * height
    return copy(
        width = GenerationConfig.snap(sqrt(area * ratio).toInt()),
        height = GenerationConfig.snap(sqrt(area / ratio).toInt()),
    )
}

@Composable
private fun ShapeRow(config: GenerationConfig, edit: ((GenerationConfig) -> GenerationConfig) -> Unit) = Row(
    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    val current = config.width.toFloat() / config.height
    val closest = SHAPES.minBy { abs(it.second - current) }.takeIf { abs(it.second - current) / current < 0.08f }
    for (shape in SHAPES) {
        FilterChip(
            selected = shape == closest,
            onClick = { edit { it.withRatio(shape.second) } },
            label = { Text(shape.first) },
        )
    }
}

@Composable
private fun BottomAction(state: CreateState, actions: CreateActions) = Surface(
    color = MaterialTheme.colorScheme.surfaceContainerLow,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        val running = state.running
        if (running != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(running.label, style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(8.dp))
                    val fraction = running.fraction
                    if (fraction == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                    else LinearProgressIndicator({ fraction }, Modifier.fillMaxWidth())
                }
                Spacer(Modifier.width(16.dp))
                OutlinedButton(actions.cancel) { Text("Cancel") }
            }
        } else if (state.connection is Connection.Connected || state.connection is Connection.Connecting) {
            Button(
                onClick = actions.generate,
                enabled = state.canGenerate,
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                val count = state.draft.count
                Text(if (count == 1) "Generate" else "Generate $count images")
            }
        } else {
            TextButton(actions.openServer, Modifier.fillMaxWidth().height(52.dp)) { Text("Connect to your Mac") }
        }
    }
}
