package biz.qbsystems.droidthings.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import biz.qbsystems.droidthings.Picking
import biz.qbsystems.droidthings.core.GenerationConfig
import biz.qbsystems.droidthings.core.LoraInfo
import biz.qbsystems.droidthings.core.LoraSetting
import biz.qbsystems.droidthings.core.ModelInfo
import biz.qbsystems.droidthings.core.Sampler
import biz.qbsystems.droidthings.core.architectureName
import biz.qbsystems.droidthings.hasTriggerWords
import biz.qbsystems.droidthings.readableFile
import biz.qbsystems.droidthings.withTriggerWords
import java.util.Locale
import kotlin.math.roundToInt

val LocalPicking = staticCompositionLocalOf { Picking() }

internal fun Float.short(): String = String.format(Locale.US, "%.2f", this).trimEnd('0').trimEnd('.')

internal fun Float.percent(): String = "${(this * 100).roundToInt()}%"

@Composable
fun SettingsPanel(state: CreateState, actions: CreateActions) {
    val config = state.draft.config
    val focus = LocalFocusManager.current
    var pickLora by rememberSaveable { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ValueSlider("Steps", config.steps.toFloat(), 1f..60f, 1f) { v -> actions.editConfig { it.copy(steps = v.roundToInt()) } }
        ValueSlider("Text guidance", config.guidanceScale, 0f..20f, 0.1f) { v -> actions.editConfig { it.copy(guidanceScale = v) } }
        ValueSlider("Shift", config.shift, 0.1f..12f, 0.1f) { v -> actions.editConfig { it.copy(shift = v) } }
        SamplerRow(config.sampler) { id -> actions.editConfig { it.copy(sampler = id) } }
        val sizes = GenerationConfig.MIN_SIZE.toFloat()..GenerationConfig.MAX_SIZE.toFloat()
        ValueSlider("Width", config.width.toFloat(), sizes, 64f) { v -> actions.editConfig { it.copy(width = v.roundToInt()) } }
        ValueSlider("Height", config.height.toFloat(), sizes, 64f) { v -> actions.editConfig { it.copy(height = v.roundToInt()) } }

        for (lora in config.loras) {
            LoraRow(
                name = state.catalog.loras.find { it.file == lora.file }?.name ?: lora.file,
                weight = lora.weight,
                onWeight = { v ->
                    actions.editConfig { c -> c.copy(loras = c.loras.map { if (it.file == lora.file) it.copy(weight = v) else it }) }
                },
                triggerWords = state.triggerWords(lora.file),
                prompt = state.draft.prompt,
                onInsert = { words ->
                    // A focused prompt would scroll the page back up to show its cursor.
                    focus.clearFocus()
                    actions.edit { it.copy(prompt = it.prompt.withTriggerWords(words)) }
                },
                onTriggerWords = { actions.setTriggerWords(lora.file, it) },
                onRemove = { actions.editConfig { c -> c.copy(loras = c.loras.filterNot { it.file == lora.file }) } },
            )
        }
        if (state.hasServer) TextButton({
            actions.browse()
            pickLora = true
        }) { Text("Add LoRA") }

        OutlinedTextField(
            value = state.draft.seed?.toString().orEmpty(),
            onValueChange = { text ->
                val digits = text.filter(Char::isDigit).take(10)
                actions.edit { it.copy(seed = digits.toLongOrNull()?.coerceAtMost(0xffffffffL)) }
            },
            label = { Text("Seed") },
            placeholder = { Text("Random") },
            supportingText = { Text("Leave empty for a new image every time.") },
            singleLine = true,
            shape = MaterialTheme.shapes.medium,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
        ValueSlider("Images", state.draft.count.toFloat(), 1f..8f, 1f) { v -> actions.edit { it.copy(count = v.roundToInt()) } }
        state.model?.let { model ->
            TextButton({ actions.resetModel(model) }) { Text("Restore recommended settings") }
        }
    }
    // A shared link can come while the list is open. It would hide the progress.
    LaunchedEffect(state.importing.open) { if (state.importing.open) pickLora = false }
    if (pickLora) {
        val (matching, others) = state.catalog.lorasFor(state.model)
        LoraSheet(
            architecture = architectureName(state.model?.version),
            matching = matching.filter { lora -> config.loras.none { it.file == lora.file } },
            others = others,
            triggerWords = state::triggerWords,
            onSelect = { lora ->
                actions.editConfig { it.copy(loras = it.loras + LoraSetting(lora.file, lora.weight)) }
                pickLora = false
            },
            onDismiss = { pickLora = false },
            onCivitai = {
                pickLora = false
                actions.getLora()
            },
        )
    }
}

@Composable
internal fun ValueSlider(
    label: String, value: Float, range: ClosedFloatingPointRange<Float>, step: Float,
    format: (Float) -> String = Float::short, onChange: (Float) -> Unit,
) = Column {
    Row {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(format(value), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
    }
    Slider(
        value = value.coerceIn(range),
        onValueChange = { raw ->
            val snapped = ((raw / step).roundToInt() * step).coerceIn(range)
            if (snapped != value) onChange(snapped)
        },
        valueRange = range,
        modifier = Modifier.semantics { contentDescription = label },
    )
}

@Composable
private fun SamplerRow(selected: Int, onSelect: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable { open = true }.padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Sampler", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(Sampler.of(selected).label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(8.dp))
        Icon(AppIcons.Expand, null, Modifier.size(18.dp))
        DropdownMenu(open, { open = false }) {
            for (sampler in Sampler.entries) {
                DropdownMenuItem(
                    text = { Text(sampler.label) },
                    onClick = {
                        onSelect(sampler.ordinal)
                        open = false
                    },
                    trailingIcon = {
                        if (sampler.ordinal == selected) Icon(AppIcons.Check, "Selected", Modifier.size(18.dp))
                    },
                )
            }
        }
    }
}

@Composable
internal fun LoraRow(
    name: String, weight: Float, triggerWords: String, prompt: String, onWeight: (Float) -> Unit,
    onInsert: (String) -> Unit, onTriggerWords: (String) -> Unit, onRemove: () -> Unit,
) = Surface(
    color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.medium,
) {
    var typing by rememberSaveable { mutableStateOf(false) }
    if (typing) TriggerWordsDialog(name, triggerWords, { typing = false }) {
        onTriggerWords(it)
        typing = false
    }
    Column(Modifier.padding(start = 16.dp, end = 4.dp, bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            IconButton(onRemove) { Icon(AppIcons.Close, "Remove $name", Modifier.size(18.dp)) }
        }
        Column(Modifier.padding(end = 12.dp)) { ValueSlider("Weight", weight, -1.5f..2.5f, 0.05f, onChange = onWeight) }
        if (triggerWords.isEmpty()) TextButton({ typing = true }, Modifier.offset(x = (-12).dp)) { Text("Set trigger words") }
        else Row(verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier.weight(1f).clip(MaterialTheme.shapes.small)
                    .clickable(onClickLabel = "Change the trigger words") { typing = true }.padding(vertical = 6.dp),
            ) {
                Text("Trigger words", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(triggerWords, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            }
            val there = prompt.hasTriggerWords(triggerWords)
            TextButton({ onInsert(triggerWords) }, enabled = !there) { Text(if (there) "In the prompt" else "Add to prompt") }
        }
    }
}

@Composable
private fun TriggerWordsDialog(lora: String, words: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf(words) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Trigger words") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("The page where you found $lora usually names them. Separate several with commas.")
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("Trigger words") }, shape = MaterialTheme.shapes.medium)
            }
        },
        confirmButton = { TextButton({ onSave(text) }) { Text("Save") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun ModelSheet(models: List<ModelInfo>, selected: String, onSelect: (ModelInfo) -> Unit, onDismiss: () -> Unit) {
    var search by rememberSaveable { mutableStateOf("") }
    PickerSheet("Models", search, { search = it }, models.size > 8, onDismiss) {
        val found = models.filter { matches(it.name, it.file, search) }
        if (found.isEmpty()) item { NothingFound(search) }
        items(found, key = { it.file }) {
            PickerRow(it.name, architectureName(it.version), it.file == selected) { onSelect(it) }
        }
    }
}

/** Shows the LoRAs that fit the model. The others are one tap away, because their labels can be wrong. */
@Composable
fun LoraSheet(
    architecture: String, matching: List<LoraInfo>, others: List<LoraInfo>,
    onSelect: (LoraInfo) -> Unit, onDismiss: () -> Unit, expanded: Boolean = false,
    triggerWords: (String) -> String = { "" }, onCivitai: (() -> Unit)? = null,
) {
    var search by rememberSaveable { mutableStateOf("") }
    PickerSheet("LoRAs", search, { search = it }, matching.size + others.size > 8, onDismiss) {
        if (onCivitai != null && search.isBlank()) item {
            TextButton(onCivitai, Modifier.padding(horizontal = 12.dp)) { Text("Add LoRA from Civitai") }
        }
        loraRows(architecture, matching, others, search, expanded, triggerWords, onSelect)
    }
}

private fun LazyListScope.loraRows(
    architecture: String, matching: List<LoraInfo>, others: List<LoraInfo>, search: String,
    expanded: Boolean, triggerWords: (String) -> String, onSelect: (LoraInfo) -> Unit,
) {
    fun detail(lora: LoraInfo) = triggerWords(lora.file).let { if (it.isEmpty()) lora.file else "${lora.file}\nTrigger words: $it" }
    fun List<LoraInfo>.found() = filter { matches(it.name, it.file, search) }
    val found = matching.found()
    val foundOthers = others.found()
    val searching = search.isNotBlank()
    if (searching && found.isEmpty() && foundOthers.isEmpty()) {
        item { NothingFound(search) }
        return
    }
    if (!searching || found.isNotEmpty()) {
        item { PickerHeader(if (matching.isEmpty()) "No LoRAs for $architecture" else "For $architecture") }
    }
    items(found, key = { it.file }) { PickerRow(it.name, detail(it), false) { onSelect(it) } }
    if (foundOthers.isNotEmpty()) item {
        var open by rememberSaveable { mutableStateOf(expanded) }
        Column {
            // A search looks everywhere, so that what it finds is never hidden.
            if (!searching) TextButton({ open = !open }, Modifier.padding(horizontal = 12.dp)) {
                Text(if (open) "Hide LoRAs for other models" else "Show ${others.size} for other models")
            }
            if (open || searching) {
                for ((version, loras) in foundOthers.groupBy { it.version }.toSortedMap(compareBy { architectureName(it) })) {
                    PickerHeader(architectureName(version))
                    for (lora in loras) PickerRow(lora.name, detail(lora), false) { onSelect(lora) }
                }
            }
        }
    }
}

@Composable
private fun PickerHeader(text: String) = Text(
    text, Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 4.dp),
    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
)

/** Leaves out the file ending, which would make "p" find everything. */
private fun matches(name: String, file: String, search: String) =
    name.contains(search.trim(), true) || readableFile(file).contains(search.trim(), true)

@Composable
private fun NothingFound(search: String) = Text(
    "Nothing found for “${search.trim()}”", Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
private fun PickerRow(name: String, detail: String, selected: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(name, style = MaterialTheme.typography.bodyLarge)
        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (selected) {
        Icon(AppIcons.Check, "Selected", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickerSheet(
    title: String, search: String, onSearch: (String) -> Unit, searchable: Boolean, onDismiss: () -> Unit,
    content: LazyListScope.() -> Unit,
) = LocalPicking.current.let { picking -> ModalBottomSheet(
    onDismiss,
    // A half open sheet would lie behind the keyboard during a search.
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = picking.byMouse || searchable),
    sheetGesturesEnabled = !picking.byMouse,
    dragHandle = { if (picking.byMouse) Spacer(Modifier.height(24.dp)) else BottomSheetDefaults.DragHandle() },
) {
    // Full height, so that the sheet does not jump while a search makes the list shorter.
    Column(if (searchable) Modifier.fillMaxHeight().imePadding() else Modifier) {
        Text(title, Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.titleLarge)
        if (searchable) {
            OutlinedTextField(
                search, onSearch, Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
                placeholder = { Text("Search") }, singleLine = true, shape = MaterialTheme.shapes.medium,
            )
        }
        val list = rememberLazyListState()
        LaunchedEffect(search) { list.scrollToItem(0) }
        Box {
            LazyColumn(Modifier.fillMaxWidth(), list, content = content)
            picking.Scrollbar(list, Modifier.matchParentSize())
        }
    }
} }
