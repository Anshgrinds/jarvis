package com.agydroid.app.wakeword

import android.app.ActivityOptions
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.agydroid.app.AgyDroidApplication
import com.agydroid.app.MainActivity
import com.agydroid.app.R
import com.agydroid.app.ui.screens.JarvisAssistActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicBoolean

class JarvisWakeWordService : Service() {

    private var detector: WakeWordDetector? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopDetector()
                isTriggering.set(false)
                _isListening.value = false
                _telemetry.value = WakeWordTelemetry(engineStatus = "Stopped")
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PAUSE_DETECTION -> {
                detector?.pause()
                _isPaused.value = true
                return START_STICKY
            }
            ACTION_RESUME_DETECTION -> {
                isTriggering.set(false)
                detector?.resume()
                _isPaused.value = false
                return START_STICKY
            }
            ACTION_UPDATE_THRESHOLD -> {
                val threshold = intent.getFloatExtra(EXTRA_THRESHOLD, 0.55f)
                detector?.updateThreshold(threshold)
                return START_STICKY
            }
            ACTION_TEST_TRIGGER -> {
                startForegroundWithNotification()
                onWakeWordTriggered(1.0f, isManualTest = true)
            }
            else -> {
                startForegroundWithNotification()
                startDetector()
            }
        }
        return START_STICKY
    }

    private fun startForegroundWithNotification() {
        val openAppIntent = PendingIntent.getActivity(
            this,
            100,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopPending = PendingIntent.getService(
            this,
            101,
            Intent(this, JarvisWakeWordService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Jarvis Always-Listening")
            .setContentText("Jarvis is listening for 'Hey Jarvis'...")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setContentIntent(openAppIntent)
            .addAction(0, "Pause", stopPending)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIF_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun startDetector() {
        if (detector != null) {
            detector?.resume()
            _isListening.value = true
            _isPaused.value = false
            return
        }

        val app = application as AgyDroidApplication
        val cfg = app.container.configStore.config.value

        detector = WakeWordDetectorFactory.create(this, cfg.wakeWordEngine).also { engine ->
            engine.start(
                threshold = cfg.wakeWordSensitivity,
                onTelemetry = { t -> _telemetry.value = t },
                onWakeWordDetected = { score -> onWakeWordTriggered(score, isManualTest = false) }
            )
        }
        _isListening.value = true
        _isPaused.value = false
    }

    private fun onWakeWordTriggered(score: Float, isManualTest: Boolean) {
        val now = System.currentTimeMillis()
        if (!isManualTest && now - _lastTriggeredAtMs.value < 2_500L) {
            detector?.resume()
            return
        }
        if (!isTriggering.compareAndSet(false, true)) {
            return
        }

        // 5-second safety timeout so a failed launch never permanently locks out future triggers
        mainHandler.postDelayed({
            if (isTriggering.compareAndSet(true, false)) {
                detector?.resume()
                _isPaused.value = false
            }
        }, 5_000L)

        _isPaused.value = true
        _lastTriggeredAtMs.value = now
        _telemetry.value = _telemetry.value.copy(
            detectionScore = score,
            engineStatus = "TRIGGERED! Launching Jarvis..."
        )

        // Subtle confirmation chime after AudioRecord is released
        runCatching {
            ToneGenerator(AudioManager.STREAM_NOTIFICATION, 75)
                .startTone(ToneGenerator.TONE_PROP_BEEP2, 160)
        }

        // Wake screen if locked or off
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        @Suppress("DEPRECATION")
        val wl = pm.newWakeLock(
            PowerManager.FULL_WAKE_LOCK or
                PowerManager.ACQUIRE_CAUSES_WAKEUP or
                PowerManager.ON_AFTER_RELEASE,
            "Jarvis::WakeAssistLock"
        )
        wl.acquire(10_000L)

        val timeStr = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"))
        val canOverlay = Settings.canDrawOverlays(this)

        val assistIntent = Intent(this, JarvisAssistActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }

        val optionsBundle: Bundle? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ActivityOptions.makeBasic().apply {
                pendingIntentCreatorBackgroundActivityStartMode =
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
            }.toBundle()
        } else {
            null
        }

        // High-priority full-screen intent notification fallback for Android 14 / Infinix XOS
        postFullScreenWakeNotification(assistIntent, optionsBundle)

        mainHandler.post {
            try {
                if (canOverlay) {
                    if (optionsBundle != null) {
                        startActivity(assistIntent, optionsBundle)
                    } else {
                        startActivity(assistIntent)
                    }
                    _lastTriggerStatus.value = "$timeStr -> Launched OK (Overlay + BalOptIn)"
                } else {
                    val pending = PendingIntent.getActivity(
                        this,
                        5003,
                        assistIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                        optionsBundle
                    )
                    if (optionsBundle != null) {
                        pending.send(this, 0, null, null, null, null, optionsBundle)
                    } else {
                        pending.send()
                    }
                    _lastTriggerStatus.value = "$timeStr -> Launched OK (PendingIntent + FSI)"
                }
            } catch (e: Exception) {
                val traceSummary = e.stackTraceToString().lineSequence().take(2).joinToString(" | ")
                _lastTriggerStatus.value = "$timeStr -> Exception: $traceSummary"
            }
        }
    }

    private fun postFullScreenWakeNotification(assistIntent: Intent, optionsBundle: Bundle?) {
        try {
            val fullScreenPending = PendingIntent.getActivity(
                this,
                5002,
                assistIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                optionsBundle
            )

            val notif = NotificationCompat.Builder(this, WAKE_ALERT_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("Jarvis Activated")
                .setContentText("Listening for your voice command...")
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setAutoCancel(true)
                .setFullScreenIntent(fullScreenPending, true)
                .setContentIntent(fullScreenPending)
                .build()

            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(WAKE_ALERT_NOTIF_ID, notif)
        } catch (e: Exception) {
            _lastTriggerStatus.value = "FSI Exception: ${e.message}"
        }
    }

    private fun stopDetector() {
        detector?.stop()
        detector = null
    }

    private fun createNotificationChannels() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.wakeword_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.wakeword_channel_desc)
            setSound(null, null)
        }

        val wakeAlertChannel = NotificationChannel(
            WAKE_ALERT_CHANNEL_ID,
            "Jarvis Wake Alert",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Full-screen lock-screen wake alert when 'Hey Jarvis' is detected"
            setSound(null, null)
        }

        nm.createNotificationChannels(listOf(channel, wakeAlertChannel))
    }

    override fun onDestroy() {
        stopDetector()
        isTriggering.set(false)
        _isListening.value = false
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "jarvis_wake_word"
        private const val WAKE_ALERT_CHANNEL_ID = "jarvis_wake_alert"
        private const val NOTIF_ID = 5001
        const val WAKE_ALERT_NOTIF_ID = 5002

        const val ACTION_START = "com.agydroid.app.WAKEWORD_START"
        const val ACTION_STOP = "com.agydroid.app.WAKEWORD_STOP"
        const val ACTION_PAUSE_DETECTION = "com.agydroid.app.WAKEWORD_PAUSE"
        const val ACTION_RESUME_DETECTION = "com.agydroid.app.WAKEWORD_RESUME"
        const val ACTION_UPDATE_THRESHOLD = "com.agydroid.app.WAKEWORD_THRESHOLD"
        const val ACTION_TEST_TRIGGER = "com.agydroid.app.WAKEWORD_TEST_TRIGGER"
        const val EXTRA_THRESHOLD = "extra_threshold"

        val isTriggering = AtomicBoolean(false)

        private val _isListening = MutableStateFlow(false)
        val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

        private val _isPaused = MutableStateFlow(false)
        val isPaused: StateFlow<Boolean> = _isPaused.asStateFlow()

        private val _telemetry = MutableStateFlow(WakeWordTelemetry())
        val telemetry: StateFlow<WakeWordTelemetry> = _telemetry.asStateFlow()

        private val _lastTriggeredAtMs = MutableStateFlow(0L)
        val lastTriggeredAtMs: StateFlow<Long> = _lastTriggeredAtMs.asStateFlow()

        private val _lastTriggerStatus = MutableStateFlow("No triggers yet")
        val lastTriggerStatus: StateFlow<String> = _lastTriggerStatus.asStateFlow()

        fun recordDiagnostic(status: String) {
            _lastTriggerStatus.value = status
        }

        fun start(context: Context) {
            val intent = Intent(context, JarvisWakeWordService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun testTriggerNow(context: Context) {
            val intent = Intent(context, JarvisWakeWordService::class.java).apply {
                action = ACTION_TEST_TRIGGER
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, JarvisWakeWordService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }

        fun updateThreshold(context: Context, threshold: Float) {
            if (!_isListening.value) return
            context.startService(
                Intent(context, JarvisWakeWordService::class.java).apply {
                    action = ACTION_UPDATE_THRESHOLD
                    putExtra(EXTRA_THRESHOLD, threshold)
                }
            )
        }

        fun pauseDetection(context: Context) {
            if (!_isListening.value) return
            context.startService(
                Intent(context, JarvisWakeWordService::class.java).apply {
                    action = ACTION_PAUSE_DETECTION
                }
            )
        }

        fun resumeDetection(context: Context) {
            isTriggering.set(false)
            if (!_isListening.value) return
            context.startService(
                Intent(context, JarvisWakeWordService::class.java).apply {
                    action = ACTION_RESUME_DETECTION
                }
            )
        }
    }
}
