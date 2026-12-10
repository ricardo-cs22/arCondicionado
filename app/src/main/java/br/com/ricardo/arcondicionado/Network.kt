package br.com.ricardo.arcondicionado

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import javax.net.SocketFactory
import kotlin.coroutines.resume

/**
 * O relógio costuma usar a internet do celular pelo Bluetooth, que não enxerga a rede de casa.
 * Aqui pedimos a Wi-Fi ao sistema e abrimos os sockets por ela.
 */
class WifiNetwork(context: Context) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private val current = MutableStateFlow<Network?>(null)

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            current.value = network
        }

        override fun onLost(network: Network) {
            if (current.value == network) current.value = null
        }
    }

    fun start() {
        val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
        runCatching { cm.requestNetwork(request, callback) }
    }

    fun stop() {
        runCatching { cm.unregisterNetworkCallback(callback) }
    }

    suspend fun await(timeoutMs: Long): Network? =
        withTimeoutOrNull(timeoutMs) { current.filterNotNull().first() }

    val available: Boolean get() = current.value != null

    fun socketFactory(): SocketFactory = current.value?.socketFactory ?: SocketFactory.getDefault()
}

/** Procura aparelhos pelo mDNS "_iota._tcp" (o mesmo que o Home Assistant usa) e devolve os IPs. */
class NsdDiscovery(context: Context) {
    private val nsd = context.getSystemService(NsdManager::class.java)

    suspend fun findHosts(durationMs: Long = 5_000): List<String> =
        discover(durationMs).mapNotNull { resolve(it) }.distinct()

    private suspend fun discover(durationMs: Long): List<NsdServiceInfo> {
        val found = mutableListOf<NsdServiceInfo>()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(service: NsdServiceInfo) {
                synchronized(found) { found.add(service) }
            }

            override fun onServiceLost(service: NsdServiceInfo) = Unit
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }
        try {
            nsd.discoverServices("_iota._tcp", NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            return emptyList()
        }
        try {
            delay(durationMs)
        } finally {
            runCatching { nsd.stopServiceDiscovery(listener) }
        }
        return synchronized(found) { found.toList() }
    }

    // Um por vez: versões antigas do NsdManager recusam resoluções simultâneas.
    @Suppress("DEPRECATION")
    private suspend fun resolve(service: NsdServiceInfo): String? = withTimeoutOrNull(4_000) {
        suspendCancellableCoroutine { cont ->
            nsd.resolveService(service, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                    if (cont.isActive) cont.resume(null)
                }

                override fun onServiceResolved(info: NsdServiceInfo) {
                    if (cont.isActive) cont.resume(info.host?.hostAddress)
                }
            })
        }
    }
}
