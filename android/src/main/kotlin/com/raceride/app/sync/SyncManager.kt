package com.raceride.app.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import com.raceride.app.data.db.SessionDao
import com.raceride.app.data.prefs.AppPrefs
import com.raceride.app.data.sync.AndroidPhoneBackend
import com.raceride.app.data.sync.KeystorePairingStore
import com.raceride.app.data.sync.NsdAdvertiser
import com.raceride.shared.sync.server.PairedClient
import com.raceride.shared.sync.server.PairingManager
import com.raceride.shared.sync.server.SyncListener
import com.raceride.shared.sync.server.SyncServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.net.Inet4Address
import java.net.NetworkInterface

/** What the Sync screen shows about the server. */
data class ServerState(
    val running: Boolean = false,
    val port: Int? = null,
    /** This phone's local IPv4 addresses (Wi-Fi, hotspot, USB tethering). Empty: no local network. */
    val addresses: List<String> = emptyList(),
    val error: String? = null,
    /** mDNS announcement failed: computers must type the address. */
    val announceError: String? = null,
)

data class ActivityItem(val timeMs: Long, val text: String, val warning: Boolean = false)

/**
 * Runs the sync server (docs/SYNC_PROTOCOL.md) and its network announcement. The server only runs
 * while someone holds it: the Sync screen while it is open, and [SyncService] while "Keep sync on" is
 * enabled. When the last holder lets go, the server stops and the pairing code is withdrawn.
 */
class SyncManager(
    private val context: Context,
    backend: AndroidPhoneBackend,
    val store: KeystorePairingStore,
    private val dao: SessionDao,
    private val prefs: AppPrefs,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** Start and stop run one at a time, in order. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val serial = Dispatchers.IO.limitedParallelism(1)

    private val _server = MutableStateFlow(ServerState())
    val server: StateFlow<ServerState> = _server.asStateFlow()

    private val _activity = MutableStateFlow<List<ActivityItem>>(emptyList())
    val activity: StateFlow<List<ActivityItem>> = _activity.asStateFlow()

    private val _allowDelete = MutableStateFlow(prefs.syncAllowDelete)
    val allowDelete: StateFlow<Boolean> = _allowDelete.asStateFlow()

    private val _keepOn = MutableStateFlow(prefs.syncKeepOn)
    val keepOn: StateFlow<Boolean> = _keepOn.asStateFlow()

    val deviceName: String get() = prefs.syncDeviceName

    private val listener = object : SyncListener {
        override fun onPaired(client: PairedClient) = log("Paired with ${client.clientName}")
        override fun onListed(client: PairedClient) = log("${client.clientName} looked at the session list")
        override fun onDownloadStarted(client: PairedClient, sessionId: String, offset: Long) {
            scope.launch { log("${client.clientName} ${if (offset > 0) "resumed" else "started"} downloading ${label(sessionId)}") }
        }
        override fun onDownloadFinished(client: PairedClient, sessionId: String, bytes: Long) {
            scope.launch { log("Sent ${label(sessionId)} to ${client.clientName} (${bytes / 1000} kB)") }
        }
        override fun onDeleted(client: PairedClient, sessionId: String) = log("${client.clientName} deleted a session")
        override fun onRejected(reason: String) = log("Refused a request: $reason", warning = true)
    }

    private val pairingManager = PairingManager(store, { prefs.syncDeviceId }, { listener })
    val pairing: StateFlow<PairingManager.State> = pairingManager.state
    private val syncServer = SyncServer(backend, store, pairingManager, listener)
    private val nsd = NsdAdvertiser(context).apply { onResult = { err -> _server.update { it.copy(announceError = err) } } }

    private val holders = HashSet<String>()
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    // ---------------------------------------------------------------- holders

    fun acquire(holder: String) { synchronized(holders) { holders += holder }; reconcile() }
    fun release(holder: String) { synchronized(holders) { holders -= holder }; reconcile() }

    private fun reconcile() = scope.launch(serial) {
        val wanted = synchronized(holders) { holders.isNotEmpty() }
        if (wanted && syncServer.port == null) startServer()
        if (!wanted && syncServer.port != null) stopServer()
    }

    private fun startServer() {
        try {
            val port = syncServer.start()
            nsd.register(prefs.syncDeviceName, port, prefs.syncDeviceId)
            watchNetwork()
            _server.value = ServerState(running = true, port = port, addresses = localAddresses())
            log("Sync on (port $port)")
        } catch (e: Exception) {
            _server.value = ServerState(error = "Could not start sync: ${e.message}")
        }
    }

    private fun stopServer() {
        nsd.unregister()
        unwatchNetwork()
        pairingManager.close()
        syncServer.stop()
        _server.value = ServerState()
        log("Sync off")
    }

    // ---------------------------------------------------------------- user actions

    fun showPairingCode() { pairingManager.open() }
    fun hidePairingCode() { pairingManager.close() }

    fun removeComputer(clientId: String) {
        val name = store.find(clientId)?.clientName
        store.remove(clientId)
        if (name != null) log("Removed $name. It can no longer read this phone.")
    }

    fun setAllowDelete(on: Boolean) { prefs.syncAllowDelete = on; _allowDelete.value = on }

    fun setKeepOn(on: Boolean) {
        prefs.syncKeepOn = on
        _keepOn.value = on
        if (on) SyncService.start(context) else SyncService.stop(context)
    }

    // ---------------------------------------------------------------- helpers

    private fun log(text: String, warning: Boolean = false) =
        _activity.update { (listOf(ActivityItem(System.currentTimeMillis(), text, warning)) + it).take(40) }

    /** "Sim Kart Circuit · 125cc", or "Dirt bike 17:56" when the session has no names. */
    private suspend fun label(sessionId: String): String {
        val e = dao.byId(sessionId) ?: return "a session"
        val named = listOfNotNull(e.title ?: e.trackName, e.vehicleName).joinToString(" · ")
        if (named.isNotEmpty()) return named
        val time = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(e.startEpochMs))
        return "${com.raceride.app.domain.VehicleType.fromRrdf(e.type).label} $time"
    }

    private fun localAddresses(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .filter { it.isSiteLocalAddress || it.isLinkLocalAddress }
            .map { it.hostAddress ?: "" }.filter { it.isNotEmpty() }.distinct()
    }.getOrDefault(emptyList())

    /** Keeps the shown address current when the phone changes Wi-Fi. */
    private fun watchNetwork() {
        if (networkCallback != null) return
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) = refreshAddresses()
            override fun onLost(network: Network) = refreshAddresses()
        }
        runCatching { cm.registerDefaultNetworkCallback(cb); networkCallback = cb }
    }

    private fun unwatchNetwork() {
        networkCallback?.let { cb -> runCatching { context.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(cb) } }
        networkCallback = null
    }

    private fun refreshAddresses() = _server.update { if (it.running) it.copy(addresses = localAddresses()) else it }

    companion object {
        const val HOLDER_SCREEN = "screen"
        const val HOLDER_SERVICE = "service"
    }
}
