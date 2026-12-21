package biz.qbsystems.droidthings

import android.content.Context
import android.graphics.Bitmap
import biz.qbsystems.droidthings.core.DrawThingsException
import biz.qbsystems.droidthings.core.GenerationEvent
import biz.qbsystems.droidthings.core.ModelInfo
import biz.qbsystems.droidthings.core.PixelImage
import biz.qbsystems.droidthings.core.Stage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.random.Random

data class Running(
    val image: Int,
    val count: Int,
    val steps: Int,
    val stage: Stage = Stage.STARTING,
    val step: Int = 0,
    val preview: Bitmap? = null,
) {
    /** Null while there is nothing to measure. */
    val fraction: Float?
        get() = when (stage) {
            Stage.STARTING, Stage.ENCODING_TEXT -> null
            Stage.SAMPLING -> (step.toFloat() / steps).coerceIn(0f, 1f)
            else -> 1f
        }

    val label: String
        get() {
            val text = when (stage) {
                Stage.STARTING -> "Waiting for the Mac"
                Stage.ENCODING_TEXT -> "Reading the prompt"
                Stage.SAMPLING -> if (step == 0) "Starting to draw" else "Step $step of $steps"
                Stage.DECODING -> "Finishing"
                Stage.UPSCALING -> "Upscaling"
                Stage.DOWNLOADING -> "Downloading"
            }
            return if (count > 1) "Image $image of $count · $text" else text
        }
}

/** Runs generations outside of any screen, so they go on while the app is in the background. */
class Generator(
    private val context: Context,
    private val server: ServerRepository,
    private val gallery: GalleryStore,
    private val scope: CoroutineScope,
) {
    private val runningState = MutableStateFlow<Running?>(null)
    val running = runningState.asStateFlow()

    private val latestState = MutableStateFlow<GalleryItem?>(null)
    val latest = latestState.asStateFlow()

    private val errorState = MutableStateFlow<String?>(null)
    val error = errorState.asStateFlow()

    private var job: Job? = null

    fun start(draft: Draft, model: ModelInfo?) {
        val address = server.address.value ?: return
        if (runningState.value != null) return
        errorState.value = null
        runningState.value = Running(1, draft.count, draft.config.steps)
        GenerationService.start(context)
        job = scope.launch {
            try {
                server.client(address).use { client ->
                    repeat(draft.count) { index ->
                        val seed = draft.seed?.let { (it + index) and 0xffffffffL } ?: Random.nextLong(1L shl 32)
                        runningState.value = Running(index + 1, draft.count, draft.config.steps)
                        client.generate(draft.config, seed, draft.prompt, draft.negativePrompt, model?.version)
                            .collect { event ->
                                when (event) {
                                    is GenerationEvent.Progress -> onProgress(event)
                                    is GenerationEvent.Finished ->
                                        event.images.forEachIndexed { n, image -> save(draft, model, seed, n, image) }
                                }
                            }
                    }
                }
            } catch (e: DrawThingsException) {
                errorState.value = e.userMessage()
            } catch (_: IOException) {
                errorState.value = "The image arrived but could not be saved. Check the free space on this phone."
            } finally {
                runningState.value = null
            }
        }
    }

    fun cancel() {
        job?.cancel()
    }

    fun dismissError() {
        errorState.value = null
    }

    private fun onProgress(event: GenerationEvent.Progress) {
        val current = runningState.value ?: return
        runningState.value = current.copy(
            stage = event.stage,
            step = event.step,
            preview = event.preview?.toBitmap() ?: current.preview,
        )
    }

    private suspend fun save(draft: Draft, model: ModelInfo?, seed: Long, part: Int, image: PixelImage) {
        val now = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
        val item = GalleryItem(
            id = "$now-$seed" + if (part > 0) "-$part" else "",
            createdAt = System.currentTimeMillis(),
            prompt = draft.prompt,
            negativePrompt = draft.negativePrompt,
            modelName = model?.name ?: draft.config.model,
            config = draft.config,
            seed = seed,
            width = image.width,
            height = image.height,
        )
        gallery.add(item, image.toBitmap())
        latestState.value = item
    }

    private fun PixelImage.toBitmap(): Bitmap = Bitmap.createBitmap(argb, width, height, Bitmap.Config.ARGB_8888)
}
