package com.raceride.desktop.domain.sync

import com.raceride.desktop.data.sync.ClientIdentity
import com.raceride.desktop.data.sync.DiscoveredPhone
import com.raceride.desktop.data.sync.MdnsDiscovery
import com.raceride.desktop.data.sync.PairedPhone
import com.raceride.desktop.data.sync.PairedPhonesStore
import com.raceride.desktop.data.sync.PhoneClient
import com.raceride.desktop.data.sync.PhoneEndpoint
import com.raceride.desktop.data.sync.SyncException
import com.raceride.desktop.data.sync.Transport
import com.raceride.desktop.data.sync.UsbDiscovery
import com.raceride.shared.sync.ErrorDto
import com.raceride.shared.sync.InfoDto
import com.raceride.shared.sync.SyncProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

sealed interface ConnectionStatus {
    /** Discovery is switched off. */
    data object Off : ConnectionStatus
    data object Searching : ConnectionStatus
    data class Connecting(val name: String) : ConnectionStatus
    data class Connected(val active: ActivePhone) : ConnectionStatus
    /** The connection dropped; trying to get it back. */
    data class Reconnecting(val name: String) : ConnectionStatus
}

/** The connected phone: its pairing, the client to talk to it, and what it said about itself. */
class ActivePhone(val phone: PairedPhone, val client: PhoneClient, val info: InfoDto) {
    val name: String get() = info.deviceName.ifBlank { phone.deviceName }
    val transport: Transport get() = client.endpoint.transport
}

/** The pairing dialog's state. */
data class PairingRequest(
    val target: DiscoveredPhone,
    val info: InfoDto,
    val busy: Boolean = false,
    val error: String? = null,
)

/**
 * Finds phones (Wi-Fi and USB), connects to paired ones automatically, asks before connecting to new ones,
 * runs pairing, and keeps the connection alive with a heartbeat. One instance per window.
 */
