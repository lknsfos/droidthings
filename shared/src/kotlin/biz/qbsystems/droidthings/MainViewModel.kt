package biz.qbsystems.droidthings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import biz.qbsystems.droidthings.core.Catalog
import biz.qbsystems.droidthings.core.CivitaiLink
import biz.qbsystems.droidthings.core.GenerationConfig
import biz.qbsystems.droidthings.core.ModelInfo
import biz.qbsystems.droidthings.core.ServerAddress
import biz.qbsystems.droidthings.ui.Tab
import biz.qbsystems.droidthings.ui.withRatio
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

@OptIn(FlowPreview::class)
class MainViewModel(private val app: Services) : ViewModel() {
    val platform = app.platform
    val server = app.server
    val generator = app.generator
    val gallery = app.gallery
    val sources = app.sources
    val collections = app.collections
    val imports = app.imports

    private val draftState = MutableStateFlow(app.settings.draft ?: Draft())
    val draft = draftState.asStateFlow()

    private val messageState = MutableStateFlow<String?>(null)
    val message = messageState.asStateFlow()

    // Kept here and not in the saved state: after a restart the app should open on Create.
    private val tabState = MutableStateFlow(if (server.address.value == null) Tab.SERVER else Tab.CREATE)
    val tab = tabState.asStateFlow()

    private val gridState = MutableStateFlow(app.settings.galleryAsGrid)
    val galleryAsGrid = gridState.asStateFlow()

    /** The collection that the Gallery shows, or null for all images. */
    private val collectionState = MutableStateFlow<String?>(null)
    val collection = collectionState.asStateFlow()

    private val blurState = MutableStateFlow(app.settings.blurImages)
    val blurImages = blurState.asStateFlow()

    private val queuePreviewState = MutableStateFlow(app.settings.queuePreview)
    val queuePreview = queuePreviewState.asStateFlow()

    private val backgroundHintState = MutableStateFlow(!app.settings.backgroundHintClosed)
    val backgroundHint = backgroundHintState.asStateFlow()

    private val triggerWordsState = MutableStateFlow(app.settings.triggerWords)

    /** Trigger words typed here, by the file of the LoRA. They count more than those from the Mac. */
    val triggerWords = triggerWordsState.asStateFlow()

    private val crashState = MutableStateFlow(app.crashes.read())
    val crash = crashState.asStateFlow()

    private val catalog: Catalog
        get() = server.info.value?.catalog ?: Catalog()

    init {
        sources.keepOnly((generator.queue.value.map { it.draft } + draftState.value).mapNotNull { it.source })
        viewModelScope.launch { gallery.load() }
        viewModelScope.launch {
            imports.message.collect { message ->
                if (message != null) {
                    messageState.value = message
                    imports.messageShown()
                }
            }
        }
        viewModelScope.launch { draftState.debounce(400).collect { app.settings.draft = it } }
        viewModelScope.launch {
            combine(server.info, server.recommended) { info, _ -> info }.collect { info ->
                val models = info?.catalog?.models.orEmpty()
                val current = draftState.value.config.model
                if (models.isNotEmpty() && models.none { it.file == current }) selectModel(models.first())
                // Recommended settings can arrive after the first model was picked.
                else models.find { it.file == current }?.let { if (app.settings.modelConfig(it.file) == null) resetModel(it) }
            }
        }
    }

    fun openTab(tab: Tab) {
        tabState.value = tab
    }

    fun showGalleryAsGrid(grid: Boolean) {
        gridState.value = grid
        app.settings.galleryAsGrid = grid
    }

    fun showCollection(id: String?) {
        collectionState.value = id
    }

    fun blurImages(blur: Boolean) {
        blurState.value = blur
        app.settings.blurImages = blur
    }

    fun showQueuePreview(show: Boolean) {
        queuePreviewState.value = show
        app.settings.queuePreview = show
    }

    fun closeBackgroundHint() {
        backgroundHintState.value = false
        app.settings.backgroundHintClosed = true
    }

    fun dismissCrash() {
        app.crashes.clear()
        crashState.value = null
    }

    fun edit(change: (Draft) -> Draft) = draftState.update(change)

    fun editConfig(change: (GenerationConfig) -> GenerationConfig) {
        draftState.update { it.copy(config = change(it.config)) }
        app.settings.saveModelConfig(draftState.value.config)
    }

    /** Without words, those from the Mac count again. */
    fun setTriggerWords(lora: String, words: String) {
        triggerWordsState.update { if (words.isBlank()) it - lora else it + (lora to words.trim()) }
        app.settings.triggerWords = triggerWordsState.value
    }

    /** Brings back what was last used with this model, or its recommended settings. */
    fun selectModel(model: ModelInfo) {
        val config = app.settings.modelConfig(model.file) ?: recommendedFor(model)
        draftState.update { it.copy(config = config.fitting(it.source), strength = null) }
    }

