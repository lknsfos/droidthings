package biz.qbsystems.droidthings.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import biz.qbsystems.droidthings.Connection
import biz.qbsystems.droidthings.Draft
import biz.qbsystems.droidthings.ImagePicker
import biz.qbsystems.droidthings.ImportState
import biz.qbsystems.droidthings.Running
import biz.qbsystems.droidthings.SourceImage
import biz.qbsystems.droidthings.core.Catalog
import biz.qbsystems.droidthings.core.GenerationConfig
import biz.qbsystems.droidthings.core.ModelInfo
import kotlinx.coroutines.delay
import java.io.File
import kotlin.math.abs
import kotlin.math.sqrt

data class CreateState(
    val draft: Draft,
    val connection: Connection,
    val catalog: Catalog = Catalog(),
    val hasServer: Boolean = true,
    val running: Running? = null,
    /** Jobs behind the one that is running. */
    val waiting: Int = 0,
    /** The system may stop jobs in the background, and the person can change that. */
    val backgroundLimited: Boolean = false,
    /** Trigger words that the person typed, by the file of the LoRA. */
    val typedTriggerWords: Map<String, String> = emptyMap(),
    val importing: ImportState = ImportState(),
) {
    val model: ModelInfo? get() = catalog.models.find { it.file == draft.config.model }

    fun triggerWords(lora: String): String =
        typedTriggerWords[lora] ?: catalog.loras.find { it.file == lora }?.triggerWords.orEmpty()

    /** A job may be added while the Mac is out of reach. It then waits in the queue. */
    val canGenerate get() = hasServer && draft.isReady
}

class CreateActions(
    val edit: ((Draft) -> Draft) -> Unit = {},
    val editConfig: ((GenerationConfig) -> GenerationConfig) -> Unit = {},
    val selectModel: (ModelInfo) -> Unit = {},
    val resetModel: (ModelInfo) -> Unit = {},
    val typeModel: (String) -> Unit = {},
    /** A list of models or LoRAs is about to open. */
    val browse: () -> Unit = {},
    /** Remembers the trigger words of the LoRA with this file. */
    val setTriggerWords: (String, String) -> Unit = { _, _ -> },
    /** Asks for a link to Civitai. */
    val getLora: () -> Unit = {},
    val stopImport: () -> Unit = {},
    val closeImportFailure: () -> Unit = {},
    val generate: () -> Unit = {},
    val pasteSettings: () -> Unit = {},
    val copySettings: () -> Unit = {},
    val copyText: (String) -> Unit = {},
    /** Null where text can only be copied. */
    val shareSettings: (() -> Unit)? = null,
    val imagePickers: List<ImagePicker> = emptyList(),
    val sourceFile: (SourceImage) -> File = { File(it.file) },
    val openQueue: () -> Unit = {},
    val allowBackground: () -> Unit = {},
    val closeBackgroundHint: () -> Unit = {},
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
            ConnectionRow(state, actions)
            PromptField(
                state.draft.prompt, "Describe the image", "Copy prompt", 5..12, actions.copyText,
                KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            ) { text -> actions.edit { it.copy(prompt = text) } }
            PromptField(
                state.draft.negativePrompt, "Negative prompt", "Copy negative prompt", 2..6, actions.copyText,
            ) { text -> actions.edit { it.copy(negativePrompt = text) } }
            SourceSection(state, actions)
            ModelRow(state, actions) {
                actions.browse()
                pickModel = true
            }
            ShapeRow(state.draft.config, actions.editConfig)
            Row(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                    .clickable { showSettings = !showSettings }.padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(AppIcons.Tune, null, Modifier.size(20.dp))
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
                Icon(AppIcons.Expand, null, Modifier.size(20.dp).rotate(if (showSettings) 180f else 0f))
            }
            AnimatedVisibility(showSettings) { SettingsPanel(state, actions) }
            Spacer(Modifier.height(4.dp))
        }
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            state.importing.working?.let { ImportCard(it, actions.stopImport) }
            state.importing.failure?.let {
                ImportFailureCard(it, actions.openServer.takeIf { state.importing.failureNeedsKey }, actions.closeImportFailure)
            }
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

