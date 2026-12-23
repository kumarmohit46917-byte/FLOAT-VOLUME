package com.floatvolume.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import kotlin.math.abs

class FloatingVolumeService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var audioManager: AudioManager
    private lateinit var notificationManager: NotificationManager

    private var bubbleView: View? = null
    private var panelView: View? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var isPanelOpen = false

    companion object {
        const val CHANNEL_ID = "float_volume_channel"
        const val NOTIF_ID = 101
        const val ACTION_REFRESH_STYLE = "com.floatvolume.app.REFRESH_STYLE"

        @Volatile
        var isRunning: Boolean = false
            private set
    }

    private fun overlayWindowType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        createNotificationChannel()
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notif)
        }

        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }

        isRunning = true
        setupBubble()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_REFRESH_STYLE) {
            applyBubbleStyle()
        }
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Re-clamp bubble inside screen bounds after portrait/landscape rotation
        val view = bubbleView ?: return
        val params = bubbleParams ?: return
        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels
        params.x = params.x.coerceIn(dpToPx(4), (screenW - params.width - dpToPx(4)).coerceAtLeast(0))
        params.y = params.y.coerceIn(dpToPx(24), (screenH - params.height - dpToPx(24)).coerceAtLeast(dpToPx(24)))
        safeUpdateLayout(view, params)
    }

    private fun dpToPx(dp: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp.toFloat(),
            resources.displayMetrics
        ).toInt()

    private fun setupBubble() {
        val view = LayoutInflater.from(this).inflate(R.layout.overlay_bubble, null)
        bubbleView = view

        val sizePx = dpToPx(Prefs.getBubbleSizeDp(this))
        val screenWidth = resources.displayMetrics.widthPixels
        val screenHeight = resources.displayMetrics.heightPixels

        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (screenWidth - sizePx - dpToPx(6)).coerceAtLeast(0)
            y = (screenHeight / 3).coerceAtLeast(dpToPx(40))
        }
        bubbleParams = params

        view.alpha = Prefs.getOpacity(this)

        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false

        view.setOnTouchListener { _, event ->
            val currentParams = bubbleParams ?: return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = currentParams.x
                    initialY = currentParams.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) moved = true

                    val maxX = (resources.displayMetrics.widthPixels - currentParams.width).coerceAtLeast(0)
                    val maxY = (resources.displayMetrics.heightPixels - currentParams.height - dpToPx(24)).coerceAtLeast(dpToPx(24))
                    currentParams.x = (initialX + dx).coerceIn(0, maxX)
                    currentParams.y = (initialY + dy).coerceIn(dpToPx(24), maxY)
                    safeUpdateLayout(view, currentParams)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        togglePanel()
                    } else {
                        val mid = resources.displayMetrics.widthPixels / 2
                        currentParams.x = if (currentParams.x + currentParams.width / 2 < mid) {
                            dpToPx(4)
                        } else {
                            (resources.displayMetrics.widthPixels - currentParams.width - dpToPx(4)).coerceAtLeast(0)
                        }
                        safeUpdateLayout(view, currentParams)
                    }
                    true
                }
                else -> false
            }
        }

        try {
            windowManager.addView(view, params)
        } catch (e: Exception) {
            Toast.makeText(this, "Overlay error: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
            stopSelf()
        }
    }

    private fun applyBubbleStyle() {
        val view = bubbleView ?: return
        val params = bubbleParams ?: return
        val sizePx = dpToPx(Prefs.getBubbleSizeDp(this))
        params.width = sizePx
        params.height = sizePx
        view.alpha = Prefs.getOpacity(this)
        safeUpdateLayout(view, params)
    }

    private fun togglePanel() {
        if (isPanelOpen) closePanel() else openPanel()
    }

    private fun openPanel() {
        if (isPanelOpen) return
        val view = LayoutInflater.from(this).inflate(R.layout.overlay_panel, null)
        panelView = view

        val panelParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }

        val btnClose = view.findViewById<TextView>(R.id.btnClosePanel)
        val btnNormal = view.findViewById<TextView>(R.id.btnModeNormal)
        val btnVibrate = view.findViewById<TextView>(R.id.btnModeVibrate)
        val btnSilent = view.findViewById<TextView>(R.id.btnModeSilent)

        val seekMedia = view.findViewById<SeekBar>(R.id.seekMedia)
        val txtMediaPct = view.findViewById<TextView>(R.id.txtMediaPct)
        val btnMediaMinus = view.findViewById<TextView>(R.id.btnMediaMinus)
        val btnMediaPlus = view.findViewById<TextView>(R.id.btnMediaPlus)

        val seekRing = view.findViewById<SeekBar>(R.id.seekRing)
        val txtRingPct = view.findViewById<TextView>(R.id.txtRingPct)

        val seekAlarm = view.findViewById<SeekBar>(R.id.seekAlarm)
        val txtAlarmPct = view.findViewById<TextView>(R.id.txtAlarmPct)

        fun refreshModeButtons() {
            val mode = audioManager.ringerMode
            btnNormal.setBackgroundResource(if (mode == AudioManager.RINGER_MODE_NORMAL) R.drawable.bg_mode_btn_active else R.drawable.bg_mode_btn)
            btnVibrate.setBackgroundResource(if (mode == AudioManager.RINGER_MODE_VIBRATE) R.drawable.bg_mode_btn_active else R.drawable.bg_mode_btn)
            btnSilent.setBackgroundResource(if (mode == AudioManager.RINGER_MODE_SILENT) R.drawable.bg_mode_btn_active else R.drawable.bg_mode_btn)
        }

        fun safeSetVolume(stream: Int, value: Int): Boolean {
            return try {
                audioManager.setStreamVolume(stream, value, 0)
                true
            } catch (_: SecurityException) {
                Toast.makeText(this, "पहले DND Permission दें", Toast.LENGTH_SHORT).show()
                false
            }
        }

        fun bindStream(stream: Int, seek: SeekBar, label: TextView) {
            val max = audioManager.getStreamMaxVolume(stream).coerceAtLeast(1)
            val cur = audioManager.getStreamVolume(stream).coerceIn(0, max)
            seek.max = max
            seek.progress = cur
            label.text = "${(cur * 100) / max}%"
            seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        if (safeSetVolume(stream, progress)) {
                            label.text = "${(progress * 100) / max}%"
                            if (stream == AudioManager.STREAM_RING) refreshModeButtons()
                        }
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: SeekBar?) = Unit
            })
        }

        bindStream(AudioManager.STREAM_MUSIC, seekMedia, txtMediaPct)
        bindStream(AudioManager.STREAM_RING, seekRing, txtRingPct)
        bindStream(AudioManager.STREAM_ALARM, seekAlarm, txtAlarmPct)
        refreshModeButtons()

        btnMediaMinus.setOnClickListener {
            val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val next = (audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) - 1).coerceAtLeast(0)
            if (safeSetVolume(AudioManager.STREAM_MUSIC, next)) {
                seekMedia.progress = next
                txtMediaPct.text = "${(next * 100) / max}%"
            }
        }

        btnMediaPlus.setOnClickListener {
            val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val next = (audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) + 1).coerceAtMost(max)
            if (safeSetVolume(AudioManager.STREAM_MUSIC, next)) {
                seekMedia.progress = next
                txtMediaPct.text = "${(next * 100) / max}%"
            }
        }

        btnNormal.setOnClickListener {
            try {
                audioManager.ringerMode = AudioManager.RINGER_MODE_NORMAL
                refreshModeButtons()
                val ringMax = audioManager.getStreamMaxVolume(AudioManager.STREAM_RING).coerceAtLeast(1)
                val ringCur = audioManager.getStreamVolume(AudioManager.STREAM_RING).coerceIn(0, ringMax)
                seekRing.progress = ringCur
                txtRingPct.text = "${(ringCur * 100) / ringMax}%"
            } catch (_: SecurityException) {
                openDndSettings()
            }
        }

        btnVibrate.setOnClickListener {
            try {
                audioManager.ringerMode = AudioManager.RINGER_MODE_VIBRATE
                refreshModeButtons()
            } catch (_: SecurityException) {
                openDndSettings()
            }
        }

        btnSilent.setOnClickListener {
            if (!notificationManager.isNotificationPolicyAccessGranted) {
                Toast.makeText(this, "Silent मोड के लिए पहले DND Permission दें", Toast.LENGTH_LONG).show()
                openDndSettings()
                return@setOnClickListener
            }
            try {
                audioManager.ringerMode = AudioManager.RINGER_MODE_SILENT
                refreshModeButtons()
            } catch (_: SecurityException) {
                openDndSettings()
            }
        }

        btnClose.setOnClickListener { closePanel() }

        view.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_OUTSIDE) {
                closePanel()
                true
            } else false
        }

        try {
            windowManager.addView(view, panelParams)
            isPanelOpen = true
        } catch (e: Exception) {
            Toast.makeText(this, "Panel error: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openDndSettings() {
        closePanel()
        val intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            startActivity(intent)
        } catch (_: Exception) { }
    }

    private fun closePanel() {
        panelView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) { }
        }
        panelView = null
        isPanelOpen = false
    }

    private fun safeUpdateLayout(view: View, params: WindowManager.LayoutParams) {
        try {
            windowManager.updateViewLayout(view, params)
        } catch (_: Exception) { }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Floating Volume Button",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps the small floating sound button active"
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_vol_bubble)
            .setContentTitle("FloatVolume चालू है")
            .setContentText("आवाज़ कंट्रोल करने के लिए स्क्रीन वाले छोटे आइकन पर टैप करें")
            .setContentIntent(openApp)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    override fun onDestroy() {
        isRunning = false
        closePanel()
        bubbleView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) { }
        }
        bubbleView = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
