package biz.qbsystems.droidthings

import biz.qbsystems.droidthings.core.Civitai
import biz.qbsystems.droidthings.core.CivitaiException
import biz.qbsystems.droidthings.core.DrawThingsClient
import biz.qbsystems.droidthings.core.DrawThingsException
import biz.qbsystems.droidthings.core.LoraConverter
import biz.qbsystems.droidthings.core.LoraFormatException
import biz.qbsystems.droidthings.core.OnlineLora
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale

/** A LoRA on its way from Civitai to Draw Things. */
data class Importing(val name: String, val step: Step = Step.DOWNLOADING, val fraction: Float = 0f) {
    enum class Step(val label: String) {
        DOWNLOADING("Downloading from Civitai"), CONVERTING("Converting for Draw Things"), SENDING("Sending to the Mac"),
    }

    val label get() = step.label
}

data class ImportState(
    /** Whether the dialog that asks for a link is open. */
    val open: Boolean = false,
    val link: String = "", val looking: Boolean = false,
    /** What is behind the link. Empty until something was found. */
    val found: List<OnlineLora> = emptyList(),
    /** Why nothing was found. */
    val error: String? = null,
    val hasKey: Boolean = false,
    val working: Importing? = null,
    /** Why the last one was not added. Stays until it is closed, because it often says what to do. */
    val failure: String? = null,
    /** Whether an API key would help with the [failure]. */
    val failureNeedsKey: Boolean = false,
)

/** "9.7 MB", "815 MB" or "1.6 GB". */
fun fileSize(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "%.1f GB".format(Locale.US, bytes / 1e9)
    bytes >= 10_000_000 -> "${bytes / 1_000_000} MB"
    else -> "%.1f MB".format(Locale.US, bytes / 1e6)
}

