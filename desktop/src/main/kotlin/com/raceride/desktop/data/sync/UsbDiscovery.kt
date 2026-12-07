package com.raceride.desktop.data.sync

import com.raceride.shared.sync.SyncProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

data class UsbState(
    /** The adb in use, or null if none was found. */
    val adb: File? = null,
    val adbError: String? = null,
    /** Every device adb sees, including unauthorised ones (for the help text). */
    val devices: List<AdbDevice> = emptyList(),
    /** Devices whose RaceRide sync server answered through an adb forward. */
    val phones: Map<String, DiscoveredPhone> = emptyMap(),
)

/**
 * Finds phones on USB: polls `adb devices`, forwards a local port to the phone app's server port, and
 * checks `/v1/info` answers. The phone app must have its Sync screen open (or sync kept on).
 */
class UsbDiscovery(private val locator: AdbLocator, private val identity: ClientIdentity) {
    private val _state = MutableStateFlow(UsbState())
    val state: StateFlow<UsbState> = _state

    private var job: Job? = null
    private var adb: Adb? = null

    private class Forward(val localPort: Int, val remotePort: Int, val phone: DiscoveredPhone)
    private val forwards = HashMap<String, Forward>()
    private val lastProbe = HashMap<String, Long>()

    fun start(scope: CoroutineScope) {
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) {
            while (isActive) {
                runCatching { poll() }.onFailure { e -> _state.update { it.copy(adbError = e.message) } }
                delay(POLL_MS)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        val a = adb
        for ((serial, f) in forwards) a?.removeForward(serial, f.localPort)
        forwards.clear()
        _state.update { it.copy(phones = emptyMap()) }
    }

    /** Looks for adb again (after the user installed it or downloaded platform-tools). */
    fun relocate() { adb = null }

    private fun poll() {
        val a = adb ?: locator.find()?.let(::Adb)?.also { adb = it }
        if (a == null) {
            _state.value = UsbState(adbError = null)
            return
        }
        val devices = try { a.devices() } catch (e: Adb.AdbException) {
            _state.value = UsbState(adb = a.executable, adbError = e.message)
            return
        }
        val ready = devices.filter { it.ready }.associateBy { it.serial }

        // Drop forwards for unplugged devices or servers that stopped answering.
        val it = forwards.entries.iterator()
        while (it.hasNext()) {
            val (serial, f) = it.next()
            val alive = serial in ready && runCatching { PhoneClient(f.phone.endpoint, identity).use { c -> c.info() } }.isSuccess
            if (!alive) { a.removeForward(serial, f.localPort); it.remove() }
        }

        // Probe devices without a working forward, at most every PROBE_MS each.
        val now = System.currentTimeMillis()
        for (d in ready.values) {
            if (d.serial in forwards) continue
            if (now - (lastProbe[d.serial] ?: 0L) < PROBE_MS) continue
            lastProbe[d.serial] = now
            probe(a, d)?.let { forwards[d.serial] = it }
        }

        _state.value = UsbState(
            adb = a.executable,
            devices = devices,
            phones = forwards.values.associate { it.phone.key to it.phone },
        )
    }

    private fun probe(a: Adb, d: AdbDevice): Forward? {
        for (remote in SyncProtocol.FIRST_PORT..SyncProtocol.LAST_PORT) {
            val local = runCatching { a.forward(d.serial, remote) }.getOrNull() ?: return null
            val endpoint = PhoneEndpoint("127.0.0.1", local, Transport.USB)
            val info = runCatching { PhoneClient(endpoint, identity).use { it.info() } }.getOrNull()
            if (info != null) {
                return Forward(local, remote, DiscoveredPhone("usb:${d.serial}", info.deviceName.ifBlank { d.displayName }, info.deviceId, endpoint))
            }
            a.removeForward(d.serial, local)
        }
        return null
    }

    companion object {
        const val POLL_MS = 2_000L
        const val PROBE_MS = 4_000L
    }
}
