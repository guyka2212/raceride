package com.raceride.app.data.sync

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.raceride.shared.sync.SyncProtocol

/**
 * Announces the sync server on the local network as `_rrdf._tcp` (mDNS / DNS-SD), with TXT records
 * `v` (protocol version) and `id` (device id), so the desktop finds the phone without typing an address.
 */
class NsdAdvertiser(context: Context) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private var listener: NsdManager.RegistrationListener? = null

    /** Called with null when registered, or with an error text. */
    var onResult: (String?) -> Unit = {}

    @Synchronized
    fun register(name: String, port: Int, deviceId: String) {
        unregister()
        val info = NsdServiceInfo().apply {
            serviceName = name
            serviceType = SyncProtocol.SERVICE_TYPE
            this.port = port
            setAttribute(SyncProtocol.TXT_VERSION, SyncProtocol.VERSION.toString())
            setAttribute(SyncProtocol.TXT_DEVICE_ID, deviceId)
        }
        val l = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) = onResult(null)
            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) =
                onResult("Could not announce on the network (error $errorCode). Computers can still connect by address.")
            override fun onServiceUnregistered(info: NsdServiceInfo) {}
            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {}
        }
        listener = l
        runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, l) }
            .onFailure { onResult("Could not announce on the network: ${it.message}") }
    }

    @Synchronized
    fun unregister() {
        listener?.let { runCatching { nsd.unregisterService(it) } }
        listener = null
    }
}
