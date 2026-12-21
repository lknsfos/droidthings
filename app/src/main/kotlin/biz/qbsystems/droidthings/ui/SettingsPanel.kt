package biz.qbsystems.droidthings.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import biz.qbsystems.droidthings.R
import biz.qbsystems.droidthings.core.GenerationConfig
import biz.qbsystems.droidthings.core.LoraInfo
import biz.qbsystems.droidthings.core.LoraSetting
import biz.qbsystems.droidthings.core.ModelInfo
import biz.qbsystems.droidthings.core.Sampler
import java.util.Locale
import kotlin.math.roundToInt

internal fun Float.short(): String = String.format(Locale.US, "%.2f", this).trimEnd('0').trimEnd('.')

@Composable
fun SettingsPanel(state: CreateState, actions: CreateActions) {
    val config = state.draft.config
    var pickLora by rememberSaveable { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
            value = state.draft.negativePrompt,
            onValueChange = { text -> actions.edit { it.copy(negativePrompt = text) } },
            label = { Text("Negative prompt") },
            maxLines = 5,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth(),
        )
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
                onRemove = { actions.editConfig { c -> c.copy(loras = c.loras.filterNot { it.file == lora.file }) } },
            )
        }
        val available = state.catalog.lorasFor(state.model).filter { lora -> config.loras.none { it.file == lora.file } }
        if (available.isNotEmpty()) TextButton({ pickLora = true }) { Text("Add LoRA") }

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
    if (pickLora) {
        LoraSheet(
            loras = state.catalog.lorasFor(state.model).filter { lora -> config.loras.none { it.file == lora.file } },
            onSelect = { lora ->
                actions.editConfig { it.copy(loras = it.loras + LoraSetting(lora.file, lora.weight)) }
                pickLora = false
            },
            onDismiss = { pickLora = false },
        )
    }
}

@Composable
private fun ValueSlider(
    label: String, value: Float, range: ClosedFloatingPointRange<Float>, step: Float, onChange: (Float) -> Unit,
) = Column {
    Row {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(value.short(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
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
        Icon(painterResource(R.drawable.ic_expand), null, Modifier.size(18.dp))
        DropdownMenu(open, { open = false }) {
            for (sampler in Sampler.entries) {
                DropdownMenuItem(
                    text = { Text(sampler.label) },
                    onClick = {
                        onSelect(sampler.ordinal)
                        open = false
                    },
                    trailingIcon = {
                        if (sampler.ordinal == selected) Icon(painterResource(R.drawable.ic_check), "Selected", Modifier.size(18.dp))
                    },
                )
            }
        }
    }
}

@Composable
private fun LoraRow(name: String, weight: Float, onWeight: (Float) -> Unit, onRemove: () -> Unit) = Surface(
    color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.medium,
) {
    Column(Modifier.padding(start = 16.dp, end = 4.dp, bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            IconButton(onRemove) { Icon(painterResource(R.drawable.ic_close), "Remove $name", Modifier.size(18.dp)) }
        }
        Column(Modifier.padding(end = 12.dp)) { ValueSlider("Weight", weight, -1.5f..2.5f, 0.05f, onWeight) }
    }
}

@Composable
fun ModelSheet(models: List<ModelInfo>, selected: String, onSelect: (ModelInfo) -> Unit, onDismiss: () -> Unit) =
    PickerSheet("Models", models, { it.name }, { it.file }, { it.file == selected }, onSelect, onDismiss)

@Composable
fun LoraSheet(loras: List<LoraInfo>, onSelect: (LoraInfo) -> Unit, onDismiss: () -> Unit) =
    PickerSheet("LoRAs", loras, { it.name }, { it.file }, { false }, onSelect, onDismiss)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> PickerSheet(
    title: String, options: List<T>, name: (T) -> String, detail: (T) -> String,
    isSelected: (T) -> Boolean, onSelect: (T) -> Unit, onDismiss: () -> Unit,
) = ModalBottomSheet(onDismiss) {
    var search by remember { mutableStateOf("") }
    Text(title, Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.titleLarge)
    if (options.size > 8) {
        OutlinedTextField(
            search, { search = it }, Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
            placeholder = { Text("Search") }, singleLine = true, shape = MaterialTheme.shapes.medium,
        )
    }
    LazyColumn {
        items(options.filter { name(it).contains(search, true) || detail(it).contains(search, true) }, key = { detail(it) }) { option ->
            Row(
                Modifier.fillMaxWidth().clickable { onSelect(option) }.padding(horizontal = 24.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(name(option), style = MaterialTheme.typography.bodyLarge)
                    Text(detail(option), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (isSelected(option)) {
                    Icon(painterResource(R.drawable.ic_check), "Selected", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}
