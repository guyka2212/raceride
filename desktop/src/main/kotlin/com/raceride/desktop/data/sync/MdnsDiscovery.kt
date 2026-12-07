package com.raceride.desktop.data.sync

import com.raceride.shared.sync.SyncProtocol
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.net.Inet4Address
import javax.jmdns.JmmDNS
import javax.jmdns.ServiceEvent
import javax.jmdns.ServiceListener

/** A phone seen on the network or over USB, before connecting. */
data class DiscoveredPhone(
    val key: String,
    val name: String,
    /** From the mDNS TXT record or /v1/info; lets us recognise paired phones before connecting. */
    val deviceId: String?,
    val endpoint: PhoneEndpoint,
)

/**
 * Finds phones advertising `_rrdf._tcp` on every network interface (jmDNS). Phones appear when
 * resolved and disappear when they stop advertising (Sync screen closed).
 */
class MdnsDiscovery {
    private val type = SyncProtocol.SERVICE_TYPE + ".local."
    private var jmm: JmmDNS? = null
    private val _phones = MutableStateFlow<Map<String, DiscoveredPhone>>(emptyMap())
    val phones: StateFlow<Map<String, DiscoveredPhone>> = _phones

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private val listener = object : ServiceListener {
        override fun serviceAdded(event: ServiceEvent) {
            // Ask for the details; serviceResolved follows.
            jmm?.requestServiceInfo(event.type, event.name, 3000)
        }

        override fun serviceRemoved(event: ServiceEvent) {
            _phones.update { it - keyOf(event.name) }
        }

        override fun serviceResolved(event: ServiceEvent) {
            val info = event.info ?: return
            // Prefer IPv4: link-local IPv6 addresses need a zone id and often fail on Windows.
            val host = info.inet4Addresses.firstOrNull { !it.isLinkLocalAddress }?.hostAddress
                ?: info.inet4Addresses.firstOrNull()?.hostAddress
                ?: info.inetAddresses.firstOrNull { it !is Inet4Address }?.hostAddress
                ?: return
            if (info.port <= 0) return
            val version = info.getPropertyString(SyncProtocol.TXT_VERSION)
            if (version != null && version != SyncProtocol.VERSION.toString()) return
            val phone = DiscoveredPhone(
                key = keyOf(event.name),
                name = event.name,
                deviceId = info.getPropertyString(SyncProtocol.TXT_DEVICE_ID),
                endpoint = PhoneEndpoint(host, info.port, Transport.WIFI),
            )
            _phones.update { it + (phone.key to phone) }
        }
    }

    /** Starts browsing. Slow (it opens every interface), so call it from Dispatchers.IO. */
    @Synchronized
    fun start() {
        if (jmm != null) return
        try {
            jmm = JmmDNS.Factory.getInstance().also { it.addServiceListener(type, listener) }
            _error.value = null
        } catch (e: Exception) {
            _error.value = "Network discovery is unavailable: ${e.message}"
        }
    }

    @Synchronized
    fun stop() {
        val j = jmm ?: return
        jmm = null
        runCatching { j.removeServiceListener(type, listener) }
        // Closing can block for a few seconds while it says goodbye on each interface.
        // Factory.close() closes the shared instance and lets the next start() create a fresh one.
        Thread({ runCatching { JmmDNS.Factory.close() } }, "mdns-close").apply { isDaemon = true }.start()
        _phones.value = emptyMap()
    }

    private fun keyOf(serviceName: String) = "wifi:$serviceName"
}
