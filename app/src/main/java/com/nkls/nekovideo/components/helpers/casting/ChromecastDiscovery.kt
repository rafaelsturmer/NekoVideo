package com.nkls.nekovideo.components.helpers.casting

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import com.nkls.nekovideo.components.helpers.DLNACastManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap

/**
 * Discovers Chromecast / Google TV / Android TV devices on the local network
 * using Android's built-in NsdManager (`_googlecast._tcp.`).
 */
object ChromecastDiscovery {
    private const val SERVICE_TYPE = "_googlecast._tcp."
    private const val DISCOVERY_WINDOW_MS = 4_000L
    private const val RESOLVE_TIMEOUT_MS = 2_000L

    suspend fun discover(
        context: Context,
        onDeviceFound: suspend (DLNACastManager.DLNADevice) -> Unit
    ): List<DLNACastManager.DLNADevice> = coroutineScope {
        val nsdManager = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
            ?: return@coroutineScope emptyList()

        val found = ConcurrentHashMap<String, DLNACastManager.DLNADevice>()
        val resolveQueue = Channel<NsdServiceInfo>(Channel.UNLIMITED)

        val discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                resolveQueue.trySend(serviceInfo)
            }
        }

        val resolverJob = launch {
            for (serviceInfo in resolveQueue) {
                val device = resolveService(nsdManager, serviceInfo) ?: continue
                if (found.putIfAbsent(device.controlUrl, device) == null) {
                    onDeviceFound(device)
                }
            }
        }

        try {
            nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
            delay(DISCOVERY_WINDOW_MS)
        } catch (_: Exception) {
            // Ignore discovery failures on unsupported/restricted networks.
        } finally {
            runCatching { nsdManager.stopServiceDiscovery(discoveryListener) }
            resolveQueue.close()
            resolverJob.join()
        }

        found.values.toList()
    }

    @Suppress("DEPRECATION")
    private suspend fun resolveService(
        nsdManager: NsdManager,
        serviceInfo: NsdServiceInfo
    ): DLNACastManager.DLNADevice? {
        val deferred = CompletableDeferred<NsdServiceInfo?>()
        val listener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                deferred.complete(null)
            }

            override fun onServiceResolved(resolved: NsdServiceInfo) {
                deferred.complete(resolved)
            }
        }

        return try {
            nsdManager.resolveService(serviceInfo, listener)
            val resolved = withTimeoutOrNull(RESOLVE_TIMEOUT_MS) { deferred.await() } ?: return null
            toCastDevice(resolved)
        } catch (_: Exception) {
            null
        }
    }

    @Suppress("DEPRECATION")
    private fun toCastDevice(resolved: NsdServiceInfo): DLNACastManager.DLNADevice? {
        val host = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            resolved.hostAddresses.firstOrNull { it is Inet4Address }?.hostAddress
                ?: resolved.host?.hostAddress
        } else {
            resolved.host?.hostAddress
        } ?: return null

        val port = resolved.port.takeIf { it > 0 } ?: ChromecastSession.DEFAULT_CAST_PORT

        val attributes = resolved.attributes
        val capabilities = attributes["ca"]?.toString(Charsets.UTF_8)?.toIntOrNull()
        // Bit 0 (0x01) indicates video output support; skip confirmed audio-only speakers.
        if (capabilities != null && (capabilities and 0x01) == 0) {
            return null
        }

        val friendlyName = attributes["fn"]?.toString(Charsets.UTF_8)?.takeIf { it.isNotBlank() }
            ?: resolved.serviceName.ifBlank { "Chromecast" }

        val localIp = resolveLocalIpForHost(host, port)
        return DLNACastManager.DLNADevice(
            name = friendlyName,
            controlUrl = "cast://$host:$port",
            baseUrl = "http://$host:$port",
            localAddress = localIp,
            protocol = DLNACastManager.CastProtocol.CHROMECAST
        )
    }

    private fun resolveLocalIpForHost(host: String, port: Int): String? {
        return try {
            DatagramSocket().use { socket ->
                socket.connect(InetAddress.getByName(host), port)
                socket.localAddress?.takeUnless { it.isAnyLocalAddress }?.hostAddress
            }
        } catch (_: Exception) {
            null
        }
    }
}
