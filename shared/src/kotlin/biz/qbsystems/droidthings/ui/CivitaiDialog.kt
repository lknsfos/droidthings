package biz.qbsystems.droidthings.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import biz.qbsystems.droidthings.ImportState
import biz.qbsystems.droidthings.Importing
import biz.qbsystems.droidthings.core.Civitai
import biz.qbsystems.droidthings.core.OnlineLora
import biz.qbsystems.droidthings.fileSize

/** Takes a link to a LoRA, and then lets the person choose one of its files. */
@Composable
internal fun CivitaiDialog(
    state: ImportState, onFind: (String) -> Unit, onBack: () -> Unit, onAdd: (OnlineLora) -> Unit, onKey: (String?) -> Unit, onClose: () -> Unit,
) {
    if (state.found.isEmpty()) LinkDialog(state, onFind, onKey, onClose)
    else ChoiceDialog(state.found, busy = state.working != null, onBack, onAdd)
}

@Composable
private fun LinkDialog(state: ImportState, onFind: (String) -> Unit, onKey: (String?) -> Unit, onClose: () -> Unit) {
    var link by rememberSaveable(state.link) { mutableStateOf(state.link) }
    var typeKey by rememberSaveable { mutableStateOf(false) }
    if (typeKey) {
        KeyDialog({ typeKey = false }) {
            onKey(it)
            typeKey = false
        }
        return
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Add LoRA from Civitai") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Paste the link of its page. The app downloads it, converts it and puts it on the Mac.")
                OutlinedTextField(
                    link, { link = it }, Modifier.fillMaxWidth(), label = { Text("Link") }, placeholder = { Text("https://civitai.com/models/…") },
                    maxLines = 3, shape = MaterialTheme.shapes.medium, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                if (state.looking) LinearProgressIndicator(Modifier.fillMaxWidth())
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (!state.hasKey) {
                    Text(
                        "Civitai gives many files only to people with an account. For those, the app needs an API key.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton({ typeKey = true }) { Text("Add API key") }
                }
            }
        },
        confirmButton = { TextButton({ onFind(link) }, enabled = link.isNotBlank() && !state.looking) { Text("Find") } },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}

@Composable
private fun ChoiceDialog(found: List<OnlineLora>, busy: Boolean, onBack: () -> Unit, onAdd: (OnlineLora) -> Unit) {
    var chosen by remember(found) { mutableStateOf(found.first { it.problem == null }) }
    AlertDialog(
        onDismissRequest = onBack,
        title = { Text(chosen.modelName, maxLines = 3, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (found.size > 1) Text("Choose a version", Modifier.padding(bottom = 6.dp))
                for (file in found) FileRow(file, file == chosen, single = found.size == 1) { chosen = file }
                if (busy) Text("Another LoRA is on its way. Wait until it is there.", Modifier.padding(top = 10.dp))
            }
        },
        confirmButton = { TextButton({ onAdd(chosen) }, enabled = !busy) { Text("Add") } },
        dismissButton = { TextButton(onBack) { Text("Back") } },
    )
}

@Composable
private fun FileRow(file: OnlineLora, selected: Boolean, single: Boolean, onSelect: () -> Unit) = Row(
    Modifier.fillMaxWidth().selectable(selected, enabled = file.problem == null, role = Role.RadioButton, onClick = onSelect).padding(vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (!single) {
        RadioButton(selected, null, enabled = file.problem == null)
        Spacer(Modifier.width(12.dp))
    }
    Column {
        Text(file.versionName.ifBlank { file.fileName }, style = MaterialTheme.typography.bodyLarge)
        Text("${file.baseModel} · ${fileSize(file.size)}", style = MaterialTheme.typography.bodySmall)
        Text(file.problem ?: file.fileName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun KeyDialog(onDismiss: () -> Unit, onSave: (String) -> Unit) {
    // Not kept when the screen turns, because the system would write it down.
    var typed by remember { mutableStateOf("") }
    val key = Civitai.key(typed)
    val browser = LocalUriHandler.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Civitai API key") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Make one on your account page, under API Keys. It stays on this device and is sent to Civitai alone.")
                TextButton({ runCatching { browser.openUri(Civitai.KEY_PAGE) } }) { Text("Open the account page") }
                OutlinedTextField(
                    typed, { typed = it }, Modifier.fillMaxWidth(), label = { Text("API key") }, singleLine = true,
                    isError = typed.isNotBlank() && key == null, shape = MaterialTheme.shapes.medium,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
            }
        },
        confirmButton = { TextButton({ key?.let(onSave) }, enabled = key != null) { Text("Save") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

/** The key on the settings page. It is never shown again. */
@Composable
internal fun CivitaiKeySection(hasKey: Boolean, onKey: (String?) -> Unit) = Column {
    var typing by rememberSaveable { mutableStateOf(false) }
    Text("Civitai", style = MaterialTheme.typography.titleSmall)
    Text(
        if (hasKey) "The app has your API key." else "Some LoRAs can be downloaded only with an API key of your Civitai account.",
        Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row {
        TextButton({ typing = true }) { Text(if (hasKey) "Change API key" else "Add API key") }
        if (hasKey) TextButton({ onKey(null) }) { Text("Remove API key") }
    }
    if (typing) KeyDialog({ typing = false }) {
        onKey(it)
        typing = false
    }
}

@Composable
internal fun ImportCard(importing: Importing, onStop: () -> Unit) = Surface(
    Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.medium,
) {
    Column(Modifier.padding(start = 16.dp, end = 4.dp, bottom = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Adding ${importing.name}", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                Text(importing.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onStop) { Icon(AppIcons.Close, "Stop adding", Modifier.size(18.dp)) }
        }
        LinearProgressIndicator({ importing.fraction }, Modifier.fillMaxWidth().padding(end = 12.dp))
    }
}

@Composable
internal fun ImportFailureCard(text: String, onAddKey: (() -> Unit)?, onClose: () -> Unit) = Surface(
    Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium,
) {
    Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(top = 14.dp, bottom = if (onAddKey == null) 14.dp else 2.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            if (onAddKey != null) TextButton(onAddKey) { Text("Set API key") }
        }
        IconButton(onClose) { Icon(AppIcons.Close, "Close this message", Modifier.size(18.dp)) }
    }
}
