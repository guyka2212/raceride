package com.raceride.app.domain

import com.raceride.shared.format.SessionType
import kotlinx.serialization.Serializable

enum class VehicleType(val rrdfType: String, val label: String) {
    KARTING(SessionType.KARTING, "Karting"),
    DIRTBIKE(SessionType.DIRTBIKE, "Dirt bike");

    companion object {
        fun fromRrdf(type: String) = entries.firstOrNull { it.rrdfType == type } ?: KARTING
    }
}

@Serializable
data class RecordingConfig(
    val type: String,
    val trackName: String,
    val vehicleName: String,
    /** Debug only: replay a bundled sample through the pipeline instead of real sensors. */
    val simulatorAsset: String? = null,
)

/** A row of the session index. The .rrdf file is the source of truth. */
data class SessionInfo(
    val id: String,
    val path: String,
    val type: VehicleType,
    val startEpochMs: Long,
    val timeZone: String?,
    val title: String?,
    val trackName: String?,
    val vehicleName: String?,
    val durationNs: Long,
    val distanceM: Double?,
    val maxSpeedMps: Double?,
    val lapCount: Int?,
    val bestLapNs: Long?,
    val jumpCount: Int?,
    val finalized: Boolean,
    val damaged: Boolean,
    val simulated: Boolean,
    val fileSize: Long,
) {
    val displayName: String get() = title?.takeIf { it.isNotBlank() } ?: trackName?.takeIf { it.isNotBlank() } ?: type.label
}

data class LiveTelemetry(
    val elapsedNs: Long = 0,
    val speedMps: Double? = null,
    val maxSpeedMps: Double = 0.0,
    val distanceM: Double = 0.0,
    val gpsAccuracyM: Double? = null,
    val gpsRateHz: Double = 0.0,
    val satellitesUsed: Int = 0,
    val hasFix: Boolean = false,
    val gLong: Double = 0.0,
    val gLat: Double = 0.0,
    val leanDeg: Double? = null,
    val yawResolved: Boolean = false,
    val bytesWritten: Long = 0,
    val markers: Int = 0,
    val resumed: Boolean = false,
    val warnings: List<String> = emptyList(),
    // Laps (when a start/finish line is set) and jumps (dirt bike)
    val hasTiming: Boolean = false,
    val trackName: String? = null,
    val lapCount: Int = 0,
    /** Time into the lap in progress; null before the first crossing. */
    val currentLapNs: Long? = null,
    val lastLapNs: Long? = null,
    val bestLapNs: Long? = null,
    val lastLapIsBest: Boolean = false,
    /** Gap to the best lap at the same distance (positive = slower). */
    val deltaNs: Long? = null,
    val jumpCount: Int = 0,
    val lastJumpAirNs: Long? = null,
    /** Short message to show for a few seconds (line set, track recognised, jump). */
    val notice: String? = null,
)

sealed interface RecordingState {
    data object Idle : RecordingState
    data class Calibrating(
        val type: VehicleType,
        /** 0..1 of the 3 s still window. */
        val progress: Float,
        val still: Boolean,
        val message: String,
    ) : RecordingState
    data class Recording(val type: VehicleType, val live: LiveTelemetry) : RecordingState
    data object Stopping : RecordingState
    data class Finished(val sessionId: String, val path: String, val live: LiveTelemetry, val type: VehicleType) : RecordingState
    data class Failed(val message: String, val savedPath: String?) : RecordingState

    val isActive: Boolean get() = this is Calibrating || this is Recording || this is Stopping
}
