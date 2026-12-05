package com.raceride.app.sensors

import android.os.Handler

enum class ImuKind { ACCEL, LINEAR, GYRO, ROTVEC, MAG, PRESSURE }

/** What this device (or simulator) provides. */
data class SensorAvailability(
    val imu: Map<ImuKind, SensorDescriptor>,
    val gpsEnabled: Boolean,
    val sourceLabel: String,
) {
    fun has(kind: ImuKind) = kind in imu
}

data class SensorDescriptor(val name: String, val vendor: String?, val rateHz: Double)

/**
 * Callbacks arrive on the handler given to [SensorHub.start]. All timestamps are already converted
 * to the elapsedRealtimeNanos timebase.
 */
interface SensorHubListener {
    fun onImu(kind: ImuKind, elapsedNs: Long, values: FloatArray)
    /** Values in `gps.fix` component order; NaN where the device has no value. */
    fun onLocation(elapsedNs: Long, fix: DoubleArray)
    fun onGnssStatus(elapsedNs: Long, used: Int, visible: Int, meanCn0: Double)
}

interface SensorHub {
    fun availability(): SensorAvailability
    fun start(handler: Handler, listener: SensorHubListener)
    fun stop()
    /** Offset applied to SensorEvent timestamps (0 on most devices), for metadata. */
    val sensorClockOffsetNs: Long get() = 0
    val isSimulated: Boolean get() = false
}
