package biz.qbsystems.droidthings

import biz.qbsystems.droidthings.core.DrawThingsClient
import biz.qbsystems.droidthings.core.DrawThingsException
import biz.qbsystems.droidthings.core.RecommendedSettings
import biz.qbsystems.droidthings.core.ServerAddress
import biz.qbsystems.droidthings.core.ServerInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

sealed interface Connection {
    data object NotSetUp : Connection
    data object Connecting : Connection
    data class Connected(val info: ServerInfo) : Connection
    data class Failed(val message: String) : Connection
}

class ServerRepository(
    private val cache: File,
    private val platform: Platform,
    private val settings: SettingsStore,
    private val scope: CoroutineScope,
) {
    private val addressState = MutableStateFlow(settings.address)
    val address = addressState.asStateFlow()

    private val connectionState = MutableStateFlow<Connection>(Connection.NotSetUp)
    val connection = connectionState.asStateFlow()

    /** The last known models. They stay usable while the Mac is asleep or out of reach. */
    private val infoState = MutableStateFlow<ServerInfo?>(null)
    val info = infoState.asStateFlow()

    private val recommendedState = MutableStateFlow(RecommendedSettings(emptyList()))
    val recommended = recommendedState.asStateFlow()

    private var connecting: Job? = null

    fun connect(address: ServerAddress) {
        if (address != addressState.value) infoState.value = null
        settings.address = address
        addressState.value = address
        refresh()
    }

    /** Checks the saved server again and reloads its models. */
    fun refresh() {
        val target = addressState.value ?: return
        connecting?.cancel()
        // Keep showing the known models while a working connection is being checked.
        if (connectionState.value !is Connection.Connected) connectionState.value = Connection.Connecting
        connecting = scope.launch {
            loadRecommended()
            connectionState.value = try {
                client(target).use { it.connect() }.let { infoState.value = it; Connection.Connected(it) }
            } catch (e: DrawThingsException) {
                Connection.Failed(e.userMessage())
            } catch (e: IllegalArgumentException) {
                Connection.Failed("That address doesn't look right. Use an IP address or a name such as my-mac.local.")
            }
        }
    }

    fun client(address: ServerAddress) = DrawThingsClient(address, platform.deviceName, platform.deviceType)

    /** Draw Things publishes good settings for each model. Offline, the last download or the bundled copy is used. */
    private fun loadRecommended() {
        if (!recommendedState.value.isEmpty) return
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val fresh = try {
                    download(RecommendedSettings.URL).let { it to RecommendedSettings.parse(it) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (fresh != null) {
                    runCatching { cache.parentFile?.mkdirs(); cache.writeText(fresh.first) }
                    fresh.second
                } else {
                    runCatching { RecommendedSettings.parse(cache.readText()) }
                        .recoverCatching { RecommendedSettings.parse(bundled()) }.getOrNull()
                }
            }
            if (loaded != null) recommendedState.value = loaded
        }
    }

    private fun bundled() =
        checkNotNull(javaClass.getResourceAsStream("/configs.json")).bufferedReader().use { it.readText() }

    private fun download(url: String): String {
        val http = URL(url).openConnection() as HttpURLConnection
        try {
            http.connectTimeout = 8_000
            http.readTimeout = 15_000
            if (http.responseCode != 200) throw IOException("HTTP ${http.responseCode}")
            return http.inputStream.bufferedReader().readText()
        } finally {
            http.disconnect()
        }
    }
}

fun DrawThingsException.userMessage(): String = when (reason) {
    DrawThingsException.Reason.UNREACHABLE ->
        "Can't reach Draw Things. Check that the Mac is awake, the API server is on, and both devices are on the same network."
    DrawThingsException.Reason.TLS_MISMATCH ->
        "The secure connection failed. Make sure the TLS switch matches Transport Layer Security in Draw Things."
    DrawThingsException.Reason.WRONG_SECRET -> "The shared secret is wrong or missing."
    DrawThingsException.Reason.NO_IMAGE ->
        "Draw Things finished without an image. The Mac may have cancelled it or run out of memory."
    DrawThingsException.Reason.SERVER_ERROR -> "Draw Things reported an error: $message"
}
