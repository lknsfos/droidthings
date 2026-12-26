package biz.qbsystems.droidthings.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URISyntaxException
import java.security.MessageDigest

/** Why there is nothing to get. The message is for the person. */
class CivitaiException(message: String, val needsKey: Boolean = false) : Exception(message)

/** Points to a page or a file on Civitai. At least one of [model] and [version] is there. */
data class CivitaiLink(val model: Long?, val version: Long?, val file: Long? = null) {
    companion object {
        private val HOSTS = setOf("civitai.com", "www.civitai.com", "civitai.red", "www.civitai.red", "civitai.green", "www.civitai.green")
        private val PAGE = Regex("/(?:[a-z]{2}(?:-[A-Za-z]{2})?/)?models/(\\d{1,15})(?:/.*)?")
        private val DOWNLOAD = Regex("/api/download/models/(\\d{1,15})/?")

        /** Finds the first link to Civitai in the text. Null if there is none. */
        fun parse(text: String): CivitaiLink? = text.split(Regex("\\s+")).firstNotNullOfOrNull(::link)

        private fun link(word: String): CivitaiLink? {
            val uri = try {
                URI(if ("://" in word) word else "https://$word")
            } catch (_: URISyntaxException) {
                return null
            }
            if (uri.scheme?.lowercase() !in setOf("http", "https") || uri.host?.lowercase() !in HOSTS || uri.userInfo != null) return null
            val query = uri.rawQuery.orEmpty().split('&').associate { it.substringBefore('=') to it.substringAfter('=', "") }
            fun number(key: String) = query[key]?.takeIf { it.length <= 15 }?.toLongOrNull()?.takeIf { it > 0 }
            DOWNLOAD.matchEntire(uri.path.orEmpty())?.let { return CivitaiLink(null, it.groupValues[1].toLong(), number("fileId")) }
            return PAGE.matchEntire(uri.path.orEmpty())?.let { CivitaiLink(it.groupValues[1].toLong(), number("modelVersionId")) }
        }
    }
}

/** One file that Civitai offers. */
data class OnlineLora(
    /** The number of the version that it belongs to. */
    val version: Long, val file: Long, val modelName: String, val versionName: String, val fileName: String, val size: Long,
    /** Civitai's name for the kind of model that it is made for. */
    val baseModel: String,
    val sha256: String, val url: String, val triggerWords: String,
    /** Draw Things' names for that kind of model. If there are two, the file has to tell. */
    val versions: List<String>,
    /** Why this one can't be added. Null if it can. */
    val problem: String? = null,
) {
    val title get() = listOf(modelName, versionName.trim()).filter { it.isNotEmpty() }.joinToString(" ")
}

/** Kinds of models that can be converted, by the name that Civitai gives them. */
internal enum class Family(val names: Set<String>, vararg versions: String) {
    Z_IMAGE(setOf("ZImageTurbo", "ZImageBase"), "z_image"),
    KREA_2(setOf("Krea 2", "Krea 2 Turbo"), "krea_2"),
    ANIMA(setOf("Anima", "Anima Turbo"), "cosmos2.5_2b", "cosmos2.5_2.9b"),
    FLUX_1(setOf("Flux.1 D", "Flux.1 S", "Flux.1 Krea", "Flux.1 Kontext", "Chroma"), "flux1"),
    FLUX_2(setOf("Flux.2 D"), "flux2"),
    FLUX_2_9B(setOf("Flux.2 Klein 9B", "Flux.2 Klein 9B-base"), "flux2_9b"),
    FLUX_2_4B(setOf("Flux.2 Klein 4B", "Flux.2 Klein 4B-base"), "flux2_4b"),
    QWEN(setOf("Qwen"), "qwen_image"),
    SDXL(
        setOf("SDXL 1.0", "SDXL 0.9", "SDXL 1.0 LCM", "SDXL Lightning", "SDXL Hyper", "SDXL Turbo", "Pony", "Illustrious", "NoobAI"),
        "sdxl_base_v0.9",
    ),
    SD_1(setOf("SD 1.4", "SD 1.5", "SD 1.5 LCM", "SD 1.5 Hyper"), "v1"),
    ;

    val versions = versions.toList()

    companion object {
        fun of(baseModel: String) = entries.find { baseModel in it.names }
    }
}

