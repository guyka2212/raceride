package com.raceride.app.recording

import android.os.Handler
import android.os.SystemClock
import com.raceride.app.data.storage.SessionFiles
import com.raceride.app.data.tracks.TrackStore
import com.raceride.app.domain.LiveTelemetry
import com.raceride.app.domain.RecordingConfig
import com.raceride.app.domain.RecordingState
import com.raceride.app.domain.VehicleType
import com.raceride.app.sensors.ImuKind
import com.raceride.app.sensors.SensorHub
import com.raceride.app.sensors.SensorHubListener
import com.raceride.shared.analysis.AttitudeMath
import com.raceride.shared.analysis.GravityCalibrator
import com.raceride.shared.analysis.MountMath
import com.raceride.shared.analysis.SessionAnalysis
import com.raceride.shared.analysis.SessionStats
import com.raceride.shared.analysis.SessionTimeline
import com.raceride.shared.analysis.jumps.Jump
import com.raceride.shared.analysis.timing.TimingEvent
import com.raceride.shared.analysis.YawEstimator
import com.raceride.shared.format.AppInfo
import com.raceride.shared.format.Calibration
import com.raceride.shared.format.ChannelDef
import com.raceride.shared.format.ClockInfo
import com.raceride.shared.format.DeviceInfo
import com.raceride.shared.format.EventCode
import com.raceride.shared.format.RrdfJson
import com.raceride.shared.format.RrdfReader
import com.raceride.shared.format.RrdfWriter
import com.raceride.shared.format.SessionMetadata
import com.raceride.shared.format.SessionSummary
import com.raceride.shared.format.StandardChannels
import com.raceride.shared.format.Timing
import com.raceride.shared.format.TrackRef
import com.raceride.shared.format.VehicleRef
import com.raceride.shared.io.FileSink
import com.raceride.shared.io.FileSource
import com.raceride.shared.math.Mat3
import com.raceride.shared.math.Vec3
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * The recording pipeline. Every method runs on [handler]'s thread (sensor callbacks are delivered
 * there too), so the writer is only ever touched from one thread.
 */
