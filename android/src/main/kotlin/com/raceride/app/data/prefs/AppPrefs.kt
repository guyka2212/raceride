package com.raceride.app.data.prefs

import android.content.Context
import androidx.core.content.edit
import com.raceride.app.domain.RecordingConfig
import com.raceride.app.domain.VehicleType
import kotlinx.serialization.json.Json

/** Small settings. Uses commit() for the active-recording marker so it survives an immediate kill. */
class AppPrefs(context: Context) {
    private val p = context.getSharedPreferences("raceride", Context.MODE_PRIVATE)

    fun lastTrack(type: VehicleType): String = p.getString("lastTrack.${type.name}", "") ?: ""
    fun lastVehicle(type: VehicleType): String = p.getString("lastVehicle.${type.name}", "") ?: ""
    var lastType: VehicleType
        get() = runCatching { VehicleType.valueOf(p.getString("lastType", "")!!) }.getOrDefault(VehicleType.KARTING)
        set(v) = p.edit { putString("lastType", v.name) }

    fun rememberSetup(type: VehicleType, track: String, vehicle: String) = p.edit {
        putString("lastTrack.${type.name}", track)
        putString("lastVehicle.${type.name}", vehicle)
        putString("lastType", type.name)
    }

    var onboardingDone: Boolean
        get() = p.getBoolean("onboardingDone", false)
        set(v) = p.edit { putBoolean("onboardingDone", v) }

    var keepScreenOn: Boolean
        get() = p.getBoolean("keepScreenOn", false)
        set(v) = p.edit { putBoolean("keepScreenOn", v) }

    /** Debug only: name of the bundled sample replayed instead of real sensors, or null. */
    var simulatorAsset: String?
        get() = p.getString("simulatorAsset", null)
        set(v) = p.edit { putString("simulatorAsset", v) }

    // ---------------------------------------------------------------- sync with a computer

    /** Stable random id the computers know this phone by (not a hardware id). */
    val syncDeviceId: String
        @Synchronized get() = p.getString("sync.deviceId", null) ?: java.util.UUID.randomUUID().toString().also { id ->
            p.edit(commit = true) { putString("sync.deviceId", id) }
        }

    /** Name shown on the computer: the phone's own name from Settings, else its model. */
    var syncDeviceName: String
        get() = p.getString("sync.deviceName", null) ?: defaultDeviceName
        set(v) = p.edit { putString("sync.deviceName", v.trim().ifEmpty { defaultDeviceName }) }

    /** "Keep sync on in the background" (a foreground service runs the server). */
    var syncKeepOn: Boolean
        get() = p.getBoolean("sync.keepOn", false)
        set(v) = p.edit { putBoolean("sync.keepOn", v) }

    /** "Allow computers to delete sessions". Off by default: computers can only read. */
    var syncAllowDelete: Boolean
        get() = p.getBoolean("sync.allowDelete", false)
        set(v) = p.edit { putBoolean("sync.allowDelete", v) }

    private val defaultDeviceName: String =
        android.provider.Settings.Global.getString(context.contentResolver, android.provider.Settings.Global.DEVICE_NAME)
            ?.takeIf { it.isNotBlank() } ?: "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}".trim()

    /** Marker of the recording in progress: file path + config. Cleared on clean stop. */
    fun setActiveRecording(path: String, config: RecordingConfig) = p.edit(commit = true) {
        putString("active.path", path)
        putString("active.config", Json.encodeToString(RecordingConfig.serializer(), config))
    }

    fun activeRecording(): Pair<String, RecordingConfig>? {
        val path = p.getString("active.path", null) ?: return null
        val cfg = p.getString("active.config", null)?.let { runCatching { Json.decodeFromString(RecordingConfig.serializer(), it) }.getOrNull() } ?: return null
        return path to cfg
    }

    fun clearActiveRecording() = p.edit(commit = true) { remove("active.path"); remove("active.config") }
}
