package biz.qbsystems.droidthings

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import java.util.UUID

/** A group of gallery images. An image can be in several, and [items] holds the ids. */
@Serializable
data class ImageCollection(val id: String, val name: String, val items: Set<String> = emptySet()) {
    val isFavorites get() = id == FAVORITES

    companion object {
        const val FAVORITES = "favorites"
    }
}

/** The collections. They only point to images, so nothing that happens here can harm one. */
class CollectionStore(private val settings: SettingsStore) {
    private val state = MutableStateFlow(
        settings.collections.let { kept ->
            // Favorites always exist and come first.
            listOf(kept.find { it.isFavorites } ?: ImageCollection(ImageCollection.FAVORITES, "Favorites")) + kept.filterNot { it.isFavorites }
        },
    )
    val all = state.asStateFlow()

    /** Puts the image in, or takes it out. */
    fun toggle(collection: String, item: String) =
        edit(collection) { it.copy(items = if (item in it.items) it.items - item else it.items + item) }

    /** Makes a new collection and returns its id. A name that is taken gives the collection that has it. */
    fun create(name: String, item: String? = null): String {
        val found = state.value.find { it.name.equals(name.trim(), ignoreCase = true) }
        val id = found?.id ?: UUID.randomUUID().toString()
        if (found == null) change { it + ImageCollection(id, name.trim()) }
        if (item != null) edit(id) { it.copy(items = it.items + item) }
        return id
    }

    fun rename(id: String, name: String) = edit(id) { if (it.isFavorites) it else it.copy(name = name.trim()) }

    fun remove(id: String) = change { all -> all.filterNot { it.id == id && !it.isFavorites } }

    /** The image was deleted. */
    fun forget(item: String) = change { all -> all.map { it.copy(items = it.items - item) } }

    private fun edit(id: String, edit: (ImageCollection) -> ImageCollection) =
        change { all -> all.map { if (it.id == id) edit(it) else it } }

    private fun change(edit: (List<ImageCollection>) -> List<ImageCollection>) {
        state.update(edit)
        settings.collections = state.value
    }
}
