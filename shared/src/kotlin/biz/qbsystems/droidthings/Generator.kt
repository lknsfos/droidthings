package biz.qbsystems.droidthings

import androidx.compose.ui.graphics.ImageBitmap
import biz.qbsystems.droidthings.core.Crop
import biz.qbsystems.droidthings.core.DrawThingsException
import biz.qbsystems.droidthings.core.GenerationEvent
import biz.qbsystems.droidthings.core.Mask
import biz.qbsystems.droidthings.core.ModelInfo
import biz.qbsystems.droidthings.core.PixelImage
import biz.qbsystems.droidthings.core.ServerAddress
import biz.qbsystems.droidthings.core.Stage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.random.Random

data class Running(
    /** The id of the [QueueItem] being made. */
    val id: String,
    val image: Int,
    val count: Int,
    val steps: Int,
    val stage: Stage = Stage.STARTING,
    val step: Int = 0,
    val preview: ImageBitmap? = null,
    /** When this image should be done, by the system clock. Null until the first step is done. */
    val readyAt: Long? = null,
    /** The same for the last image of this job. */
    val allReadyAt: Long? = null,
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

    fun timeLeft(now: Long): String? {
        val left = (readyAt ?: return null) - now
        val text = if (left <= 0) "Almost done" else "About ${aboutText(left)} left"
        val all = allReadyAt?.takeIf { image < count } ?: return text
        return "$text · ${aboutText((all - now).coerceAtLeast(1))} for all $count"
    }
}

/** One press of Generate. */
@Serializable
data class QueueItem(
    val id: String,
    val draft: Draft,
    val modelName: String,
    val modelVersion: String?,
    /** Images already made, so that a job goes on where it stopped. */
    val done: Int = 0,
    val error: String? = null,
)

