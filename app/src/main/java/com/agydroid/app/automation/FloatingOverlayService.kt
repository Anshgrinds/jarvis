package com.agydroid.app.automation

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.agydroid.app.R

class FloatingOverlayService : Service() {

    private var windowManager: WindowManager? = null
    private var pillView: LinearLayout? = null
    private var statusTextView: TextView? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Jarvis Automation Active")
            .setContentText("Running step-by-step workflow")
            .setOngoing(true)
            .build()
        startForeground(NOTIF_ID, notif)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_SHOW_STATUS -> {
                val status = intent.getStringExtra(EXTRA_STATUS_TEXT) ?: "Running..."
                ensureOverlayAttached()
                statusTextView?.text = status
            }
            ACTION_HIDE -> {
                removeOverlay()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun ensureOverlayAttached() {
        if (pillView != null || !Settings.canDrawOverlays(this)) return

        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        windowManager = wm

        val density = resources.displayMetrics.density
        val bg = GradientDrawable().apply {
            setColor(Color.parseColor("#EE0B1018"))
            cornerRadius = 24f * density
            setStroke((1.5f * density).toInt(), Color.parseColor("#048CD2"))
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = bg
            setPadding(
                (14 * density).toInt(),
                (8 * density).toInt(),
                (10 * density).toInt(),
                (8 * density).toInt()
            )
        }

        val tv = TextView(this).apply {
            text = "Jarvis Running..."
            setTextColor(Color.parseColor("#F1F5F9"))
            textSize = 13f
            setPadding(0, 0, (12 * density).toInt(), 0)
        }
        statusTextView = tv

        val stopBg = GradientDrawable().apply {
            setColor(Color.parseColor("#EF4444"))
            cornerRadius = 16f * density
        }
        val stopBtn = Button(this).apply {
            text = "STOP"
            setTextColor(Color.WHITE)
            textSize = 11f
            background = stopBg
            minHeight = 0
            minimumHeight = 0
            setPadding((12 * density).toInt(), (4 * density).toInt(), (12 * density).toInt(), (4 * density).toInt())
            setOnClickListener {
                onEmergencyStop?.invoke()
                removeOverlay()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }

        container.addView(tv)
        container.addView(stopBtn)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (42 * density).toInt()
        }

        runCatching {
            wm.addView(container, params)
            pillView = container
        }
    }

    private fun removeOverlay() {
        pillView?.let { view ->
            runCatching { windowManager?.removeView(view) }
        }
        pillView = null
        statusTextView = null
    }

    private fun createChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.overlay_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.overlay_channel_desc)
        }
        nm.createNotificationChannel(channel)
    }

    override fun onDestroy() {
        removeOverlay()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "agydroid_overlay"
        private const val NOTIF_ID = 4001

        const val ACTION_SHOW_STATUS = "com.agydroid.app.OVERLAY_SHOW"
        const val ACTION_HIDE = "com.agydroid.app.OVERLAY_HIDE"
        const val EXTRA_STATUS_TEXT = "extra_status_text"

        var onEmergencyStop: (() -> Unit)? = null
    }
}
