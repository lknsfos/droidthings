package biz.qbsystems.droidthings

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import java.io.IOException
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap
import javax.jmdns.JmDNS
import javax.jmdns.ServiceEvent
import javax.jmdns.ServiceListener
import kotlin.concurrent.thread

/** Finds Draw Things on every network this computer is connected to. */
internal fun findServers(): Flow<List<FoundServer>> = callbackFlow {
    val found = ConcurrentHashMap<String, FoundServer>()
    val type = FoundServer.SERVICE + "local."
    val listener = object : ServiceListener {
        override fun serviceAdded(event: ServiceEvent) = event.dns.requestServiceInfo(event.type, event.name)

        override fun serviceRemoved(event: ServiceEvent) {
            found.remove(event.name)
            trySend(found.values.sortedBy { it.name })
        }

        override fun serviceResolved(event: ServiceEvent) {
            val host = event.info.inet4Addresses.firstOrNull() ?: event.info.inetAddresses.firstOrNull() ?: return
            found[event.name] = FoundServer.of(event.name, host.hostAddress, event.info.port)
            trySend(found.values.sortedBy { it.name })
        }
    }
    val searches = localAddresses().mapNotNull { address ->
        // Without multicast on one network, the others and a typed address still work.
        try {
            JmDNS.create(address).apply { addServiceListener(type, listener) }
        } catch (_: IOException) {
            null
        }
    }
    // Closing takes a few seconds, which nobody should wait for.
    awaitClose { thread(isDaemon = true) { searches.forEach { runCatching { it.close() } } } }
}.flowOn(Dispatchers.IO)

private fun localAddresses(): List<Inet4Address> = try {
    NetworkInterface.getNetworkInterfaces().asSequence()
        .filter { it.isUp && !it.isLoopback && it.supportsMulticast() }
        .mapNotNull { it.inetAddresses.asSequence().filterIsInstance<Inet4Address>().firstOrNull() }
        .toList()
} catch (_: IOException) {
    emptyList()
}
