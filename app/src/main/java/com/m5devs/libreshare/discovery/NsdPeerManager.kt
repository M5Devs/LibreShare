package com.m5devs.libreshare.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.util.Log
import com.m5devs.libreshare.network.LanNetworkInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.ArrayDeque
import java.util.Locale

data class NearbyPeer(
    val name: String,
    val host: String,
    val port: Int,
    val url: String,
)

/**
 * Advertises and discovers LibreShare peers over mDNS. Discovery owns a
 * multicast lock only while active; every listener is unregistered from the
 * same lifecycle that registered it.
 */
class NsdPeerManager(context: Context) {

    private val appContext = context.applicationContext
    private val nsdManager = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    private val lock = Any()
    private val peers = LinkedHashMap<String, NearbyPeer>()
    private val pending = ArrayDeque<NsdServiceInfo>()
    private val resolving = mutableSetOf<String>()
    private var selfServiceName: String? = null
    private var selfPort: Int = 0
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var discovering = false

    private val _peers = MutableStateFlow<List<NearbyPeer>>(emptyList())
    val nearbyPeers: StateFlow<List<NearbyPeer>> = _peers.asStateFlow()

    @Synchronized
    fun startAdvertising(displayName: String, port: Int) {
        stopAdvertising()
        val manager = nsdManager ?: return
        val serviceName = serviceNameFor(displayName)
        val info = NsdServiceInfo().apply {
            this.serviceName = serviceName
            this.serviceType = SERVICE_TYPE
            this.port = port
            setAttribute("app", "LibreShare")
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                synchronized(lock) { selfServiceName = serviceInfo.serviceName }
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                Log.w(TAG, "mDNS registration failed: $errorCode")
            }

            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit

            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                Log.w(TAG, "mDNS unregistration failed: $errorCode")
            }
        }
        selfServiceName = serviceName
        selfPort = port
        runCatching {
            manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
            registrationListener = listener
        }.onFailure {
            Log.w(TAG, "Could not advertise mDNS service", it)
            selfServiceName = null
        }
    }

    @Synchronized
    fun stopAdvertising() {
        val manager = nsdManager
        val listener = registrationListener
        registrationListener = null
        selfServiceName = null
        selfPort = 0
        if (manager != null && listener != null) {
            runCatching { manager.unregisterService(listener) }
        }
    }

    @Synchronized
    fun startDiscovery() {
        if (discovering) return
        val manager = nsdManager ?: return
        acquiringMulticastLock()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "mDNS discovery failed: $errorCode")
                synchronized(lock) { discovering = false }
                releaseMulticastLock()
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "mDNS stop failed: $errorCode")
            }

            override fun onDiscoveryStopped(serviceType: String) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                synchronized(lock) {
                    if (serviceInfo.serviceName == selfServiceName) return
                    if (pending.any { it.serviceName == serviceInfo.serviceName }) return
                    if (peers.containsKey(serviceInfo.serviceName)) return
                    pending.addLast(serviceInfo)
                }
                resolveNext()
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                synchronized(lock) {
                    peers.remove(serviceInfo.serviceName)
                    publishLocked()
                }
            }
        }
        runCatching {
            manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
            discoveryListener = listener
            discovering = true
        }.onFailure {
            Log.w(TAG, "Could not start mDNS discovery", it)
            releaseMulticastLock()
        }
    }

    @Synchronized
    fun stopDiscovery() {
        val manager = nsdManager
        val listener = discoveryListener
        discoveryListener = null
        discovering = false
        pending.clear()
        resolving.clear()
        if (manager != null && listener != null) {
            runCatching { manager.stopServiceDiscovery(listener) }
        }
        releaseMulticastLock()
        synchronized(lock) {
            peers.clear()
            publishLocked()
        }
    }

    @Synchronized
    fun release() {
        stopDiscovery()
        stopAdvertising()
    }

    @Suppress("DEPRECATION")
    private fun resolveNext() {
        val manager = nsdManager ?: return
        val next = synchronized(lock) {
            if (!discovering) return
            var candidate: NsdServiceInfo? = null
            while (candidate == null && pending.isNotEmpty()) {
                val item = pending.removeFirst()
                if (!resolving.contains(item.serviceName)) candidate = item
            }
            candidate
        } ?: return
        synchronized(lock) { resolving.add(next.serviceName) }
        runCatching {
            manager.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    synchronized(lock) { resolving.remove(serviceInfo.serviceName) }
                    resolveNext()
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    synchronized(lock) {
                        resolving.remove(serviceInfo.serviceName)
                        val address = serviceInfo.host?.hostAddress
                        val port = serviceInfo.port
                        if (!address.isNullOrEmpty() && port in 1..65535) {
                            if (!isSelf(serviceInfo.serviceName, address, port)) {
                                val peer = NearbyPeer(
                                    name = serviceInfo.serviceName,
                                    host = address,
                                    port = port,
                                    url = "http://$address:$port",
                                )
                                peers.entries.removeAll { it.value.host == address && it.value.port == port }
                                peers[serviceInfo.serviceName] = peer
                                publishLocked()
                            }
                        }
                    }
                    resolveNext()
                }
            })
        }.onFailure {
            synchronized(lock) { resolving.remove(next.serviceName) }
            resolveNext()
        }
    }

    private fun isSelf(serviceName: String, host: String, port: Int): Boolean {
        if (serviceName == selfServiceName) return true
        if (port != selfPort) return false
        val lanIp = LanNetworkInfo.current()?.ip
        return host == lanIp
    }

    private fun acquiringMulticastLock() {
        if (multicastLock != null) return
        val wifi = wifiManager ?: return
        runCatching {
            multicastLock = wifi.createMulticastLock("libreshare-mdns").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releaseMulticastLock() {
        multicastLock?.let { lock ->
            runCatching { if (lock.isHeld) lock.release() }
        }
        multicastLock = null
    }

    private fun publishLocked() {
        _peers.value = peers.values.sortedBy { it.name.lowercase(Locale.US) }
    }

    private fun serviceNameFor(displayName: String): String {
        val clean = displayName.trim().ifEmpty { "LibreShare" }.take(45)
        val suffix = Integer.toHexString((System.nanoTime() and 0xFFFF).toInt())
        return "$clean-$suffix"
    }

    private companion object {
        const val TAG = "LibreShareNsd"
        const val SERVICE_TYPE = "_libreshare._tcp."
    }
}
