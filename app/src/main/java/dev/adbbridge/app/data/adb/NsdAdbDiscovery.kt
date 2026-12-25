package dev.adbbridge.app.data.adb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import dev.adbbridge.app.data.model.MdnsServiceInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * Native Android NsdManager discovery supplement for ADB wireless services:
 * - `_adb-tls-connect._tcp.` (Android 11+ wireless debugging connect port)
 * - `_adb-tls-pairing._tcp.` (Android 11+ wireless debugging pairing port)
 * - `_adb._tcp.` (legacy TCP ADB)
 *
 * Complements `adb host:mdns:services` when OpenScreen misses broadcasts on mobile/tablet Wi-Fi stacks.
 */
class NsdAdbDiscovery(private val context: Context) {

    companion object {
        private val SERVICE_TYPES = listOf(
            "_adb-tls-connect._tcp.",
            "_adb-tls-pairing._tcp.",
            "_adb._tcp."
        )
    }

    suspend fun discover(durationMs: Long = 2000L): List<MdnsServiceInfo> = withContext(Dispatchers.IO) {
        val manager = runCatching {
            context.getSystemService(Context.NSD_SERVICE) as? NsdManager
        }.getOrNull() ?: return@withContext emptyList()

        val found = ConcurrentHashMap<String, MdnsServiceInfo>()
        val discoveryListeners = mutableListOf<NsdManager.DiscoveryListener>()
        val activeCallbacks = mutableListOf<Any>()
        val resolveExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "adb-nsd-resolve").apply { isDaemon = true }
        }
        val resolveLock = Any()

        try {
            for (svcType in SERVICE_TYPES) {
                val listener = object : NsdManager.DiscoveryListener {
                    override fun onDiscoveryStarted(regType: String?) = Unit
                    override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit
                    override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit
                    override fun onDiscoveryStopped(serviceType: String?) = Unit
                    override fun onServiceLost(serviceInfo: NsdServiceInfo?) = Unit

                    override fun onServiceFound(serviceInfo: NsdServiceInfo?) {
                        val info = serviceInfo ?: return
                        resolveServiceCompat(
                            manager = manager,
                            info = info,
                            fallbackType = svcType,
                            executor = resolveExecutor,
                            resolveLock = resolveLock,
                            activeCallbacks = activeCallbacks,
                            onResolved = { resolved ->
                                val key = "${resolved.address}|${resolved.serviceType.lowercase()}"
                                found[key] = resolved
                            }
                        )
                    }
                }
                val started = runCatching {
                    manager.discoverServices(svcType, NsdManager.PROTOCOL_DNS_SD, listener)
                    true
                }.getOrDefault(false)
                if (started) {
                    discoveryListeners += listener
                }
            }

            delay(durationMs.coerceIn(600L, 5000L))
        } finally {
            discoveryListeners.forEach { listener ->
                runCatching { manager.stopServiceDiscovery(listener) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val snapshot = synchronized(activeCallbacks) { activeCallbacks.toList() }
                snapshot.forEach { cb ->
                    runCatching {
                        @Suppress("UNCHECKED_CAST")
                        manager.unregisterServiceInfoCallback(cb as NsdManager.ServiceInfoCallback)
                    }
                }
            }
            runCatching { resolveExecutor.shutdownNow() }
        }

        found.values.sortedWith(
            compareBy<MdnsServiceInfo> { it.isPairingService }
                .thenBy { it.address }
        )
    }

    private fun resolveServiceCompat(
        manager: NsdManager,
        info: NsdServiceInfo,
        fallbackType: String,
        executor: Executor,
        resolveLock: Any,
        activeCallbacks: MutableList<Any>,
        onResolved: (MdnsServiceInfo) -> Unit
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val callback = object : NsdManager.ServiceInfoCallback {
                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) = Unit
                override fun onServiceLost() = Unit
                override fun onServiceInfoCallbackUnregistered() = Unit
                override fun onServiceUpdated(serviceInfo: NsdServiceInfo) {
                    val port = serviceInfo.port
                    if (port !in 1..65535) return
                    val addresses = serviceInfo.hostAddresses
                    val ipv4 = addresses.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
                    val host = ipv4?.hostAddress ?: return
                    val cleanType = (serviceInfo.serviceType ?: fallbackType)
                        .trim()
                        .removePrefix(".")
                        .removeSuffix(".")
                    onResolved(
                        MdnsServiceInfo(
                            instanceName = serviceInfo.serviceName.orEmpty().ifBlank { host },
                            serviceType = cleanType,
                            address = "$host:$port",
                            source = "nsd"
                        )
                    )
                }
            }
            synchronized(activeCallbacks) {
                activeCallbacks += callback
            }
            runCatching {
                manager.registerServiceInfoCallback(info, executor, callback)
            }
        } else {
            executor.execute {
                synchronized(resolveLock) {
                    val latch = java.util.concurrent.CountDownLatch(1)
                    runCatching {
                        @Suppress("DEPRECATION")
                        manager.resolveService(
                            info,
                            object : NsdManager.ResolveListener {
                                override fun onResolveFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {
                                    latch.countDown()
                                }

                                override fun onServiceResolved(serviceInfo: NsdServiceInfo?) {
                                    try {
                                        val s = serviceInfo ?: return
                                        @Suppress("DEPRECATION")
                                        val hostAddr = s.host?.hostAddress ?: return
                                        val port = s.port
                                        if (port !in 1..65535 || hostAddr.contains(':')) return
                                        val cleanType = (s.serviceType ?: fallbackType)
                                            .trim()
                                            .removePrefix(".")
                                            .removeSuffix(".")
                                        onResolved(
                                            MdnsServiceInfo(
                                                instanceName = s.serviceName.orEmpty().ifBlank { hostAddr },
                                                serviceType = cleanType,
                                                address = "$hostAddr:$port",
                                                source = "nsd"
                                            )
                                        )
                                    } finally {
                                        latch.countDown()
                                    }
                                }
                            }
                        )
                        latch.await(1200, java.util.concurrent.TimeUnit.MILLISECONDS)
                    }
                }
            }
        }
    }
}
