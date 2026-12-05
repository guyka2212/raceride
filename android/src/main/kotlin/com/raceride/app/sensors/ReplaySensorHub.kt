package com.raceride.app.sensors

import android.os.Handler
import android.os.SystemClock
import com.raceride.shared.format.ChannelSeries
import com.raceride.shared.format.RrdfFile
import com.raceride.shared.format.StandardChannels

/**
 * Ride simulator (debug builds): replays a recorded or generated .rrdf through the recording pipeline
 * in real time, as if it came from the sensors. The source file's calibration segment (negative
 * timestamps, phone still) feeds the real calibration step.
 */
class ReplaySensorHub(private val file: RrdfFile, private val label: String) : SensorHub {
    private var handler: Handler? = null
    private var tick: Runnable? = null
    private var running = false

    private val imuChannels = listOfNotNull(
        file.channel(StandardChannels.IMU_ACCEL)?.let { ImuKind.ACCEL to it },
        file.channel(StandardChannels.IMU_ACCEL_LINEAR)?.let { ImuKind.LINEAR to it },
        file.channel(StandardChannels.IMU_GYRO)?.let { ImuKind.GYRO to it },
        file.channel(StandardChannels.IMU_ROTVEC)?.let { ImuKind.ROTVEC to it },
        file.channel(StandardChannels.IMU_MAG)?.let { ImuKind.MAG to it },
        file.channel(StandardChannels.ENV_PRESSURE)?.let { ImuKind.PRESSURE to it },
    ).filter { it.second.size > 0 }

    override val isSimulated get() = true

    override fun availability() = SensorAvailability(
        imuChannels.associate { (k, c) -> k to SensorDescriptor("Replay ${c.def.name}", "RaceRide", c.def.nominalRateHz ?: 0.0) },
        gpsEnabled = true,
        sourceLabel = "Simulator: $label",
    )

    override fun start(handler: Handler, listener: SensorHubListener) {
        this.handler = handler
        running = true
        val gps = file.channel(StandardChannels.GPS_FIX)
        val gnss = file.channel(StandardChannels.GNSS_STATUS)
        val firstTs = (imuChannels.map { it.second } + listOfNotNull(gps, gnss)).minOf { it.timestamps.firstOrNull() ?: Long.MAX_VALUE }
        val startElapsed = SystemClock.elapsedRealtimeNanos()
        val cursors = IntArray(imuChannels.size)
        var gpsCursor = 0
        var gnssCursor = 0

        val tick = object : Runnable {
            override fun run() {
                if (!running) return
                val now = SystemClock.elapsedRealtimeNanos()
                val fileNow = firstTs + (now - startElapsed)
                fun toElapsed(t: Long) = startElapsed + (t - firstTs)
                imuChannels.forEachIndexed { idx, (kind, ch) ->
                    while (cursors[idx] < ch.size && ch.timestamps[cursors[idx]] <= fileNow) {
                        val i = cursors[idx]++
                        listener.onImu(kind, toElapsed(ch.timestamps[i]), values(ch, i))
                    }
                }
                if (gps != null) while (gpsCursor < gps.size && gps.timestamps[gpsCursor] <= fileNow) {
                    val i = gpsCursor++
                    listener.onLocation(toElapsed(gps.timestamps[i]), DoubleArray(gps.columns.size) { gps.columns[it][i] })
                }
                if (gnss != null) while (gnssCursor < gnss.size && gnss.timestamps[gnssCursor] <= fileNow) {
                    val i = gnssCursor++
                    listener.onGnssStatus(toElapsed(gnss.timestamps[i]), gnss.columns[0][i].toInt(), gnss.columns[1][i].toInt(), gnss.columns[2][i])
                }
                handler.postDelayed(this, 10)
            }
        }
        this.tick = tick
        handler.post(tick)
    }

    private fun values(ch: ChannelSeries, i: Int) = FloatArray(ch.columns.size) { ch.columns[it][i].toFloat() }

    override fun stop() {
        running = false
        tick?.let { handler?.removeCallbacks(it) }
    }
}