/** Reads pages and files of Civitai. The [key] belongs to an account there. Some files are only for people who have one. */
class Civitai(private val key: String?, private val site: String = SITE) {
    @Serializable
    private class Model(val name: String = "", val type: String = "", val modelVersions: List<Version> = emptyList())

    @Serializable
    private class Version(
        val id: Long, val name: String = "", val modelId: Long? = null, val baseModel: String? = null,
        val trainedWords: List<String> = emptyList(), val usageControl: String? = null, val status: String? = null,
        val files: List<Item> = emptyList(), val model: Owner? = null,
    )

    @Serializable
    private class Owner(val name: String = "", val type: String = "")

    @Serializable
    private class Item(
        val id: Long, val name: String = "", val sizeKB: Double = 0.0, val type: String = "", val virusScanResult: String? = null,
        val hashes: Map<String, String> = emptyMap(),
    )

    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    /** Everything that can be added from this link. Throws a [CivitaiException] if there is nothing. */
    suspend fun look(text: String): List<OnlineLora> {
        val link = CivitaiLink.parse(text) ?: throw CivitaiException("This is not a link to a model on Civitai.")
        val files = files(link)
        if (files.all { it.problem != null }) throw CivitaiException(files.first().problem!!)
        return files
    }

    private suspend fun files(link: CivitaiLink): List<OnlineLora> {
        val (owner, versions) = if (link.version != null) {
            val version = ask<Version>("model-versions/${link.version}")
            if (link.model != null && version.modelId != null && version.modelId != link.model) {
                throw CivitaiException("The version in this link belongs to another model.")
            }
            (version.model ?: Owner()) to listOf(version)
        } else {
            val model = ask<Model>("models/${link.model}")
            Owner(model.name, model.type) to model.modelVersions
        }
        if (owner.type == "DoRA") throw CivitaiException("“${owner.name}” is a DoRA. The app can't convert those.")
        if (owner.type !in LORAS) throw CivitaiException("“${owner.name}” is not a LoRA. Civitai lists it as ${owner.type}.")
        val files = versions.flatMap { version ->
            version.files.filter { it.type in WEIGHTS && (link.file == null || it.id == link.file) }.map { file(owner, version, it) }
        }
        if (files.isEmpty()) throw CivitaiException("There is no LoRA file on this page.")
        return files
    }

    private fun file(owner: Owner, version: Version, item: Item): OnlineLora {
        val base = version.baseModel ?: "an unknown model"
        val family = Family.of(base)
        val sha256 = item.hashes["SHA256"]?.lowercase()?.takeIf { it.matches(Regex("[0-9a-f]{64}")) }
        val problem = when {
            family == null -> "This LoRA is for $base, which the app can't convert for Draw Things."
            !item.name.endsWith(".safetensors", ignoreCase = true) -> "Only .safetensors files can be converted, and this one is ${item.name}."
            version.usageControl != null && version.usageControl != "Download" -> "Its author does not allow downloads."
            item.virusScanResult == "Danger" -> "Civitai found something dangerous in this file."
            sha256 == null -> "Civitai has no checksum for this file yet. Try again later."
            else -> null
        }
        return OnlineLora(
            version.id, item.id, owner.name.trim().ifEmpty { "LoRA ${version.id}" }, version.name, item.name, (item.sizeKB * 1024).toLong(), base,
            sha256.orEmpty(),
            url = "$site/api/download/models/${version.id}?fileId=${item.id}",
            // Some authors put several words into one entry, with commas at the end.
            triggerWords = version.trainedWords.flatMap { it.split(',') }.map { it.trim() }.filter { it.isNotEmpty() }
                .distinctBy { it.lowercase() }.joinToString(", ").take(MAX_WORDS),
            versions = family?.versions.orEmpty(),
            problem = problem,
        )
    }

    private suspend inline fun <reified T> ask(path: String): T {
        val text = connect("$site/api/v1/$path", "This page does not exist on Civitai, or it needs an account.") { http ->
            http.inputStream.use { it.text(MAX_PAGE) }
        }
        return try {
            json.decodeFromString<T>(text)
        } catch (_: SerializationException) {
            throw CivitaiException("Civitai gave an answer that this version of the app does not understand.")
        }
    }

