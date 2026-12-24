package biz.qbsystems.droidthings.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import biz.qbsystems.droidthings.GalleryItem
import biz.qbsystems.droidthings.ImageCollection

/** The collections and what can be done with them. [selected] is null while all images are shown. */
class Collections(
    val all: List<ImageCollection> = emptyList(),
    val selected: String? = null,
    val select: (String?) -> Unit = {},
    val toggle: (collection: String, item: String) -> Unit = { _, _ -> },
    /** Makes a collection, with this image in it if there is one, and returns its id. */
    val create: (name: String, item: String?) -> String = { _, _ -> "" },
    val rename: (id: String, name: String) -> Unit = { _, _ -> },
    val remove: (id: String) -> Unit = {},
) {
    val current: ImageCollection? get() = all.find { it.id == selected }

    fun isFavorite(item: GalleryItem) = all.any { it.isFavorites && item.id in it.items }
}

/** Chooses what the Gallery shows. Without [editable] no collections can be added. */
@Composable
internal fun CollectionChips(collections: Collections, editable: Boolean) = Row(
    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    var naming by remember { mutableStateOf(false) }
    FilterChip(collections.current == null, { collections.select(null) }, { Text("All") })
    for (collection in collections.all) {
        FilterChip(
            collection.id == collections.selected, { collections.select(collection.id) }, { Text(collection.name) },
            leadingIcon = if (collection.isFavorites) ({ Icon(AppIcons.Star, null, Modifier.size(16.dp)) }) else null,
        )
    }
    if (editable) FilterChip(false, { naming = true }, { Text("+ New") })
    if (naming) NameDialog("New collection", "", { naming = false }) { collections.select(collections.create(it, null)) }
}

/** Renames and deletes the collection that is shown. Favorites stay as they are. */
@Composable
internal fun CollectionMenu(collections: Collections) {
    val current = collections.current?.takeIf { !it.isFavorites } ?: return
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    Box {
        IconButton({ menu = true }) { Icon(AppIcons.More, "Change this collection") }
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem({ Text("Rename") }, {
                menu = false
                renaming = true
            })
            DropdownMenuItem({ Text("Delete collection") }, {
                menu = false
                deleting = true
            })
        }
    }
    if (renaming) NameDialog("Rename collection", current.name, { renaming = false }) { collections.rename(current.id, it) }
    if (deleting) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text("Delete “${current.name}”?") },
        text = { Text("Its images stay in the gallery.") },
        confirmButton = {
            TextButton({
                deleting = false
                collections.select(null)
                collections.remove(current.id)
            }) { Text("Delete") }
        },
        dismissButton = { TextButton({ deleting = false }) { Text("Keep") } },
    )
}

@Composable
internal fun FavoriteButton(item: GalleryItem, collections: Collections) {
    val favorite = collections.isFavorite(item)
    IconButton({ collections.toggle(ImageCollection.FAVORITES, item.id) }) {
        Icon(
            if (favorite) AppIcons.StarFilled else AppIcons.Star, if (favorite) "Remove from favorites" else "Add to favorites",
            Modifier.size(20.dp), tint = if (favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Ticks the collections that an image is in. */
@Composable
internal fun CollectionsDialog(item: GalleryItem, collections: Collections, onClose: () -> Unit) {
    var name by remember { mutableStateOf("") }
    fun close() {
        // A typed name counts, also without a press on Add.
        if (name.isNotBlank()) collections.create(name, item.id)
        onClose()
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Collections") },
        text = {
            Column {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    for (collection in collections.all) {
                        val inside = item.id in collection.items
                        Row(
                            Modifier.fillMaxWidth().toggleable(inside, role = Role.Checkbox) { collections.toggle(collection.id, item.id) }
                                .heightIn(min = 48.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(inside, null)
                            Spacer(Modifier.width(12.dp))
                            Text(collection.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NameField(name, { name = it }, "New collection", Modifier.weight(1f))
                    TextButton({
                        collections.create(name, item.id)
                        name = ""
                    }, enabled = name.isNotBlank()) { Text("Add") }
                }
            }
        },
        confirmButton = { TextButton(::close) { Text("Done") } },
    )
}

@Composable
private fun NameField(name: String, onName: (String) -> Unit, label: String, modifier: Modifier = Modifier) = OutlinedTextField(
    name, { onName(it.take(40)) }, modifier, label = { Text(label) }, singleLine = true, shape = MaterialTheme.shapes.medium,
    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
)

@Composable
private fun NameDialog(title: String, before: String, onClose: () -> Unit, onName: (String) -> Unit) {
    var name by remember { mutableStateOf(before) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = { NameField(name, { name = it }, "Name", Modifier.fillMaxWidth()) },
        confirmButton = {
            TextButton({
                onName(name)
                onClose()
            }, enabled = name.isNotBlank()) { Text("Save") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}