    fun resetModel(model: ModelInfo) {
        app.settings.forgetModelConfig(model.file)
        draftState.update { it.copy(config = recommendedFor(model).fitting(it.source)) }
    }

    /** Settings of another model come with their own shape, which would cut the source image. */
    private fun GenerationConfig.fitting(source: SourceImage?) =
        if (source == null) this else withRatio(source.width.toFloat() / source.height)

    /** For servers with Model Browsing off, where the file name has to be typed. */
    fun typeModel(file: String) = editConfig { it.copy(model = file.trim()) }

    private fun recommendedFor(model: ModelInfo) = server.recommended.value.configFor(model, catalog.files)

    fun generate() {
        val draft = draftState.value
        generator.add(draft, catalog.models.find { it.file == draft.config.model })
    }

    fun reuse(item: GalleryItem) {
        val source = item.source?.takeIf { sources.file(it).exists() }
        draftState.update {
            it.copy(
                prompt = item.prompt, negativePrompt = item.negativePrompt, config = item.config, seed = item.seed, count = 1,
                source = source, strength = item.strength, mask = if (source == null) emptyList() else item.mask,
            )
        }
        app.settings.saveModelConfig(item.config)
        if (item.source != null && source == null) messageState.value = "The source image is no longer kept. Choose it again."
    }

    fun copyText(text: String) = tell { platform.copyText(text) }

    fun pasteSettings() = tell {
        val text = platform.pasteText()
        if (text.isNullOrBlank()) "The clipboard is empty" else {
            takeShared(text)
            null
        }
    }

    private fun tell(action: () -> String?) {
        try {
            action()?.let { messageState.value = it }
        } catch (_: IOException) {
            messageState.value = "The clipboard is busy. Try again."
        }
    }

    /** Takes a link to Civitai or the settings of an image. */
    fun takeShared(text: String) {
        if (CivitaiLink.parse(text) == null || importSettings(text, Draft(), Catalog()) != null) return importSettings(text)
        if (server.address.value == null) {
            messageState.value = "Connect to the Mac first. Then share the link again."
            return
        }
        tabState.value = Tab.CREATE
        imports.open(text.trim())
    }

    /** Fills the Create screen from copied or shared text. */
    fun importSettings(text: String) {
        viewModelScope.launch {
            // Right after the start, the Mac has not yet said what it has.
            if (server.info.value == null && server.address.value != null) withTimeoutOrNull(MAC_ANSWER_MILLIS) {
                server.connection.first { it is Connection.Connected || it is Connection.Failed }
            }
            val imported = importSettings(text, draftState.value, catalog)
            if (imported == null) {
                messageState.value = "There are no image settings in this text"
                return@launch
            }
            draftState.value = imported.draft
            app.settings.saveModelConfig(imported.draft.config)
            tabState.value = Tab.CREATE
            messageState.value =
                if (imported.skipped.isEmpty()) "Settings added" else "Settings added. Not on this Mac: ${imported.skipped.joinToString()}"
        }
    }

    /** Starts the next image from this one. */
    fun startFrom(item: GalleryItem) = startFrom(PickedImage("From the gallery") { gallery.file(item).readBytes() })

    fun startFrom(picked: PickedImage) {
        viewModelScope.launch {
            try {
                val source = sources.add(picked)
                edit { it.startingFrom(source) }
                editConfig { it.fitting(source) }
            } catch (_: IOException) {
                messageState.value = "This image can't be opened"
            } catch (_: OutOfMemoryError) {
                messageState.value = "This image is too large for this ${platform.device}'s memory"
            }
        }
    }

    fun connect(address: ServerAddress) = server.connect(address)

    /** Keeps the lists of models and LoRAs up to date. Runs until it is cancelled. */
    suspend fun watchServer() = server.watch { generator.running.value != null }

    /** Someone is about to choose, so the lists should be up to date now. */
    fun checkServer() {
        viewModelScope.launch { server.check { generator.running.value != null } }
    }

    fun save(item: GalleryItem) {
        viewModelScope.launch {
            messageState.value = try {
                platform.save(gallery.file(item))
            } catch (_: IOException) {
                "Could not save the image"
            }
        }
    }

    fun share(item: GalleryItem) {
        viewModelScope.launch {
            messageState.value = try {
                platform.share(gallery.file(item))
            } catch (_: IOException) {
                "Could not read the image"
            }
        }
    }

    fun shareReport(report: String) {
        platform.shareReport(report)?.let { messageState.value = it }
    }

    fun delete(item: GalleryItem) {
        viewModelScope.launch {
            gallery.delete(item)
            collections.forget(item.id)
        }
    }

    fun messageShown() {
        messageState.value = null
    }

    private companion object {
        const val MAC_ANSWER_MILLIS = 6_000L
    }
}