    /** Saves the file and compares its checksum. */
    suspend fun download(file: OnlineLora, target: File, onProgress: (Float) -> Unit) {
        val hash = MessageDigest.getInstance("SHA-256")
        // Civitai rounds the size.
        val most = file.size + 1_000_000
        connect(file.url, "This file is no longer on Civitai.") { http ->
            if (http.contentType.orEmpty().startsWith("text/html")) throw needsKey()
            var arrived = 0L
            http.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(1 shl 16)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        arrived += count
                        if (arrived > most) throw CivitaiException("The file is larger than Civitai said. It was not added.")
                        hash.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                        onProgress((arrived.toFloat() / file.size.coerceAtLeast(1)).coerceAtMost(1f))
                    }
                }
            }
        }
        if (hash.digest().toHexString() != file.sha256) throw CivitaiException("The file arrived damaged. Try again.")
    }

    /** Follows redirects by hand, because the key is for Civitai alone and the files are on other servers. */
    private suspend fun <T> connect(address: String, missing: String, read: suspend (HttpURLConnection) -> T): T = withContext(Dispatchers.IO) {
        val home = URI(site)
        var uri = URI(address)
        repeat(MAX_REDIRECTS) {
            val http = uri.toURL().openConnection() as HttpURLConnection
            // Reading does not notice when it is no longer wanted, so another thread ends the connection then.
            val guard = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    http.disconnect()
                }
            }
            try {
                http.instanceFollowRedirects = false
                http.connectTimeout = 15_000
                http.readTimeout = 60_000
                http.setRequestProperty("User-Agent", "DroidThings")
                val atHome = uri.scheme == home.scheme && uri.authority == home.authority
                if (key != null && atHome) http.setRequestProperty("Authorization", "Bearer $key")
                val status = http.responseCode
                when {
                    status in 200..299 -> return@withContext read(http)
                    status in 300..399 -> {
                        uri = uri.resolve(http.getHeaderField("Location") ?: throw IOException("A redirect without a target"))
                        if (uri.scheme != home.scheme) throw IOException("A redirect to an unsafe address")
                        if (uri.host == home.host && uri.path.orEmpty().startsWith("/login")) throw needsKey()
                    }
                    status == 401 -> throw needsKey()
                    status == 403 -> throw forbidden(http)
                    status == 404 -> throw CivitaiException(missing)
                    status == 429 -> throw CivitaiException("Civitai got too many requests. Try again in a few minutes.")
                    else -> throw CivitaiException("Civitai has a problem right now (HTTP $status). Try again later.")
                }
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                throw CivitaiException("The connection to Civitai failed. Try again.")
            } finally {
                guard.cancel()
            }
        }
        throw CivitaiException("Civitai sent the app in circles. Try again later.")
    }

    @Serializable
    private class Refusal(val error: String = "", val deadline: String? = null)

    private fun forbidden(http: HttpURLConnection): CivitaiException {
        val refusal = runCatching { json.decodeFromString<Refusal>(http.errorStream.use { it.text(MAX_REFUSAL) }) }.getOrNull()
        val day = refusal?.deadline?.take(10)?.takeIf { it.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) }
        return when {
            refusal?.error == "Early Access" ->
                CivitaiException("This LoRA is in early access on Civitai${day?.let { " until $it" }.orEmpty()}. Until then it has to be bought there.")
            key == null -> needsKey()
            else -> CivitaiException("Your Civitai account may not download this LoRA.")
        }
    }

    private fun needsKey() = CivitaiException(
        if (key == null) "Civitai gives this file only to people with an account. Add your Civitai API key."
        else "Civitai did not accept your API key. Make a new one.",
        needsKey = true,
    )

    private fun InputStream.text(most: Int): String {
        val result = ByteArrayOutputStream()
        val buffer = ByteArray(1 shl 14)
        while (result.size() < most) result.write(buffer, 0, read(buffer).takeIf { it >= 0 } ?: break)
        return result.toByteArray().decodeToString()
    }

    companion object {
        const val SITE = "https://civitai.com"

        /** Where people make an API key. */
        const val KEY_PAGE = "$SITE/user/account"

        /** The key in what someone typed or pasted. Null if it can't be one. */
        fun key(typed: String): String? = typed.trim().takeIf { it.matches(Regex("[A-Za-z0-9_.-]{16,200}")) }

        private val LORAS = setOf("LORA", "LoCon")
        private val WEIGHTS = setOf("Model", "Pruned Model", "Diffusion Model", "UNet", "Enhancement LoRA")
        private const val MAX_REDIRECTS = 6
        private const val MAX_PAGE = 32 * 1024 * 1024
        private const val MAX_REFUSAL = 10_000
        private const val MAX_WORDS = 2_000
    }
}
