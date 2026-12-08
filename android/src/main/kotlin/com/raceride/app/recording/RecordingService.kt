package com.raceride.app.recording

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.os.Process
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.raceride.app.BuildConfig
import com.raceride.app.MainActivity
import com.raceride.app.R
import com.raceride.app.data.prefs.AppPrefs
import com.raceride.app.data.repo.SessionRepository
import com.raceride.app.data.storage.SessionFiles
import com.raceride.app.domain.RecordingConfig
import com.raceride.app.domain.RecordingState
import com.raceride.app.sensors.AndroidSensorHub
import com.raceride.app.data.storage.SimulatorImporter
import com.raceride.app.sensors.ReplaySensorHub
import com.raceride.app.sensors.SensorHub
import com.raceride.app.ui.format.Fmt
import com.raceride.shared.format.AppInfo
import com.raceride.shared.format.DeviceInfo
import com.raceride.shared.format.RrdfReader
import com.raceride.shared.io.ByteArraySource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import org.koin.android.ext.android.inject
import java.io.File

/**
 * Foreground service (type "location") that owns a recording. Sensors, GPS and the file writer all
 * run on one background thread with a partial wake lock, so recording continues with the screen off.
 * START_STICKY: if the system kills the process, Android restarts the service and it resumes the same file.
 */
class RecordingService : Service() {
    private val controller: RecordingController by inject()
    private val prefs: AppPrefs by inject()
    private val files: SessionFiles by inject()
    private val repository: SessionRepository by inject()
    private val tracks: com.raceride.app.data.tracks.TrackStore by inject()

    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var engine: RecordingEngine? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastNotificationMs = 0L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                if (engine != null) return START_STICKY
                val config = intent.getStringExtra(EXTRA_CONFIG)?.let { Json.decodeFromString(RecordingConfig.serializer(), it) }
                    ?: return stopNow()
                if (!goForeground()) return stopNow()
                launchEngine(config, resumeFile = null)
            }
            ACTION_STOP -> handler?.post { engine?.stop() } ?: run { controller.update(RecordingState.Idle); stopNow() }
            ACTION_MARKER -> handler?.post { engine?.marker() }
            ACTION_SET_LINE -> handler?.post { engine?.setLineHere() }
            else -> { // restarted by the system after the process was killed
                if (engine != null) return START_STICKY
                val active = prefs.activeRecording() ?: return stopNow()
                if (!goForeground()) return stopNow()
                launchEngine(active.second, resumeFile = File(active.first))
            }
        }
        return START_STICKY
    }

    private fun goForeground(): Boolean = try {
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, buildNotification("Starting…", null),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0,
        )
        true
    } catch (e: Exception) {
        // Android 14+: no location permission, or started from the background.
        controller.update(RecordingState.Failed("Cannot start recording: location permission is missing (${e.message}).", null))
        false
    }

    private fun launchEngine(config: RecordingConfig, resumeFile: File?) {
        val t = HandlerThread("rrdf-recorder", Process.THREAD_PRIORITY_FOREGROUND).also { it.start() }
        val h = Handler(t.looper)
        thread = t; handler = h
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "raceride:recording")
            .apply { acquire(6 * 60 * 60 * 1000L) }

        h.post {
            val hub = createHub(config)
            val e = RecordingEngine(
                handler = h, hub = hub, files = files, config = config,
                app = AppInfo("RaceRide", BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
                device = DeviceInfo(Build.MANUFACTURER, Build.MODEL, Build.VERSION.SDK_INT),
                battery = ::readBattery,
                tracks = tracks,
                onFileCreated = { f -> prefs.setActiveRecording(f.path, config) },
                onState = ::onEngineState,
            )
            engine = e
            if (resumeFile == null) e.start()
            else if (!e.resume(resumeFile)) {
                // Cannot continue (e.g. the phone rebooted): close the old file properly instead.
                prefs.clearActiveRecording()
                scope.launch { repository.finalizeOrphans(isRecording = false) }
                onEngineState(RecordingState.Idle)
            }
        }
    }

    private fun createHub(config: RecordingConfig): SensorHub {
        val asset = config.simulatorAsset
        if (BuildConfig.DEBUG && asset != null) {
            val bytes = if (asset.startsWith(SimulatorImporter.FILE_PREFIX)) java.io.File(asset.removePrefix(SimulatorImporter.FILE_PREFIX)).readBytes()
            else assets.open(asset).use { it.readBytes() }
            return ReplaySensorHub(RrdfReader.read(ByteArraySource(bytes)), SimulatorImporter.label(asset))
        }
        return AndroidSensorHub(this)
    }

    private fun onEngineState(s: RecordingState) {
        controller.update(s)
        when (s) {
            is RecordingState.Recording -> {
                val now = System.currentTimeMillis()
                if (now - lastNotificationMs > 1000) {
                    lastNotificationMs = now
                    val speed = s.live.speedMps?.let { Fmt.speed(it) } ?: "no GPS"
                    notify(buildNotification("${Fmt.duration(s.live.elapsedNs)} · $speed", s.type.label))
                }
            }
            is RecordingState.Calibrating -> Unit
            is RecordingState.Finished, is RecordingState.Failed, RecordingState.Idle -> {
                prefs.clearActiveRecording()
                scope.launch { runCatching { repository.refresh() } }
                handler?.post { shutdown() }
            }
            RecordingState.Stopping -> Unit
        }
    }

    private fun shutdown() {
        engine = null
        wakeLock?.takeIf { it.isHeld }?.release()
        thread?.quitSafely()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun stopNow(): Int {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        wakeLock?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    private fun readBattery(): Pair<Double, Double>? {
        val i = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val temp = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        if (level < 0) return null
        return level * 100.0 / scale to if (temp == Int.MIN_VALUE) Double.NaN else temp / 10.0
    }

    private fun buildNotification(text: String, title: String?): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val marker = PendingIntent.getService(this, 1, actionIntent(this, ACTION_MARKER), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_record)
            .setContentTitle(if (title != null) "Recording $title" else "RaceRide")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(open)
            .addAction(0, "Marker", marker)
            .build()
    }

    private fun notify(n: Notification) = getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, n)

    companion object {
        const val ACTION_START = "com.raceride.action.START"
        const val ACTION_STOP = "com.raceride.action.STOP"
        const val ACTION_MARKER = "com.raceride.action.MARKER"
        const val ACTION_SET_LINE = "com.raceride.action.SET_LINE"
        private const val EXTRA_CONFIG = "config"
        const val CHANNEL_ID = "recording"
        private const val NOTIFICATION_ID = 42

        fun startIntent(context: Context, config: RecordingConfig) = Intent(context, RecordingService::class.java)
            .setAction(ACTION_START)
            .putExtra(EXTRA_CONFIG, Json.encodeToString(RecordingConfig.serializer(), config))

        fun actionIntent(context: Context, action: String) = Intent(context, RecordingService::class.java).setAction(action)

        fun createChannel(context: Context) {
            val ch = NotificationChannel(CHANNEL_ID, "Recording", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while a session is being recorded"
                setShowBadge(false)
            }
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }
}