@Composable
private fun PromptField(
    text: String, label: String, copyLabel: String, lines: IntRange, onCopy: (String) -> Unit,
    keyboard: KeyboardOptions = KeyboardOptions.Default, onChange: (String) -> Unit,
) = OutlinedTextField(
    value = text,
    onValueChange = onChange,
    label = { Text(label) },
    trailingIcon = { CopyButton(copyLabel, enabled = text.isNotBlank()) { onCopy(text) } },
    minLines = lines.first,
    maxLines = lines.last,
    shape = MaterialTheme.shapes.medium,
    keyboardOptions = keyboard,
    modifier = Modifier.fillMaxWidth(),
)

@Composable
internal fun CopyButton(label: String, enabled: Boolean = true, onClick: () -> Unit) =
    IconButton(onClick, enabled = enabled) { Icon(AppIcons.Copy, label, Modifier.size(20.dp)) }

private fun GenerationConfig.summary() =
    listOfNotNull(
        "$width × $height",
        "$steps steps",
        "guidance ${guidanceScale.short()}",
        loras.size.takeIf { it > 0 }?.let { if (it == 1) "1 LoRA" else "$it LoRAs" },
    ).joinToString(" · ")

@Composable
private fun ConnectionRow(state: CreateState, actions: CreateActions) = Row(
    Modifier.fillMaxWidth().padding(top = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    val connection = state.connection
    Text("DroidThings", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
    Row(
        Modifier.clip(CircleShape).clickable(onClick = actions.openServer)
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
    Box {
        var menu by remember { mutableStateOf(false) }
        IconButton({ menu = true }) { Icon(AppIcons.More, "Copy or paste settings") }
        DropdownMenu(menu, { menu = false }) {
            @Composable
            fun entry(label: String, icon: ImageVector, enabled: Boolean, action: () -> Unit) = DropdownMenuItem(
                text = { Text(label) }, leadingIcon = { Icon(icon, null) }, enabled = enabled,
                onClick = {
                    menu = false
                    action()
                },
            )
            entry("Paste settings", AppIcons.Paste, true, actions.pasteSettings)
            entry("Copy settings", AppIcons.Copy, state.draft.isReady, actions.copySettings)
            actions.shareSettings?.let { entry("Share settings", AppIcons.Share, state.draft.isReady, it) }
        }
    }
}

/** Says which image is set, but shows it only when asked, so that nobody else sees it on this screen. */
@Composable
private fun SourceSection(state: CreateState, actions: CreateActions) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    val source = state.draft.source
    var menu by remember { mutableStateOf(false) }
    var show by rememberSaveable { mutableStateOf(false) }
    var paint by rememberSaveable { mutableStateOf(false) }
    Surface(
        onClick = { menu = true },
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.heightIn(min = 64.dp).padding(start = 16.dp, end = if (source == null) 16.dp else 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Source image", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    source?.run { "$origin · $width × $height" } ?: "Add a photo or an image",
                    style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (source == null) Icon(AppIcons.Expand, null, Modifier.size(20.dp))
            else IconButton({ actions.edit { it.startingFrom(null).copy(strength = null) } }) {
                Icon(AppIcons.Close, "Remove the source image", Modifier.size(20.dp))
            }
            DropdownMenu(menu, { menu = false }) {
                if (source != null) DropdownMenuItem(
                    text = { Text("Show") },
                    leadingIcon = { Icon(AppIcons.View, null) },
                    onClick = {
                        menu = false
                        show = true
                    },
                )
                for (picker in actions.imagePickers) {
                    DropdownMenuItem(
                        text = { Text(picker.label) },
                        leadingIcon = { Icon(picker.icon, null) },
                        onClick = {
                            menu = false
                            picker.open()
                        },
                    )
                }
            }
        }
    }
    if (source == null) return@Column
    val edits = state.catalog.edits(state.draft.config)
    // Until the Mac answers, it is not known whether this model edits. The job then finds out by itself.
    val known = state.connection is Connection.Connected || state.catalog.models.isNotEmpty() || state.draft.strength != null
    ValueSlider(
        "How much to change", state.draft.strengthFor(edits), 0.05f..1f, 0.05f, { if (known) it.percent() else "Automatic" },
    ) { v -> actions.edit { it.copy(strength = v) } }
    Text(
        if (state.draft.mask.isNotEmpty()) "At 100% the prompt decides what the painted area becomes. Lower keeps more of what was there. The rest stays as it is."
        else if (edits) "This model edits images. Leave this at 100% and describe the change, such as “make it winter”."
        else "Low stays close to the image, high follows the prompt. At 100% the image is not used.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    MaskRow(state.draft.mask.isNotEmpty(), { paint = true }) { actions.edit { it.copy(mask = emptyList()) } }
    if (paint) MaskEditor(
        actions.sourceFile(source), source, state.draft.config, state.draft.mask, { mask -> actions.edit { it.copy(mask = mask) } },
    ) { paint = false }
    if (show) {
        val config = state.draft.config
        AlertDialog(
            onDismissRequest = { show = false },
            confirmButton = { TextButton({ show = false }) { Text("Close") } },
            dismissButton = { BlurButton() },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Picture(
                        actions.sourceFile(source), "Source image", ContentScale.Crop,
                        modifier = Modifier.weight(1f, fill = false).aspectRatio(config.width.toFloat() / config.height)
                            .clip(MaterialTheme.shapes.small),
                    )
                    Text("Cut to the shape of the new image, ${config.width} × ${config.height}.")
                }
            },
        )
    }
}

@Composable
private fun MaskRow(painted: Boolean, onPaint: () -> Unit, onClear: () -> Unit) = Surface(
    onClick = onPaint,
    color = MaterialTheme.colorScheme.surfaceContainer,
    shape = MaterialTheme.shapes.medium,
    modifier = Modifier.fillMaxWidth(),
) {
    Row(
        Modifier.heightIn(min = 64.dp).padding(start = 16.dp, end = if (painted) 4.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Area to change", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(if (painted) "Only what you painted" else "The whole image. Tap to paint a part", style = MaterialTheme.typography.bodyLarge)
        }
        if (painted) IconButton(onClear) { Icon(AppIcons.Close, "Change the whole image", Modifier.size(20.dp)) }
        else Icon(AppIcons.Brush, null, Modifier.size(20.dp))
    }
}

@Composable
private fun ModelRow(state: CreateState, actions: CreateActions, onPick: () -> Unit) {
    val connected = state.connection is Connection.Connected
    val models = state.catalog.models
    if (connected && models.isEmpty()) {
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
        enabled = models.isNotEmpty(),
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
            Icon(AppIcons.Expand, null, Modifier.size(20.dp))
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
        if (running != null && state.backgroundLimited) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Battery saving may stop this when you switch to another app.",
                    Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                )
                TextButton(actions.allowBackground) { Text("Allow") }
                IconButton(actions.closeBackgroundHint) { Icon(AppIcons.Close, "Close this hint", Modifier.size(18.dp)) }
            }
        }
        if (running != null) {
            Column(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                    .clickable(onClickLabel = "Open the queue", onClick = actions.openQueue).padding(bottom = 12.dp),
            ) {
                Row {
                    Text(running.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    if (state.waiting > 0) {
                        Text(
                            "${state.waiting} waiting",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                RunningBar(running)
            }
        }
        if (!state.hasServer) {
            TextButton(actions.openServer, Modifier.fillMaxWidth().height(52.dp)) { Text("Connect to your Mac") }
        } else {
            Button(
                onClick = actions.generate,
                enabled = state.canGenerate,
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                val count = state.draft.count
                Text(
                    when {
                        running != null -> if (count == 1) "Add to queue" else "Add $count images to queue"
                        else -> if (count == 1) "Generate" else "Generate $count images"
                    },
                )
            }
        }
    }
}

@Composable
internal fun RunningBar(running: Running) = Column {
    val fraction = running.fraction
    if (fraction == null) LinearProgressIndicator(Modifier.fillMaxWidth())
    else LinearProgressIndicator({ fraction }, Modifier.fillMaxWidth())
    // A step can take a minute, so the time goes down between steps too.
    val now by produceState(System.currentTimeMillis(), running.readyAt) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1000)
        }
    }
    Text(
        running.timeLeft(now) ?: "The time left shows after the first step", Modifier.padding(top = 6.dp),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