class RecordingEngine(
    private val handler: Handler,
    private val hub: SensorHub,
    private val files: SessionFiles,
    private val config: RecordingConfig,
    private val app: AppInfo,
    private val device: DeviceInfo,
    private val battery: () -> Pair<Double, Double>?,
    private val tracks: TrackStore,
    private val onFileCreated: (File) -> Unit,
    private val onState: (RecordingState) -> Unit,
) : SensorHubListener {

    private enum class Phase { CALIBRATING, RECORDING, DONE }

    private val type = VehicleType.fromRrdf(config.type)
    private var phase = Phase.CALIBRATING

    // --- calibration ---
    private val calibrator = GravityCalibrator()
    private var calibStartNs = 0L
    private var calibBeganNs = 0L
    private val buffer = ArrayDeque<Buffered>()
    private class Buffered(val kind: ImuKind?, val elapsedNs: Long, val values: FloatArray?, val fix: DoubleArray?, val gnss: DoubleArray?)

    // --- recording ---
    private var file: File? = null
    private var sink: FileSink? = null
    private var writer: RrdfWriter? = null
    private var t0 = 0L
    private var ids = ChannelIds()
    private var mount: Mat3 = Mat3.IDENTITY
    private var yaw: YawEstimator? = null
    private var yawResolved = false
    private var resumed = false
    private var stats = SessionStats()

    // live
    private var lastFixElapsed = 0L
    private var hadFix = false
    private var gpsLost = false
    private var gpsIntervalEma = 0.0
    private var lastAccuracy: Double? = null
    private var sats = 0
    private var gLong = 0.0; private var gLat = 0.0; private var lastLinNs = 0L
    private var lean: Double? = null
    private var markers = 0
    private val warnings = ArrayList<String>()
    private val lapsJumps = LiveTiming(detectJumps = type == VehicleType.DIRTBIKE)
    private var trackMatchTried = false
    private var trackName: String? = config.trackName.ifBlank { null }
    private var notice: String? = null
    private var noticeUntilNs = 0L
    // 0 (not Long.MIN_VALUE): "now - last" must not overflow, so the first check runs on the first tick.
    private var lastBatteryNs = 0L
    private var lastStorageCheckNs = 0L
    private var lastLiveNs = 0L
    private var lastT = 0L

    private val tick = object : Runnable {
        override fun run() {
            if (phase == Phase.DONE) return
            onTick()
            handler.postDelayed(this, 250)
        }
    }

    // ============================================================================================
    // lifecycle
    // ============================================================================================

    fun start() {
        val avail = hub.availability()
        if (!avail.has(ImuKind.ACCEL)) warnings += "No accelerometer: g-forces, calibration and jumps are unavailable."
        if (!avail.has(ImuKind.GYRO)) warnings += "No gyroscope: the forward direction is refined from GPS only."
        if (!avail.has(ImuKind.ROTVEC)) warnings += "No rotation sensor: lean angle unavailable."
        if (!avail.has(ImuKind.PRESSURE)) warnings += "No barometer: elevation from GPS (less precise)."
        if (!avail.gpsEnabled) warnings += "GPS is switched off: speed, distance and laps need it."
        calibStartNs = SystemClock.elapsedRealtimeNanos()
        calibBeganNs = calibStartNs
        hub.start(handler, this)
        handler.post(tick)
        publishCalibrating(0f, true, "Keep the phone still in its mount")
        if (!avail.has(ImuKind.ACCEL)) handler.postDelayed({ if (phase == Phase.CALIBRATING) beginRecording(SystemClock.elapsedRealtimeNanos(), null) }, CALIB_NS / 1_000_000)
    }

    /** Continues a recording whose process was killed. Returns false if it cannot (e.g. after a reboot). */
    fun resume(existing: File): Boolean {
        val s = FileSink(existing)
        val w = try { RrdfWriter.resume(s) } catch (e: Exception) { s.close(); return false }
        val meta = w.metadata
        val now = SystemClock.elapsedRealtimeNanos()
        val last = w.lastTimestampNs ?: 0L
        if (now - meta.t0ElapsedRealtimeNs < last) { // elapsedRealtime went backwards: phone rebooted
            s.close()
            return false
        }
        file = existing; sink = s; writer = w
        t0 = meta.t0ElapsedRealtimeNs
        ids = ChannelIds.from(meta.channels)
        mount = meta.calibration?.phoneToVehicle?.let { Mat3.fromList(it) } ?: Mat3.IDENTITY
        yawResolved = meta.calibration?.yawSource == "motion-refined" || meta.calibration?.yawSource == "manual"
        if (!yawResolved) yaw = YawEstimator(mount)
        resumed = true
        if (meta.timing.startFinish != null) { lapsJumps.setTiming(meta.timing); trackMatchTried = true }
        // Live distance / max speed continue from what is already in the file.
        stats = runCatching { FileSource(existing).use { SessionStats.replay(RrdfReader.read(it)) } }.getOrElse { SessionStats() }
        val gap = now - t0 - last
        ids.events?.let { w.event(it, now - t0, EventCode.RECORDING_RESUMED, """{"gapNs":$gap}""") }
        w.flush()
        phase = Phase.RECORDING
        hub.start(handler, this)
        handler.post(tick)
        publishLive(force = true)
        return true
    }

    fun marker() {
        if (phase != Phase.RECORDING) return
        val w = writer ?: return
        ids.events?.let { guard { w.event(it, now(), EventCode.USER_MARKER, """{"n":${markers + 1}}""") } }
        markers++
        publishLive(force = true)
    }

    fun stop() {
        when (phase) {
            Phase.CALIBRATING -> { finishEngine(); onState(RecordingState.Idle) }
            Phase.RECORDING -> finishRecording(null)
            Phase.DONE -> Unit
        }
    }

    // ============================================================================================
    // sensor callbacks
    // ============================================================================================

    override fun onImu(kind: ImuKind, elapsedNs: Long, values: FloatArray) {
        when (phase) {
            Phase.CALIBRATING -> calibrating(kind, elapsedNs, values)
            Phase.RECORDING -> recordImu(kind, elapsedNs, values)
            Phase.DONE -> Unit
        }
    }

    override fun onLocation(elapsedNs: Long, fix: DoubleArray) {
        when (phase) {
            Phase.CALIBRATING -> { buffer += Buffered(null, elapsedNs, null, fix, null); noteFix(elapsedNs, fix) }
            Phase.RECORDING -> recordFix(elapsedNs, fix)
            Phase.DONE -> Unit
        }
    }

    override fun onGnssStatus(elapsedNs: Long, used: Int, visible: Int, meanCn0: Double) {
        sats = used
        val v = doubleArrayOf(used.toDouble(), visible.toDouble(), meanCn0)
        when (phase) {
            Phase.CALIBRATING -> buffer += Buffered(null, elapsedNs, null, null, v)
            Phase.RECORDING -> ids.gnss?.let { id -> guard { writer!!.append(id, elapsedNs - t0, v) } }
            Phase.DONE -> Unit
        }
    }

    // ============================================================================================
    // calibration
    // ============================================================================================

    private fun calibrating(kind: ImuKind, elapsedNs: Long, values: FloatArray) {
        buffer += Buffered(kind, elapsedNs, values.copyOf(), null, null)
        while (buffer.isNotEmpty() && buffer.first().elapsedNs < elapsedNs - CALIB_NS - 500_000_000L) buffer.removeFirst()
        if (kind != ImuKind.ACCEL) return

        calibrator.add(values[0].toDouble(), values[1].toDouble(), values[2].toDouble())
        val elapsedInWindow = elapsedNs - calibStartNs
        val moving = calibrator.count >= GravityCalibrator.MIN_SAMPLES && calibrator.stdDev > GravityCalibrator.STILL_THRESHOLD
        val giveUp = elapsedNs - calibBeganNs > CALIB_GIVE_UP_NS
        if (moving && !giveUp) {
            calibrator.reset()
            calibStartNs = elapsedNs
            publishCalibrating(0f, false, "Phone is moving — hold it still in the mount")
            return
        }
        val progress = (elapsedInWindow.toFloat() / CALIB_NS).coerceIn(0f, 1f)
        if (progress >= 1f && calibrator.count >= GravityCalibrator.MIN_SAMPLES) {
            if (giveUp && !calibrator.isValid()) warnings += "The phone moved during calibration: g-force directions may be off until the forward axis is learned while driving."
            beginRecording(elapsedNs, calibrator)
        } else {
            publishCalibrating(progress, true, "Keep the phone still in its mount")
        }
    }

    private fun beginRecording(endElapsedNs: Long, cal: GravityCalibrator?) {
        val avail = hub.availability()
        t0 = endElapsedNs
        val gravity = cal?.mean
        mount = if (gravity != null) MountMath.phoneToVehicle(gravity) else Mat3.IDENTITY
        yaw = YawEstimator(mount)

        val channels = buildChannels(avail)
        ids = ChannelIds.from(channels)
        val zone = ZoneId.systemDefault()
        val wallStart = ZonedDateTime.ofInstant(Instant.ofEpochMilli(System.currentTimeMillis() - (SystemClock.elapsedRealtimeNanos() - t0) / 1_000_000), zone)
        val meta = SessionMetadata(
            sessionId = UUID.randomUUID().toString(),
            type = config.type,
            startTime = wallStart.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
            timeZone = zone.id,
            t0ElapsedRealtimeNs = t0,
            device = device, app = app,
            track = TrackRef(config.trackName.ifBlank { null }),
            vehicle = VehicleRef(config.vehicleName.ifBlank { null }),
            calibration = Calibration(
                method = if (cal != null) "static-gravity" else "none",
                durationNs = CALIB_NS,
                gravityPhone = gravity?.let { listOf(it.x, it.y, it.z) },
                stillnessStdDev = cal?.stdDev,
                phoneToVehicle = mount.toList(),
                yawSource = "unresolved",
            ),
            clock = ClockInfo(hub.sensorClockOffsetNs),
            channels = channels,
        )
        try {
            if (files.freeBytes() < SessionFiles.START_MIN_BYTES) {
                fail("Not enough free storage to record (need at least 100 MB).", null); return
            }
            val f = files.newFile(wallStart, config.type)
            val s = FileSink(f)
            val w = RrdfWriter.create(s, meta, simulated = hub.isSimulated)
            file = f; sink = s; writer = w
            onFileCreated(f)
            ids.events?.let { w.event(it, -CALIB_NS, EventCode.CALIB_START) }
            phase = Phase.RECORDING
            for (b in buffer) {
                if (b.elapsedNs < t0 - CALIB_NS) continue
                when {
                    b.kind != null -> recordImu(b.kind, b.elapsedNs, b.values!!)
                    b.fix != null -> recordFix(b.elapsedNs, b.fix)
                    b.gnss != null -> ids.gnss?.let { w.append(it, b.elapsedNs - t0, b.gnss) }
                }
            }
            buffer.clear()
            ids.events?.let { w.event(it, 0, EventCode.CALIB_END) }
            w.flush()
            publishLive(force = true)
        } catch (e: Exception) {
            fail("Could not create the recording file: ${e.message}", file?.path)
        }
    }

    private fun buildChannels(a: com.raceride.app.sensors.SensorAvailability): List<ChannelDef> {
        val out = ArrayList<ChannelDef>()
        out += StandardChannels.gpsFix(1, 0.0).copy(nominalRateHz = null)
        out += StandardChannels.gnssStatus(2)
        a.imu[ImuKind.ACCEL]?.let { out += StandardChannels.accel(3, it.rateHz, it.name) }
        a.imu[ImuKind.LINEAR]?.let { out += StandardChannels.accelLinear(4, it.rateHz, it.name) }
        a.imu[ImuKind.GYRO]?.let { out += StandardChannels.gyro(5, it.rateHz, it.name) }
        a.imu[ImuKind.ROTVEC]?.let { out += StandardChannels.rotationVector(6, it.rateHz, it.name) }
        a.imu[ImuKind.MAG]?.let { out += StandardChannels.mag(7, it.rateHz, it.name) }
        a.imu[ImuKind.PRESSURE]?.let { out += StandardChannels.pressure(8, it.rateHz, it.name) }
        if (a.has(ImuKind.LINEAR) || a.has(ImuKind.ACCEL)) out += StandardChannels.vehicleAccel(9, 100.0)
        if (a.has(ImuKind.ROTVEC)) out += StandardChannels.vehicleAttitude(10, a.imu.getValue(ImuKind.ROTVEC).rateHz)
        out += StandardChannels.battery(11)
        out += StandardChannels.events(12)
        return out
    }

    // ============================================================================================
    // recording
    // ============================================================================================

    private fun recordImu(kind: ImuKind, elapsedNs: Long, v: FloatArray) {
        val w = writer ?: return
        val t = elapsedNs - t0
        lastT = maxOf(lastT, t)
        guard {
            when (kind) {
                ImuKind.ACCEL -> {
                    ids.accel?.let { w.append(it, t, v[0].toDouble(), v[1].toDouble(), v[2].toDouble()) }
                    if (t >= 0) {
                        val mag = sqrt(v[0].toDouble() * v[0] + v[1].toDouble() * v[1] + v[2].toDouble() * v[2]) / G
                        lapsJumps.onAccel(t, mag)?.let { j -> onJump(w, j) }
                    }
                    if (ids.linear == null) vehicleAccel(t, mount * Vec3(v[0].toDouble(), v[1].toDouble(), v[2].toDouble()) - Vec3(0.0, 0.0, G), null)
                }
                ImuKind.LINEAR -> {
                    ids.linear?.let { w.append(it, t, v[0].toDouble(), v[1].toDouble(), v[2].toDouble()) }
                    vehicleAccel(t, mount * Vec3(v[0].toDouble(), v[1].toDouble(), v[2].toDouble()), v)
                }
                ImuKind.GYRO -> {
                    ids.gyro?.let { w.append(it, t, v[0].toDouble(), v[1].toDouble(), v[2].toDouble()) }
                    if (t >= 0) yaw?.onGyro(v[0].toDouble(), v[1].toDouble(), v[2].toDouble())
                }
                ImuKind.ROTVEC -> {
                    val x = v[0].toDouble(); val y = v[1].toDouble(); val z = v[2].toDouble()
                    val qw = if (v.size > 3) v[3].toDouble() else sqrt(maxOf(0.0, 1 - x * x - y * y - z * z))
                    val acc = if (v.size > 4) v[4].toDouble() else Double.NaN
                    ids.rotvec?.let { w.append(it, t, doubleArrayOf(x, y, z, qw, acc)) }
                    val att = AttitudeMath.fromRotationVector(x, y, z, qw, mount)
                    ids.attitude?.let { w.append(it, t, doubleArrayOf(att.roll, att.pitch)) }
                    lean = Math.toDegrees(att.roll)
                }
                ImuKind.MAG -> ids.mag?.let { w.append(it, t, v[0].toDouble(), v[1].toDouble(), v[2].toDouble()) }
                ImuKind.PRESSURE -> {
                    ids.pressure?.let { w.append(it, t, v[0].toDouble()) }
                    if (t >= 0) stats.onPressure(v[0].toDouble())
                }
            }
        }
    }

    private fun vehicleAccel(t: Long, a: Vec3, linearPhone: FloatArray?) {
        val w = writer ?: return
        ids.vehAccel?.let { w.append(it, t, a.x, a.y, a.z) }
        if (t < 0) return
        stats.onVehicleAccel(t, a.x, a.y)
        linearPhone?.let { yaw?.onLinearAccel(it[0].toDouble(), it[1].toDouble(), it[2].toDouble()) }
        val dt = if (lastLinNs == 0L) 0.0 else (t - lastLinNs) / 1e9
        lastLinNs = t
        val k = 1 - exp(-dt / 0.15)
        gLong += (a.x / G - gLong) * k; gLat += (a.y / G - gLat) * k
    }

    private fun recordFix(elapsedNs: Long, fix: DoubleArray) {
        val w = writer ?: return
        val t = elapsedNs - t0
        guard { ids.gps?.let { w.append(it, t, fix) } }
        noteFix(elapsedNs, fix)
        if (t >= 0) {
            stats.onGps(t, fix[6], fix[4], fix[2])
            yaw?.onGpsSpeed(t, fix[6].takeUnless { it.isNaN() } ?: 0.0)
            maybeRefineYaw()
            if (!trackMatchTried && !fix[0].isNaN()) matchSavedTrack(fix[0], fix[1])
            for (e in lapsJumps.onFix(t, fix[0], fix[1], fix[6], fix[8])) onTimingEvent(w, e)
        }
        if (gpsLost) {
            gpsLost = false
            ids.events?.let { guard { w.event(it, t, EventCode.GPS_REGAINED) } }
        }
    }

    private fun noteFix(elapsedNs: Long, fix: DoubleArray) {
        if (lastFixElapsed != 0L) {
            val dt = (elapsedNs - lastFixElapsed) / 1e9
            if (dt in 0.01..5.0) gpsIntervalEma = if (gpsIntervalEma == 0.0) dt else gpsIntervalEma * 0.9 + dt * 0.1
        }
        lastFixElapsed = elapsedNs
        hadFix = true
        lastAccuracy = fix[4].takeUnless { it.isNaN() }
    }

    private fun maybeRefineYaw() {
        val y = yaw ?: return
        if (yawResolved || !y.isConfident) return
        mount = y.refined()
        yawResolved = true
        yaw = null
        guard {
            writer!!.patchMetadata(buildJsonObject {
                put("calibration", buildJsonObject {
                    put("phoneToVehicle", JsonArray(mount.toList().map { JsonPrimitive(it) }))
                    put("yawSource", "motion-refined")
                })
            })
        }
    }

    private fun onTick() {
        val nowEl = SystemClock.elapsedRealtimeNanos()
        if (phase == Phase.CALIBRATING) return
        val w = writer ?: return
        val t = nowEl - t0
        guard { w.flushIfDue(t) }
        if (phase != Phase.RECORDING) return
        if (hadFix && !gpsLost && nowEl - lastFixElapsed > GPS_LOST_NS) {
            gpsLost = true
            ids.events?.let { guard { w.event(it, t, EventCode.GPS_LOST) } }
        }
        if (nowEl - lastBatteryNs > 10_000_000_000L) {
            lastBatteryNs = nowEl
            battery()?.let { (pct, temp) -> ids.battery?.let { guard { w.append(it, t, doubleArrayOf(pct, temp)) } } }
        }
        if (nowEl - lastStorageCheckNs > 10_000_000_000L) {
            lastStorageCheckNs = nowEl
            if (files.freeBytes() < SessionFiles.STOP_BELOW_BYTES) {
                ids.events?.let { guard { w.event(it, t, EventCode.LOW_STORAGE) } }
                finishRecording("Storage almost full: recording stopped and saved.")
                return
            }
        }
        publishLive(force = false)
    }

    private fun finishRecording(reason: String?) {
        val w = writer ?: return
        phase = Phase.DONE
        hub.stop()
        handler.removeCallbacks(tick)
        val live = liveTelemetry()
        try {
            w.flush()
            val duration = w.lastTimestampNs ?: lastT
            val summary: SessionSummary = if (resumed) {
                // Before the restart there may be laps and jumps this engine did not see: analyse the whole file.
                FileSource(file!!).use { src ->
                    val f = RrdfReader.read(src)
                    val base = SessionStats.fromFile(f, "RaceRide ${app.version}")
                    SessionAnalysis.of(f, SessionTimeline.from(f), lapsJumps.timing.takeIf { it.startFinish != null } ?: f.metadata.timing)
                        .applyTo(base, type == VehicleType.KARTING)
                }
            } else {
                stats.summary(duration, app = "RaceRide ${app.version}").let { s ->
                    val laps = lapsJumps.allLaps()
                    s.copy(
                        lapCount = laps.size.takeIf { it > 0 }, bestLapNs = laps.minOfOrNull { it.lapNs }, laps = laps,
                        jumpCount = if (type == VehicleType.DIRTBIKE) lapsJumps.jumps.size else null,
                        maxAirNs = lapsJumps.jumps.maxOfOrNull { it.airNs },
                    )
                }
            }
            w.finish(buildJsonObject {
                put("durationNs", duration)
                put("summary", RrdfJson.encodeToJsonElement(SessionSummary.serializer(), summary))
            })
            sink?.close()
            val meta = w.metadata
            if (reason != null) onState(RecordingState.Failed(reason, file!!.path))
            else onState(RecordingState.Finished(
                meta.sessionId, file!!.path,
                // Show the file's final numbers (they cover the whole session, including before a resume).
                live.copy(
                    distanceM = summary.distanceM ?: live.distanceM, maxSpeedMps = summary.maxSpeedMps ?: live.maxSpeedMps,
                    lapCount = summary.lapCount ?: 0, bestLapNs = summary.bestLapNs, jumpCount = summary.jumpCount ?: live.jumpCount,
                ),
                type,
            ))
        } catch (e: Exception) {
            sink?.close()
            onState(RecordingState.Failed("Could not finish the file cleanly (${e.message}). The data recorded so far is kept and will be recovered.", file?.path))
        }
    }

    // ============================================================================================
    // laps, sectors and jumps
    // ============================================================================================

    /** Sets the start/finish line across the track at the current position (the rider stands on it, or rides over it). */
    fun setLineHere() {
        if (phase != Phase.RECORDING) return
        val w = writer ?: return
        val line = lapsJumps.lineHere(if (type == VehicleType.KARTING) 20.0 else 30.0)
        if (line == null) { notify("Need a GPS fix and a direction first: ride a few metres, then try again."); return }
        val timing = Timing(startFinish = line)
        val saved = runCatching { tracks.save(trackName, timing) }.getOrNull()
        saved?.let { trackName = it.name }
        applyTiming(w, timing)
        notify("Start/finish set here${saved?.let { " · saved as ${it.name}" } ?: ""}. Laps count from the next crossing.")
    }

    private fun matchSavedTrack(lat: Double, lon: Double) {
        trackMatchTried = true
        val w = writer ?: return
        val t = runCatching { tracks.nearest(lat, lon) }.getOrNull() ?: return
        if (trackName == null) trackName = t.name
        applyTiming(w, t.timing)
        notify("Using the start/finish line saved for ${t.name}.")
    }

    private fun applyTiming(w: RrdfWriter, timing: Timing) {
        lapsJumps.setTiming(timing)
        trackMatchTried = true
        guard {
            w.patchMetadata(buildJsonObject {
                put("timing", RrdfJson.encodeToJsonElement(Timing.serializer(), timing))
                trackName?.let { n -> if (config.trackName.isBlank()) put("track", buildJsonObject { put("name", n) }) }
            })
        }
        publishLive(force = true)
    }

    private fun onTimingEvent(w: RrdfWriter, e: TimingEvent) {
        val ev = ids.events ?: return
        when (e) {
            is TimingEvent.LapCompleted -> {
                guard { w.event(ev, e.tNs, EventCode.LAP, """{"lap":${e.lap.n},"lapNs":${e.lap.lapNs}}""") }
                publishLive(force = true)
            }
            is TimingEvent.SectorCompleted ->
                guard { w.event(ev, e.tNs, EventCode.SECTOR, """{"lap":${e.lapN},"sector":${e.sector},"ns":${e.splitNs}}""") }
            is TimingEvent.LapStarted -> publishLive(force = true)
        }
    }

    private fun onJump(w: RrdfWriter, j: Jump) {
        ids.events?.let { ev ->
            guard { w.event(ev, j.takeoffNs, EventCode.JUMP, """{"airNs":${j.airNs},"landingG":${"%.2f".format(java.util.Locale.US, j.landingG)},"heightM":${"%.2f".format(java.util.Locale.US, j.heightM)}}""") }
        }
        notify("Jump ${j.n}: ${"%.2f".format(java.util.Locale.US, j.airNs / 1e9)} s in the air")
    }

    private fun notify(message: String) {
        notice = message
        noticeUntilNs = SystemClock.elapsedRealtimeNanos() + 5_000_000_000L
        publishLive(force = true)
    }

    private fun fail(message: String, path: String?) {
        finishEngine()
        onState(RecordingState.Failed(message, path))
    }

    private fun finishEngine() {
        phase = Phase.DONE
        hub.stop()
        handler.removeCallbacks(tick)
        runCatching { sink?.close() }
    }

    /** Any write error (disk full, I/O) stops the recording; the file stays readable up to the last block. */
    private inline fun guard(block: () -> Unit) {
        try { block() } catch (e: Exception) {
            if (phase == Phase.DONE) return
            fail("Recording stopped: could not write to storage (${e.message}). Everything up to this moment is saved.", file?.path)
        }
    }

    private fun now() = SystemClock.elapsedRealtimeNanos() - t0

    // ============================================================================================
    // state publishing
    // ============================================================================================

    private fun publishCalibrating(progress: Float, still: Boolean, message: String) {
        onState(RecordingState.Calibrating(type, progress, still, message))
    }

    private fun publishLive(force: Boolean) {
        val nowEl = SystemClock.elapsedRealtimeNanos()
        if (!force && nowEl - lastLiveNs < 200_000_000L) return
        lastLiveNs = nowEl
        onState(RecordingState.Recording(type, liveTelemetry()))
    }

    private fun liveTelemetry(): LiveTelemetry {
        val nowEl = SystemClock.elapsedRealtimeNanos()
        val fresh = hadFix && nowEl - lastFixElapsed < GPS_LOST_NS
        return LiveTelemetry(
            elapsedNs = maxOf(0L, nowEl - t0),
            speedMps = if (fresh) stats.lastSpeedMps.takeUnless { it.isNaN() } else null,
            maxSpeedMps = stats.maxSpeedMps,
            distanceM = stats.distanceM,
            gpsAccuracyM = if (fresh) lastAccuracy else null,
            gpsRateHz = if (gpsIntervalEma > 0) 1 / gpsIntervalEma else 0.0,
            satellitesUsed = sats,
            hasFix = fresh,
            gLong = gLong, gLat = gLat,
            leanDeg = if (type == VehicleType.DIRTBIKE) lean else null,
            yawResolved = yawResolved,
            bytesWritten = writer?.bytesWritten ?: 0,
            markers = markers,
            resumed = resumed,
            warnings = warnings.toList(),
            hasTiming = lapsJumps.hasTiming,
            trackName = trackName,
            lapCount = lapsJumps.laps.size,
            currentLapNs = lapsJumps.currentLapNs(maxOf(0L, nowEl - t0)),
            lastLapNs = lapsJumps.laps.lastOrNull()?.lapNs,
            bestLapNs = lapsJumps.bestLap?.lapNs,
            lastLapIsBest = lapsJumps.laps.isNotEmpty() && lapsJumps.laps.last() == lapsJumps.bestLap,
            deltaNs = lapsJumps.deltaNs,
            jumpCount = lapsJumps.jumps.size,
            lastJumpAirNs = lapsJumps.jumps.lastOrNull()?.airNs,
            notice = notice.takeIf { nowEl < noticeUntilNs },
        )
    }

    private class ChannelIds(
        val gps: Int? = null, val gnss: Int? = null, val accel: Int? = null, val linear: Int? = null,
        val gyro: Int? = null, val rotvec: Int? = null, val mag: Int? = null, val pressure: Int? = null,
        val vehAccel: Int? = null, val attitude: Int? = null, val battery: Int? = null, val events: Int? = null,
    ) {
        companion object {
            fun from(defs: List<ChannelDef>): ChannelIds {
                fun id(n: String) = defs.firstOrNull { it.name == n }?.id
                return ChannelIds(
                    id(StandardChannels.GPS_FIX), id(StandardChannels.GNSS_STATUS), id(StandardChannels.IMU_ACCEL),
                    id(StandardChannels.IMU_ACCEL_LINEAR), id(StandardChannels.IMU_GYRO), id(StandardChannels.IMU_ROTVEC),
                    id(StandardChannels.IMU_MAG), id(StandardChannels.ENV_PRESSURE), id(StandardChannels.VEH_ACCEL),
                    id(StandardChannels.VEH_ATTITUDE), id(StandardChannels.SYS_BATTERY), id(StandardChannels.EVENTS),
                )
            }
        }
    }

    companion object {
        const val CALIB_NS = 3_000_000_000L
        const val CALIB_GIVE_UP_NS = 20_000_000_000L
        const val GPS_LOST_NS = 3_000_000_000L
        const val G = 9.80665
    }
}
