package biz.qbsystems.droidthings

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import biz.qbsystems.droidthings.core.ServerAddress
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.net.Inet4Address
import kotlin.coroutines.resume

data class FoundServer(val name: String, val address: ServerAddress)

/** Finds Draw Things on the local network. It announces itself as "<name>_tls" or "<name>_notls". */
fun discoverServers(context: Context): Flow<List<FoundServer>> = callbackFlow {
    val manager = context.getSystemService(NsdManager::class.java)
    val found = LinkedHashMap<String, FoundServer>()
    val pending = Channel<NsdServiceInfo>(Channel.UNLIMITED)

    val listener = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(type: String) = Unit
        override fun onDiscoveryStopped(type: String) = Unit
        override fun onStartDiscoveryFailed(type: String, error: Int) { close() }
        override fun onStopDiscoveryFailed(type: String, error: Int) = Unit
        override fun onServiceFound(info: NsdServiceInfo) { pending.trySend(info) }
        override fun onServiceLost(info: NsdServiceInfo) {
            launch {
                found.remove(info.serviceName)
                send(found.values.toList())
            }
        }
    }

    // Older Android versions resolve only one service at a time.
    launch {
        for (service in pending) {
            val resolved = resolve(manager, service) ?: continue
            val host = resolved.ipAddress() ?: continue
            val name = resolved.serviceName
            found[name] = FoundServer(
                name = name.removeSuffix("_notls").removeSuffix("_tls"),
                address = ServerAddress(host, resolved.port, tls = !name.endsWith("_notls")),
            )
            send(found.values.toList())
        }
    }
    manager.discoverServices("_dt-grpc._tcp.", NsdManager.PROTOCOL_DNS_SD, listener)
    awaitClose { runCatching { manager.stopServiceDiscovery(listener) } }
}

@Suppress("DEPRECATION")
private suspend fun resolve(manager: NsdManager, service: NsdServiceInfo): NsdServiceInfo? =
    suspendCancellableCoroutine { continuation ->
        manager.resolveService(service, object : NsdManager.ResolveListener {
            override fun onServiceResolved(info: NsdServiceInfo) = continuation.resume(info)
            override fun onResolveFailed(info: NsdServiceInfo, error: Int) = continuation.resume(null)
        })
    }

@Suppress("DEPRECATION")
private fun NsdServiceInfo.ipAddress(): String? {
    val all = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) hostAddresses else listOfNotNull(host)
    return (all.firstOrNull { it is Inet4Address } ?: all.firstOrNull())?.hostAddress
}
