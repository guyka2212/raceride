package com.raceride.shared.sync

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Constants of the sync protocol. See docs/SYNC_PROTOCOL.md. */
object SyncProtocol {
    const val VERSION = 1
    /** DNS-SD service type, as Android NSD writes it (jmDNS adds ".local."). */
    const val SERVICE_TYPE = "_rrdf._tcp"
    const val TXT_VERSION = "v"
    const val TXT_DEVICE_ID = "id"
    const val FIRST_PORT = 47821
    const val LAST_PORT = 47830
    const val SRP_IDENTITY = "rrdf"
    const val PAIRING_WINDOW_MS = 5 * 60_000L
    const val PAIRING_ATTEMPTS = 3

    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }
}

@Serializable
data class InfoDto(
    val protocol: Int,
    val deviceId: String,
    val deviceName: String,
    val appVersion: String,
    val pairingOpen: Boolean,
    val allowDelete: Boolean,
    val serverTimeMs: Long,
)

@Serializable data class PairStartRequest(val clientId: String, val clientName: String)
@Serializable data class PairStartResponse(val pairingId: String, val salt: String, val b: String)
@Serializable data class PairFinishRequest(val pairingId: String, val a: String, val m1: String)
@Serializable data class PairFinishResponse(val m2: String, val deviceId: String, val deviceName: String)

@Serializable data class HelloDto(val deviceId: String, val deviceName: String, val clientName: String)

/** One recording on the phone, metadata only. */
@Serializable
data class PhoneSession(
    val sessionId: String,
    val fileName: String,
    val sizeBytes: Long,
    val modifiedMs: Long,
    val type: String,
    val startTime: String? = null,
    val title: String? = null,
    val trackName: String? = null,
    val vehicleName: String? = null,
    val durationNs: Long = 0,
    val distanceM: Double? = null,
    val maxSpeedMps: Double? = null,
    val lapCount: Int? = null,
    val finalized: Boolean = true,
    val damaged: Boolean = false,
    val simulated: Boolean = false,
    /** True while this session is being recorded: it cannot be downloaded yet. */
    val recording: Boolean = false,
)

@Serializable data class SessionListDto(val sessions: List<PhoneSession>)
@Serializable data class FileInfoDto(val sessionId: String, val sizeBytes: Long, val sha256: String, val modifiedMs: Long)
@Serializable data class DeletedDto(val deleted: Boolean)

@Serializable
data class ErrorDto(val error: String, val message: String = "", val attemptsLeft: Int? = null) {
    companion object {
        const val PAIRING_CLOSED = "pairing_closed"
        const val WRONG_CODE = "wrong_code"
        const val LOCKED = "locked"
        const val UNKNOWN_PAIRING = "unknown_pairing"
        const val UNKNOWN_CLIENT = "unknown_client"
        const val BAD_SIGNATURE = "bad_signature"
        const val STALE_REQUEST = "stale_request"
        const val NOT_FOUND = "not_found"
        const val RECORDING = "recording"
        const val CHANGED = "changed"
        const val DELETE_DISABLED = "delete_disabled"
        const val BAD_REQUEST = "bad_request"
        const val SERVER_ERROR = "server_error"
    }
}