/** Fetches LoRAs from Civitai, converts them and puts them on the Mac. */
class LoraImports(
    private val platform: Platform,
    private val server: ServerRepository,
    private val settings: SettingsStore,
    /** Emptied after every import, and at the start in case the app was closed half way. */
    private val folder: File,
    private val scope: CoroutineScope,
    private val site: String,
) {
    /** Why this device can't do it. The message is for the person. */
    private class Problem(message: String) : Exception(message)

    private val mutableState = MutableStateFlow(ImportState(hasKey = settings.civitaiKey != null))
    val state = mutableState.asStateFlow()

    private val messageState = MutableStateFlow<String?>(null)

    /** How the last one ended, to be shown once. */
    val message = messageState.asStateFlow()

    private var search: Job? = null
    private var worker: Job? = null

    init {
        folder.deleteRecursively()
    }

    private fun civitai() = Civitai(settings.civitaiKey, site)

    /** Opens the dialog. With a [link], it looks there at once. */
    fun open(link: String = "") {
        search?.cancel()
        mutableState.update { it.copy(open = true, link = link, looking = false, found = emptyList(), error = null) }
        if (link.isNotBlank()) look(link)
    }

    fun close() {
        search?.cancel()
        mutableState.update { it.copy(open = false, link = "", looking = false, found = emptyList(), error = null) }
    }

    /** Asks what is behind the [link]. */
    fun look(link: String) {
        search?.cancel()
        mutableState.update { it.copy(link = link, looking = true, found = emptyList(), error = null) }
        search = scope.launch {
            try {
                val found = civitai().look(link)
                mutableState.update { it.copy(looking = false, found = found) }
            } catch (e: CivitaiException) {
                mutableState.update { it.copy(looking = false, error = e.message) }
            }
        }
    }

    fun forgetFound() {
        search?.cancel()
        mutableState.update { it.copy(looking = false, found = emptyList(), error = null) }
    }

    /** Null removes it. */
    fun setKey(key: String?) {
        settings.civitaiKey = key
        mutableState.update { it.copy(hasKey = key != null) }
    }

    /** Adds one of the files that were found. One at a time. */
    fun add(lora: OnlineLora) {
        val address = server.address.value ?: return
        if (worker?.isActive == true) return
        close()
        mutableState.update { it.copy(working = Importing(lora.modelName), failure = null) }
        platform.onWorkStarted()
        worker = scope.launch {
            try {
                val specification = withContext(Dispatchers.IO) { server.client(address).use { run(lora, it) } }
                settings.addedLoras += fileName(lora) to specification
                server.refresh()
                messageState.value = "${lora.modelName} is on the Mac now. You find it under Add LoRA."
            } catch (e: CivitaiException) {
                fail(lora, e.message, e.needsKey)
            } catch (e: Problem) {
                fail(lora, e.message)
            } catch (e: LoraFormatException) {
                fail(
                    lora,
                    when (e.reason) {
                        LoraFormatException.Reason.OTHER_KIND -> "It is a LoHa, LoKr or DoRA, and the app can't convert those."
                        LoraFormatException.Reason.OTHER_MODEL -> "Civitai lists it for ${lora.baseModel}, but it is made for something else."
                        LoraFormatException.Reason.BROKEN -> "It is built in a way that the app does not know."
                    },
                )
            } catch (e: DrawThingsException) {
                fail(
                    lora,
                    when (e.reason) {
                        DrawThingsException.Reason.UNREACHABLE -> "The Mac did not answer. Check that Draw Things is open there and that both devices are on the same network."
                        DrawThingsException.Reason.WRONG_SECRET -> "The shared secret is wrong."
                        DrawThingsException.Reason.TLS_MISMATCH -> "The TLS switch does not match Draw Things."
                        else -> "Draw Things did not take it: ${e.message}"
                    },
                )
            } catch (_: IOException) {
                fail(lora, "The file could not be read or written on this ${platform.device}.")
            } catch (_: OutOfMemoryError) {
                fail(lora, "It is too large for this ${platform.device}'s memory.")
            } finally {
                mutableState.update { it.copy(working = null) }
            }
        }
    }

    private fun fail(lora: OnlineLora, reason: String?, needsKey: Boolean = false) =
        mutableState.update { it.copy(failure = "${lora.modelName} was not added. $reason", failureNeedsKey = needsKey) }

    /** Returns what Draw Things has to be told about the file with every request. */
    private suspend fun run(lora: OnlineLora, mac: DrawThingsClient): JsonObject {
        try {
            val name = fileName(lora)
            // Someone added it from another device, or this app was installed anew.
            val isThere = mac.has(name)
            if (isThere && lora.versions.size == 1) return specification(lora, lora.versions.single())
            folder.mkdirs()
            // For the download and for what is made from it.
            val needed = lora.size * 2 + SPARE
            if (folder.usableSpace < needed) throw Problem("This ${platform.device} is almost full. It needs ${fileSize(needed)} of free space for a while.")

            val source = File(folder, "download.safetensors")
            show(Importing.Step.DOWNLOADING, 0f)
            civitai().download(lora, source) { show(Importing.Step.DOWNLOADING, it) }
            val version = lora.versions.singleOrNull() ?: LoraConverter.animaVersion(source)
            if (isThere) return specification(lora, version)

            show(Importing.Step.CONVERTING, 0f)
            val converted = File(folder, "converted.ckpt")
            val context = currentCoroutineContext()
            LoraConverter.convert(source, converted, version) {
                context.ensureActive()
                show(Importing.Step.CONVERTING, it)
            }
            source.delete()

            show(Importing.Step.SENDING, 0f)
            val size = converted.length()
            // An upload replaces a file of the same name without asking, so this looks again.
            if (!mac.has(name)) converted.inputStream().buffered().use { data ->
                mac.upload(name, size, sha256(converted), data) { show(Importing.Step.SENDING, it.toFloat() / size) }
            }
            return specification(lora, version)
        } finally {
            folder.deleteRecursively()
        }
    }

    private fun show(step: Importing.Step, fraction: Float) =
        mutableState.update { it.copy(working = it.working?.copy(step = step, fraction = fraction)) }

    private fun sha256(file: File): ByteArray = file.inputStream().use { input ->
        val hash = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(1 shl 16)
        while (true) hash.update(buffer, 0, input.read(buffer).takeIf { it >= 0 } ?: break)
        hash.digest()
    }

    /** Describes the LoRA in the way Draw Things does in its own list. */
    private fun specification(lora: OnlineLora, version: String) = JsonObject(
        mapOf("name" to lora.title, "file" to fileName(lora), "prefix" to lora.triggerWords, "version" to version).mapValues { JsonPrimitive(it.value) },
    )

    fun closeFailure() = mutableState.update { it.copy(failure = null) }

    fun cancel() {
        worker?.cancel()
    }

    fun messageShown() {
        messageState.value = null
    }

    internal companion object {
        const val SPARE = 300_000_000L

        /** Ends with a part of the checksum, so the same name always means the same LoRA, and no other file has it. */
        fun fileName(lora: OnlineLora): String {
            val title = lora.title.lowercase().map { if (it in 'a'..'z' || it in '0'..'9' || it == '.') it else '_' }.joinToString("")
                .replace(Regex("_+"), "_").take(100).trim('_', '.').ifEmpty { "civitai_${lora.version}" }
            return "${title}_${lora.sha256.take(8)}_lora_f16.ckpt"
        }
    }
}