/** Works through the queue outside of any screen, so it goes on while the app is in the background. */
class Generator(
    private val platform: Platform,
    private val server: ServerRepository,
    private val settings: SettingsStore,
    private val gallery: GalleryStore,
    private val sources: SourceStore,
    private val scope: CoroutineScope,
) {
    private val runningState = MutableStateFlow<Running?>(null)

    /** Null when nothing is being made. */
    val running = runningState.asStateFlow()

    private val queueState = MutableStateFlow(settings.queue)

    /** Waiting and failed jobs. While [running] is set, the job with its id is the one being made. */
    val queue = queueState.asStateFlow()

    private var worker: Job? = null
    private var current: Job? = null

    /** How long the last image took after its last step, for decoding and the transfer, and what it was made with. */
    private var ending: Pair<List<Any>, Long>? = null

    /** How often jobs lost the connection since the last finished image, so that nothing is tried forever. */
    private var losses = 0

    init {
        scope.launch { server.connection.collect { carryOn() } }
    }

    fun add(draft: Draft, model: ModelInfo?) {
        change { it + QueueItem(UUID.randomUUID().toString(), draft, model?.name ?: draft.config.model, model?.version) }
        resume()
    }

    fun retry(id: String) {
        losses = 0
        change { items -> items.map { if (it.id == id) it.copy(error = null) else it } }
        resume()
    }

    /** Removes a job, and stops it if it is being made. */
    fun remove(id: String) {
        change { items -> items.filterNot { it.id == id } }
        if (runningState.value?.id == id) current?.cancel()
    }

    fun cancel() {
        runningState.value?.let { remove(it.id) }
    }

    fun clear() {
        change { emptyList() }
        current?.cancel()
    }

    /** Stops now and keeps every job until someone resumes the queue. */
    fun pause() {
        worker?.cancel()
        settings.interrupted = false
    }

    /** Stops now, and goes on by itself when the app is opened again. */
    fun interrupt() {
        worker?.cancel()
    }

    /** Goes on after a lost connection, or after the system ended the app, as soon as the Mac answers. */
    fun carryOn() {
        if (!settings.interrupted || worker?.isActive == true || losses >= MAX_LOSSES) return
        if (server.connection.value !is Connection.Connected) return
        change { items -> items.map { if (it.error == UNREACHABLE) it.copy(error = null) else it } }
        resume()
    }

    fun resume() {
        if (worker?.isActive == true || server.address.value == null) return
        val first = next() ?: return
        // Set before the platform is told, because the Android service ends itself when nothing runs.
        runningState.value = first.running()
        settings.interrupted = true
        platform.onWorkStarted()
        worker = scope.launch {
            try {
                while (true) {
                    val item = next()
                    if (item == null) {
                        settings.interrupted = false
                        break
                    }
                    runningState.value = item.running()
                    val job = launch { work(item) }
                    current = job
                    job.join()
                    // Without a connection every other job would fail as well.
                    if (queueState.value.find { it.id == item.id }?.error == UNREACHABLE) break
                }
            } finally {
                runningState.value = null
            }
        }
    }

    private fun next() = queueState.value.firstOrNull { it.error == null }

    private fun QueueItem.running() = Running(id, done + 1, draft.count, draft.steps)

    private fun change(edit: (List<QueueItem>) -> List<QueueItem>) {
        queueState.update(edit)
        settings.queue = queueState.value
    }

    private fun update(id: String, edit: (QueueItem) -> QueueItem) =
        change { items -> items.map { if (it.id == id) edit(it) else it } }

    private suspend fun work(item: QueueItem) {
        val address = server.address.value ?: return
        val config = item.draft.config
        val source = try {
            item.draft.source?.let { sources.pixels(it, config.width, config.height) }
        } catch (_: IOException) {
            update(item.id) { it.copy(error = "The source image can't be read. Remove this job and choose the image again.") }
            return
        }
        val mask = item.draft.source?.takeIf { item.draft.mask.isNotEmpty() }?.let {
            withContext(Dispatchers.Default) { Mask.of(item.draft.mask, Crop(it.width, it.height, config.width, config.height)) }
        }
        // Sent without a mask, the whole image would change.
        if (mask?.isEmpty == true) {
            update(item.id) { it.copy(error = "The painted area is outside the new image. Remove this job and paint it again, or choose another shape.") }
            return
        }
        val error = try {
            server.client(address).use { client ->
                // Jobs added while the Mac was out of reach don't know yet whether their model edits.
                val draft = if (source == null || item.draft.strength != null) item.draft else {
                    val catalog = (server.info.value ?: server.ask(client)).catalog
                    item.draft.copy(strength = item.draft.strengthFor(catalog.edits(config)))
                }
                val job = item.copy(draft = draft)
                val specifications = if (config.loras.isEmpty()) emptyList() else {
                    val known = (server.info.value ?: server.ask(client)).catalog.loras
                    config.loras.mapNotNull { lora -> known.find { it.file == lora.file }?.specification }
                }
                for (index in item.done until draft.count) {
                    val seed = draft.seed?.let { (it + index) and 0xffffffffL } ?: Random.nextLong(1L shl 32)
                    runningState.value = Running(item.id, index + 1, draft.count, draft.steps)
                    val started = System.currentTimeMillis()
                    val clock = StepClock(started)
                    var lastStep = started
                    val kind = listOf(draft.config.model, draft.config.width, draft.config.height)
                    client.generate(
                        draft.config, seed, draft.prompt, draft.negativePrompt, item.modelVersion, source, draft.strengthFor(false), mask, specifications,
                    )
                        .collect { event ->
                            when (event) {
                                is GenerationEvent.Progress -> {
                                    val now = System.currentTimeMillis()
                                    if (event.stage == Stage.SAMPLING) {
                                        clock.onStep(event.step, now)
                                        lastStep = now
                                    }
                                    onProgress(event, clock.perStep, now, ending?.takeIf { it.first == kind }?.second ?: 0)
                                }
                                is GenerationEvent.Finished -> {
                                    val now = System.currentTimeMillis()
                                    ending = kind to now - lastStep
                                    event.images.forEachIndexed { n, image -> save(job, seed, n, image, now - started) }
                                }
                            }
                        }
                    losses = 0
                    update(item.id) { it.copy(done = index + 1) }
                }
            }
            change { items -> items.filterNot { it.id == item.id } }
            return
        } catch (e: CancellationException) {
            throw e
        } catch (e: DrawThingsException) {
            if (e.reason == DrawThingsException.Reason.UNREACHABLE) {
                losses++
                // Only this connection broke, as when the phone changes networks. The job starts over.
                if (losses < MAX_LOSSES && answers(address)) return
                server.lost(address)
                UNREACHABLE
            } else e.userMessage()
        } catch (_: IOException) {
            "The image arrived but could not be saved. Check the free space on this ${platform.device}."
        } catch (_: OutOfMemoryError) {
            "The image is too large for this ${platform.device}'s memory. Try a smaller size or turn off upscaling on the Mac."
        } catch (e: IllegalArgumentException) {
            "This job could not be sent: ${e.message}"
        }
        update(item.id) { it.copy(error = error) }
    }

    private suspend fun answers(address: ServerAddress) = try {
        server.client(address).use { it.connect() }
        true
    } catch (_: DrawThingsException) {
        false
    }

    private fun onProgress(event: GenerationEvent.Progress, perStep: Long?, now: Long, ending: Long) {
        val current = runningState.value ?: return
        // The stages after the last step bring no new numbers.
        val measured = event.stage == Stage.SAMPLING
        val readyAt = if (!measured) current.readyAt else perStep?.let { now + it * (current.steps - event.step).coerceAtLeast(0) + ending }
        val allReadyAt =
            if (!measured) current.allReadyAt else perStep?.let { readyAt!! + (it * current.steps + ending) * (current.count - current.image) }
        runningState.value = current.copy(
            stage = event.stage,
            step = event.step,
            preview = event.preview?.let(platform::imageBitmap) ?: current.preview,
            readyAt = readyAt,
            allReadyAt = allReadyAt,
        )
    }

    private suspend fun save(job: QueueItem, seed: Long, part: Int, image: PixelImage, took: Long) {
        val now = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
        val item = GalleryItem(
            id = "$now-$seed" + if (part > 0) "-$part" else "",
            createdAt = System.currentTimeMillis(),
            prompt = job.draft.prompt,
            negativePrompt = job.draft.negativePrompt,
            modelName = job.modelName,
            config = job.draft.config,
            seed = seed,
            width = image.width,
            height = image.height,
            source = job.draft.source,
            strength = job.draft.strength.takeIf { job.draft.source != null },
            took = took,
            mask = if (job.draft.source == null) emptyList() else job.draft.mask,
        )
        gallery.add(item, image)
    }

    private companion object {
        const val MAX_LOSSES = 3
        val UNREACHABLE = DrawThingsException(DrawThingsException.Reason.UNREACHABLE).userMessage()
    }
}
