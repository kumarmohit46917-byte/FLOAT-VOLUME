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
import android.graphics.Color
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
import android.widget.FrameLayout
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
    private var panelBackdrop: FrameLayout? = null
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
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, notif)
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Service error: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
            stopSelf()
            return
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

        // Use a full-screen translucent backdrop container so:
        // 1) Tapping outside the panel ALWAYS closes it reliably on ALL Android ROMs.
        // 2) SeekBars & buttons inside the panel receive 100% standard touch events.
        val backdrop = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#33000000"))
            isClickable = true
            isFocusable = true
            setOnClickListener { closePanel() }
        }

        val card = LayoutInflater.from(this).inflate(R.layout.overlay_panel, backdrop, false)
        // Consume taps on the card itself so clicking empty space inside card doesn't close panel
        card.isClickable = true
        val cardLp = FrameLayout.LayoutParams(
            dpToPx(286),
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        )
        backdrop.addView(card, cardLp)
        panelBackdrop = backdrop

        val panelParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )

        val btnClose = card.findViewById<TextView>(R.id.btnClosePanel)
        val btnNormal = card.findViewById<TextView>(R.id.btnModeNormal)
        val btnVibrate = card.findViewById<TextView>(R.id.btnModeVibrate)
        val btnSilent = card.findViewById<TextView>(R.id.btnModeSilent)

        val seekMedia = card.findViewById<SeekBar>(R.id.seekMedia)
        val txtMediaPct = card.findViewById<TextView>(R.id.txtMediaPct)
        val btnMediaMinus = card.findViewById<TextView>(R.id.btnMediaMinus)
        val btnMediaPlus = card.findViewById<TextView>(R.id.btnMediaPlus)

        val seekRing = card.findViewById<SeekBar>(R.id.seekRing)
        val txtRingPct = card.findViewById<TextView>(R.id.txtRingPct)

        val seekAlarm = card.findViewById<SeekBar>(R.id.seekAlarm)
        val txtAlarmPct = card.findViewById<TextView>(R.id.txtAlarmPct)

        fun refreshModeButtons() {
            val mode = try { audioManager.ringerMode } catch (_: Exception) { AudioManager.RINGER_MODE_NORMAL }
            btnNormal.setBackgroundResource(if (mode == AudioManager.RINGER_MODE_NORMAL) R.drawable.bg_mode_btn_active else R.drawable.bg_mode_btn)
            btnVibrate.setBackgroundResource(if (mode == AudioManager.RINGER_MODE_VIBRATE) R.drawable.bg_mode_btn_active else R.drawable.bg_mode_btn)
            btnSilent.setBackgroundResource(if (mode == AudioManager.RINGER_MODE_SILENT) R.drawable.bg_mode_btn_active else R.drawable.bg_mode_btn)
        }

        fun readAndShow(stream: Int, seek: SeekBar, label: TextView) {
            val max = audioManager.getStreamMaxVolume(stream).coerceAtLeast(1)
            val actual = audioManager.getStreamVolume(stream).coerceIn(0, max)
            seek.max = max
            seek.progress = actual
            label.text = "${(actual * 100) / max}%"
        }

        fun setVolumeSafely(stream: Int, value: Int, showUi: Boolean, seek: SeekBar, label: TextView) {
            val flags = if (showUi) AudioManager.FLAG_SHOW_UI else 0
            try {
                audioManager.setStreamVolume(stream, value, flags)
            } catch (_: SecurityException) {
                Toast.makeText(this, "Silent/DND Permission दें", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this, "Volume error: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
            }
            // Always read back REAL hardware volume so percentage never lies
            readAndShow(stream, seek, label)
            if (stream == AudioManager.STREAM_RING) refreshModeButtons()
        }

        fun bindStream(stream: Int, seek: SeekBar, label: TextView) {
            readAndShow(stream, seek, label)
            seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        setVolumeSafely(stream, progress, false, seek, label)
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    sb?.let { setVolumeSafely(stream, it.progress, true, seek, label) }
                }
            })
        }

        bindStream(AudioManager.STREAM_MUSIC, seekMedia, txtMediaPct)
        bindStream(AudioManager.STREAM_RING, seekRing, txtRingPct)
        bindStream(AudioManager.STREAM_ALARM, seekAlarm, txtAlarmPct)
        refreshModeButtons()

        btnMediaMinus.setOnClickListener {
            try {
                audioManager.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    AudioManager.ADJUST_LOWER,
                    AudioManager.FLAG_SHOW_UI
                )
            } catch (_: Exception) { }
            readAndShow(AudioManager.STREAM_MUSIC, seekMedia, txtMediaPct)
        }

        btnMediaPlus.setOnClickListener {
            try {
                audioManager.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    AudioManager.ADJUST_RAISE,
                    AudioManager.FLAG_SHOW_UI
                )
            } catch (_: Exception) { }
            readAndShow(AudioManager.STREAM_MUSIC, seekMedia, txtMediaPct)
        }

        btnNormal.setOnClickListener {
            try {
                audioManager.ringerMode = AudioManager.RINGER_MODE_NORMAL
                refreshModeButtons()
                readAndShow(AudioManager.STREAM_RING, seekRing, txtRingPct)
                Toast.makeText(this, "Sound मोड चालू", Toast.LENGTH_SHORT).show()
            } catch (_: SecurityException) {
                openDndSettings()
            }
        }

        btnVibrate.setOnClickListener {
            try {
                audioManager.ringerMode = AudioManager.RINGER_MODE_VIBRATE
                refreshModeButtons()
                Toast.makeText(this, "Vibrate मोड चालू", Toast.LENGTH_SHORT).show()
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
                Toast.makeText(this, "Silent मोड चालू", Toast.LENGTH_SHORT).show()
            } catch (_: SecurityException) {
                openDndSettings()
            }
        }

        btnClose.setOnClickListener { closePanel() }

        try {
            windowManager.addView(backdrop, panelParams)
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
        panelBackdrop?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) { }
        }
        panelBackdrop = null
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
