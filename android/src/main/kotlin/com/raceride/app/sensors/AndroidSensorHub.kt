package com.raceride.app.sensors

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.SystemClock
import androidx.annotation.RequiresPermission
import androidx.core.location.LocationManagerCompat
import androidx.core.location.GnssStatusCompat
import kotlin.math.abs

/**
 * Real sensors. GPS comes straight from LocationManager's GPS provider at the fastest rate the chip
 * offers (often 1 Hz, 5–10 Hz on many recent phones): the fused provider is usually capped at 1 Hz and
 * smooths the track, which hurts lap timing.
 */
class AndroidSensorHub(private val context: Context) : SensorHub {
    private val sm = context.getSystemService(SensorManager::class.java)
    private val lm = context.getSystemService(LocationManager::class.java)
    private val offsets = HashMap<ImuKind, Long>()
    private var listener: SensorHubListener? = null
    private var sensorListener: SensorEventListener? = null
    private var locationListener: LocationListener? = null
    private var gnssCallback: GnssStatusCompat.Callback? = null

    override var sensorClockOffsetNs: Long = 0
        private set

    private val wanted = linkedMapOf(
        ImuKind.ACCEL to (Sensor.TYPE_ACCELEROMETER to 100.0),
        ImuKind.LINEAR to (Sensor.TYPE_LINEAR_ACCELERATION to 100.0),
        ImuKind.GYRO to (Sensor.TYPE_GYROSCOPE to 100.0),
        ImuKind.ROTVEC to (Sensor.TYPE_ROTATION_VECTOR to 50.0),
        ImuKind.MAG to (Sensor.TYPE_MAGNETIC_FIELD to 25.0),
        ImuKind.PRESSURE to (Sensor.TYPE_PRESSURE to 10.0),
    )

    override fun availability(): SensorAvailability {
        val imu = LinkedHashMap<ImuKind, SensorDescriptor>()
        for ((kind, spec) in wanted) {
            val s = sm.getDefaultSensor(spec.first) ?: continue
            imu[kind] = SensorDescriptor(s.name, s.vendor, spec.second)
        }
        val gps = lm.allProviders.contains(LocationManager.GPS_PROVIDER) && lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
        return SensorAvailability(imu, gps, "${Build.MANUFACTURER} ${Build.MODEL}")
    }

    @SuppressLint("MissingPermission")
    @RequiresPermission(Manifest.permission.ACCESS_FINE_LOCATION)
    override fun start(handler: Handler, listener: SensorHubListener) {
        this.listener = listener
        val kinds = wanted.keys.toList()
        val byType = wanted.entries.associate { it.value.first to it.key }

        val sl = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                val kind = byType[e.sensor.type] ?: return
                val offset = offsets.getOrPut(kind) {
                    // Most devices stamp sensor events with elapsedRealtimeNanos. Some old ones used
                    // another clock: detect a large difference on the first event and correct it.
                    val now = SystemClock.elapsedRealtimeNanos()
                    val o = if (abs(now - e.timestamp) > 1_000_000_000L) now - e.timestamp else 0L
                    if (o != 0L) sensorClockOffsetNs = o
                    o
                }
                listener.onImu(kind, e.timestamp + offset, e.values)
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        sensorListener = sl
        for (kind in kinds) {
            val (type, rate) = wanted.getValue(kind)
            val sensor = sm.getDefaultSensor(type) ?: continue
            // maxReportLatency = 0: no batching, events arrive as they are measured.
            sm.registerListener(sl, sensor, (1_000_000 / rate).toInt(), 0, handler)
        }

        val ll = LocationListener { loc -> listener.onLocation(loc.elapsedRealtimeNanos, toFix(loc)) }
        locationListener = ll
        lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 0L, 0f, ll, handler.looper)

        val cb = object : GnssStatusCompat.Callback() {
            override fun onSatelliteStatusChanged(status: GnssStatusCompat) {
                var used = 0; var cn0 = 0.0
                for (i in 0 until status.satelliteCount) if (status.usedInFix(i)) { used++; cn0 += status.getCn0DbHz(i) }
                listener.onGnssStatus(SystemClock.elapsedRealtimeNanos(), used, status.satelliteCount, if (used > 0) cn0 / used else 0.0)
            }
        }
        gnssCallback = cb
        LocationManagerCompat.registerGnssStatusCallback(lm, cb, handler)
    }

    override fun stop() {
        sensorListener?.let { sm.unregisterListener(it) }
        locationListener?.let { lm.removeUpdates(it) }
        gnssCallback?.let { LocationManagerCompat.unregisterGnssStatusCallback(lm, it) }
        sensorListener = null; locationListener = null; gnssCallback = null; listener = null
    }

    private fun toFix(l: Location): DoubleArray {
        val nan = Double.NaN
        val msl = if (Build.VERSION.SDK_INT >= 34 && l.hasMslAltitude()) l.mslAltitudeMeters else nan
        return doubleArrayOf(
            l.latitude, l.longitude,
            if (l.hasAltitude()) l.altitude else nan, msl,
            if (l.hasAccuracy()) l.accuracy.toDouble() else nan,
            if (l.hasVerticalAccuracy()) l.verticalAccuracyMeters.toDouble() else nan,
            if (l.hasSpeed()) l.speed.toDouble() else nan,
            if (l.hasSpeedAccuracy()) l.speedAccuracyMetersPerSecond.toDouble() else nan,
            if (l.hasBearing()) l.bearing.toDouble() else nan,
            if (l.hasBearingAccuracy()) l.bearingAccuracyDegrees.toDouble() else nan,
        )
    }
}
