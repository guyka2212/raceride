package com.raceride.shared.format

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject

/** JSON configuration used for all RRDF metadata (lenient on read, compact on write). */
val RrdfJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = true
    encodeDefaults = true
    isLenient = false
}

@Serializable
data class ChannelDef(
    val id: Int,
    val name: String,
    val components: List<String> = emptyList(),
    val valueType: String,
    val unit: String = "",
    val frame: String? = null,
    val nominalRateHz: Double? = null,
    val scale: Double = 1.0,
    val offset: Double = 0.0,
    val source: String? = null,
    val sensorName: String? = null,
    val derived: Boolean = false,
) {
    /** Null if this reader does not know the value type: the channel must then be skipped. */
    val type: ValueType? get() = ValueType.fromId(valueType)
    val componentCount: Int get() = if (type == ValueType.EVENT) 0 else maxOf(1, components.size)
}

@Serializable
data class FormatVersion(val major: Int = Rrdf.VERSION_MAJOR, val minor: Int = Rrdf.VERSION_MINOR)

@Serializable
data class DeviceInfo(val manufacturer: String? = null, val model: String? = null, val sdk: Int? = null)

@Serializable
data class AppInfo(val name: String = "RaceRide", val version: String = "0.0.0", val build: Int = 0)

@Serializable
data class TrackRef(val name: String? = null, val trackId: String? = null)

@Serializable
data class VehicleRef(val name: String? = null)

@Serializable
data class Calibration(
    val method: String = "static-gravity",
    val durationNs: Long? = null,
    val gravityPhone: List<Double>? = null,
    val stillnessStdDev: Double? = null,
    /** 3x3 row-major rotation, phone frame -> vehicle frame (x=forward, y=left, z=up). */
    val phoneToVehicle: List<Double> = listOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0),
    /** unresolved | motion-refined | manual */
    val yawSource: String = "unresolved",
)

@Serializable
data class ClockInfo(val sensorToElapsedOffsetNs: Long = 0)

@Serializable
data class LatLon(val lat: Double, val lon: Double)

@Serializable
data class TimingLine(val a: LatLon, val b: LatLon)

@Serializable
data class Timing(val startFinish: TimingLine? = null, val sectors: List<TimingLine> = emptyList())

@Serializable
data class LapSummary(val n: Int, val startNs: Long, val lapNs: Long, val sectorsNs: List<Long> = emptyList())

@Serializable
data class ComputedBy(val app: String? = null, val algoVersion: Int = 1)

@Serializable
data class SessionSummary(
    val durationNs: Long? = null,
    val distanceM: Double? = null,
    val maxSpeedMps: Double? = null,
    val avgSpeedMps: Double? = null,
    val maxAccelG: Double? = null,
    val maxBrakeG: Double? = null,
    val maxLatG: Double? = null,
    val elevGainM: Double? = null,
    val elevLossM: Double? = null,
    val lapCount: Int? = null,
    val bestLapNs: Long? = null,
    val laps: List<LapSummary> = emptyList(),
    val jumpCount: Int? = null,
    val maxAirNs: Long? = null,
    val computedBy: ComputedBy? = null,
)

@Serializable
data class UserFields(val title: String? = null, val notes: String? = null)

object SessionType {
    const val KARTING = "karting"
    const val DIRTBIKE = "dirtbike"
}

/** Typed view of the merged metadata JSON. Unknown keys are kept in the raw [JsonObject]. */
@Serializable
data class SessionMetadata(
    val format: FormatVersion = FormatVersion(),
    val sessionId: String,
    val type: String,
    val startTime: String,
    val timeZone: String? = null,
    val t0ElapsedRealtimeNs: Long = 0,
    val durationNs: Long? = null,
    val device: DeviceInfo = DeviceInfo(),
    val app: AppInfo = AppInfo(),
    val track: TrackRef = TrackRef(),
    val vehicle: VehicleRef = VehicleRef(),
    val calibration: Calibration? = null,
    val clock: ClockInfo = ClockInfo(),
    val channels: List<ChannelDef> = emptyList(),
    val timing: Timing = Timing(),
    val summary: SessionSummary? = null,
    val user: UserFields = UserFields(),
    @SerialName("ext") val ext: JsonObject = JsonObject(emptyMap()),
) {
    fun toJson(): JsonObject = RrdfJson.encodeToJsonElement(this).jsonObject

    companion object {
        fun fromJson(json: JsonElement): SessionMetadata = RrdfJson.decodeFromJsonElement(json)
    }
}