class ConnectionManager(
    private val scope: CoroutineScope,
    private val identity: ClientIdentity,
    private val paired: PairedPhonesStore,
    private val mdns: MdnsDiscovery,
    val usb: UsbDiscovery,
) {
    private val _status = MutableStateFlow<ConnectionStatus>(ConnectionStatus.Off)
    val status: StateFlow<ConnectionStatus> = _status

    /** Phones currently visible, USB first (it is faster and does not depend on the network). */
    val discovered: StateFlow<List<DiscoveredPhone>> = combine(mdns.phones, usb.state) { wifi, u ->
        u.phones.values.sortedBy { it.name } + wifi.values.sortedBy { it.name }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    val pairedPhones: StateFlow<List<PairedPhone>> = paired.phones
    val discoveryError: StateFlow<String?> = mdns.error

    /** "Found [phone]. Connect?" — an unpaired phone the user has not answered yet. */
    private val _found = MutableStateFlow<DiscoveredPhone?>(null)
    val found: StateFlow<DiscoveredPhone?> = _found

    private val _pairing = MutableStateFlow<PairingRequest?>(null)
    val pairing: StateFlow<PairingRequest?> = _pairing

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    val active: ActivePhone? get() = (status.value as? ConnectionStatus.Connected)?.active

    private val mutex = Mutex()
    private var loops: Job? = null
    private val ignored = HashSet<String>()
    private val prompted = HashSet<String>()
    /** Phones the user disconnected from: not reconnected automatically until they connect again. */
    private val userDisconnected = HashSet<String>()
    private var lastActive: ActivePhone? = null

    fun start() {
        if (loops?.isActive == true) return
        _status.value = ConnectionStatus.Searching
        loops = scope.launch {
            launch(Dispatchers.IO) { mdns.start() }
            usb.start(this)
            launch { discovered.collect { onDiscovered(it) } }
            launch { heartbeat() }
            launch { retryKnownAddresses() }
        }
    }

    fun stop() {
        loops?.cancel(); loops = null
        mdns.stop(); usb.stop()
        disconnectQuietly()
        _status.value = ConnectionStatus.Off
    }

    fun clearMessage() { _message.value = null }

    // ---------------------------------------------------------------- user actions

    fun connect(target: DiscoveredPhone) {
        _found.value = null
        target.deviceId?.let { userDisconnected -= it }
        scope.launch { connectTo(target, interactive = true) }
    }

    fun ignore(target: DiscoveredPhone) {
        ignored += target.key
        _found.value = null
    }

    /** "IP" or "IP:port" typed by the user. */
    fun connectManual(text: String) {
        val t = text.trim().removePrefix("http://").trimEnd('/')
        val host: String
        val port: Int
        if (t.count { it == ':' } == 1) {
            host = t.substringBefore(':'); port = t.substringAfter(':').toIntOrNull() ?: -1
        } else { host = t; port = SyncProtocol.FIRST_PORT }
        if (host.isBlank() || port !in 1..65535) { _message.value = "Enter the phone's address, e.g. 192.168.1.23 or 192.168.1.23:47821"; return }
        connect(DiscoveredPhone("manual:$host:$port", host, null, PhoneEndpoint(host, port, Transport.MANUAL)))
    }

    fun pair(code: String) {
        val req = _pairing.value ?: return
        if (req.busy) return
        val digits = code.filter { it.isDigit() }
        if (digits.length != 6) { _pairing.value = req.copy(error = "The code has 6 digits."); return }
        _pairing.value = req.copy(busy = true, error = null)
        scope.launch {
            mutex.withLock {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val client = PhoneClient(req.target.endpoint, identity)
                        client.info()
                        val phone = client.pair(digits, req.info.deviceName)
                        paired.save(phone)
                        val info = client.info()
                        client.hello(phone)
                        ActivePhone(phone, client, info)
                    }
                }
                result.onSuccess { a ->
                    _pairing.value = null
                    setConnected(a)
                    _message.value = "Paired with ${a.name}"
                }.onFailure { e ->
                    // Only if the dialog is still open for this phone (it may have been cancelled meanwhile).
                    if (_pairing.value?.target?.key == req.target.key) _pairing.value = req.copy(busy = false, error = pairingError(e))
                }
            }
        }
    }

    fun cancelPairing() { _pairing.value = null; if (active == null) _status.value = ConnectionStatus.Searching }

    fun disconnect() {
        active?.phone?.deviceId?.let { userDisconnected += it }
        disconnectQuietly()
        _status.value = ConnectionStatus.Searching
    }

    fun forget(deviceId: String) {
        if (active?.phone?.deviceId == deviceId) disconnect()
        paired.remove(deviceId)
        _message.value = "Forgotten. To connect again, pair with a new code from the phone."
    }

    /** Called when the phone said our pairing is gone (it was removed on the phone). */
    fun onPairingRevoked(deviceId: String) {
        paired.remove(deviceId)
        disconnectQuietly()
        _status.value = ConnectionStatus.Searching
        _message.value = "The phone no longer knows this computer. Pair again to reconnect."
    }

    // ---------------------------------------------------------------- internals

    private fun onDiscovered(list: List<DiscoveredPhone>) {
        if (status.value is ConnectionStatus.Connected || status.value is ConnectionStatus.Connecting || _pairing.value != null) return
        // A paired phone reconnects by itself.
        val auto = list.firstOrNull { d -> d.deviceId != null && paired.find(d.deviceId) != null && d.deviceId !in userDisconnected }
        if (auto != null) { scope.launch { connectTo(auto, interactive = false) }; return }
        // Otherwise ask about the first new phone (once per session).
        if (_found.value == null) {
            list.firstOrNull { d -> d.key !in ignored && d.key !in prompted && (d.deviceId == null || paired.find(d.deviceId) == null) }
                ?.let { prompted += it.key; _found.value = it }
        }
    }

    private suspend fun connectTo(target: DiscoveredPhone, interactive: Boolean) = mutex.withLock {
        if (status.value is ConnectionStatus.Connected) {
            if (!interactive) return@withLock
            disconnectQuietly()
        }
        val previous = status.value
        _status.value = ConnectionStatus.Connecting(target.name)
        val outcome = withContext(Dispatchers.IO) {
            runCatching {
                val client = PhoneClient(target.endpoint, identity)
                val info = client.info()
                val phone = paired.find(info.deviceId)
                if (phone == null) {
                    client.close()
                    return@runCatching PairingRequest(target, info)
                }
                try {
                    client.hello(phone)
                } catch (e: SyncException) {
                    client.close()
                    if (e.code == ErrorDto.UNKNOWN_CLIENT) {
                        paired.remove(phone.deviceId)
                        return@runCatching PairingRequest(target, info, error = "The phone no longer knows this computer. Enter a new code.")
                    }
                    throw e
                }
                if (target.endpoint.transport != Transport.USB) paired.rememberEndpoint(phone.deviceId, target.endpoint.host, target.endpoint.port)
                ActivePhone(paired.find(phone.deviceId) ?: phone, client, info)
            }
        }
        outcome.onSuccess { r ->
            when (r) {
                is ActivePhone -> setConnected(r)
                is PairingRequest -> {
                    _status.value = ConnectionStatus.Searching
                    if (interactive || r.error != null) _pairing.value = r
                    else if (_found.value == null && target.key !in ignored) _found.value = target
                }
            }
        }.onFailure { e ->
            _status.value = if (previous is ConnectionStatus.Reconnecting) previous else ConnectionStatus.Searching
            if (interactive) _message.value = "Could not connect to ${target.name}: ${e.message}"
        }
    }

    private fun setConnected(a: ActivePhone) {
        lastActive?.takeIf { it !== a }?.client?.close()
        lastActive = a
        userDisconnected -= a.phone.deviceId
        _status.value = ConnectionStatus.Connected(a)
    }

    private fun disconnectQuietly() {
        lastActive?.client?.close()
        lastActive = null
    }

    /** Checks the connection every few seconds; on failure switches to Reconnecting and retries. */
    private suspend fun heartbeat() {
        while (scope.isActive) {
            delay(HEARTBEAT_MS)
            when (val s = status.value) {
                is ConnectionStatus.Connected -> {
                    // One lost packet on busy Wi-Fi should not flip the status, so a failed hello is
                    // retried at once; two failures in a row (about 4 + 2x3 s at worst) mean the phone is gone.
                    val ok = withContext(Dispatchers.IO) {
                        runCatching { s.active.client.hello(s.active.phone, HELLO_TIMEOUT) }
                            .recoverCatching { e ->
                                if (e is SyncException && e.code == ErrorDto.UNKNOWN_CLIENT) throw e
                                s.active.client.hello(s.active.phone, HELLO_TIMEOUT)
                            }
                    }
                    ok.onFailure { e ->
                        if (e is SyncException && e.code == ErrorDto.UNKNOWN_CLIENT) { onPairingRevoked(s.active.phone.deviceId); return@onFailure }
                        if (status.value === s) _status.value = ConnectionStatus.Reconnecting(s.active.name)
                    }
                }
                is ConnectionStatus.Reconnecting -> {
                    val last = lastActive ?: continue
                    val ok = withContext(Dispatchers.IO) {
                        runCatching { last.client.info(); last.client.hello(last.phone, HELLO_TIMEOUT) }
                    }
                    if (ok.isSuccess) _status.value = ConnectionStatus.Connected(last)
                    else {
                        // The address may have changed (DHCP) or USB replaced Wi-Fi: use discovery.
                        discovered.value.firstOrNull { it.deviceId == last.phone.deviceId }?.let { d ->
                            if (d.endpoint != last.client.endpoint) connectTo(d, interactive = false)
                        }
                    }
                }
                else -> Unit
            }
        }
    }

    /**
     * mDNS is often blocked (guest Wi-Fi, some routers, firewalls). While searching, also try the last
     * address of each paired phone directly.
     */
    private suspend fun retryKnownAddresses() {
        while (scope.isActive) {
            delay(KNOWN_ADDRESS_RETRY_MS)
            if (status.value != ConnectionStatus.Searching || _pairing.value != null) continue
            for (p in paired.phones.value) {
                if (p.deviceId in userDisconnected) continue
                val host = p.lastHost ?: continue
                val port = p.lastPort ?: continue
                val target = DiscoveredPhone("known:${p.deviceId}", p.deviceName, p.deviceId, PhoneEndpoint(host, port, Transport.MANUAL))
                connectTo(target, interactive = false)
                if (status.value is ConnectionStatus.Connected) break
            }
        }
    }

    private fun pairingError(e: Throwable): String = when {
        e is SyncException && e.code == ErrorDto.WRONG_CODE -> "Wrong code. ${e.attemptsLeft ?: 0} attempt(s) left."
        e is SyncException && e.code == ErrorDto.LOCKED -> "Too many wrong codes. Tap \"New code\" on the phone and try again."
        e is SyncException && e.code == ErrorDto.PAIRING_CLOSED -> "The phone is not showing a code. Tap \"Pair a computer\" on the phone's Sync screen."
        else -> e.message ?: "Pairing failed."
    }

    companion object {
        const val HEARTBEAT_MS = 4_000L
        const val KNOWN_ADDRESS_RETRY_MS = 10_000L
        val HELLO_TIMEOUT: java.time.Duration = java.time.Duration.ofSeconds(3)
    }
}
