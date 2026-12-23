package com.floatvolume.app

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var txtOverlayStatus: TextView
    private lateinit var txtDndStatus: TextView
    private lateinit var btnGrantOverlay: Button
    private lateinit var btnGrantDnd: Button
    private lateinit var txtOpacityLabel: TextView

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { startFloatingService() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        txtOverlayStatus = findViewById(R.id.txtOverlayStatus)
        txtDndStatus = findViewById(R.id.txtDndStatus)
        btnGrantOverlay = findViewById(R.id.btnGrantOverlay)
        btnGrantDnd = findViewById(R.id.btnGrantDnd)
        txtOpacityLabel = findViewById(R.id.txtOpacityLabel)

        val radioSize = findViewById<RadioGroup>(R.id.radioSize)
        val seekOpacity = findViewById<SeekBar>(R.id.seekOpacity)
        val btnStart = findViewById<Button>(R.id.btnStartBubble)
        val btnStop = findViewById<Button>(R.id.btnStopBubble)

        // Restore saved size
        when (Prefs.getBubbleSizeDp(this)) {
            34 -> radioSize.check(R.id.rbTiny)
            48 -> radioSize.check(R.id.rbMedium)
            else -> radioSize.check(R.id.rbSmall)
        }
        radioSize.setOnCheckedChangeListener { _, checkedId ->
            val dp = when (checkedId) {
                R.id.rbTiny -> 34
                R.id.rbMedium -> 48
                else -> 40
            }
            Prefs.setBubbleSizeDp(this, dp)
            notifyStyleChanged()
        }

        // Restore saved opacity (0.30..1.00 mapped to 0..70)
        val savedPct = (Prefs.getOpacity(this) * 100).toInt().coerceIn(30, 100)
        seekOpacity.progress = savedPct - 30
        txtOpacityLabel.text = "पारदर्शिता (Opacity): $savedPct%"
        seekOpacity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val pct = (progress + 30).coerceIn(30, 100)
                txtOpacityLabel.text = "पारदर्शिता (Opacity): $pct%"
                if (fromUser) {
                    Prefs.setOpacity(this@MainActivity, pct / 100f)
                    notifyStyleChanged()
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
            override fun onStopTrackingTouch(sb: SeekBar?) = Unit
        })

        btnGrantOverlay.setOnClickListener {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }

        btnGrantDnd.setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        }

        btnStart.setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "पहले ऊपर 1 नंबर वाली Overlay Permission दें", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                startFloatingService()
            }
        }

        btnStop.setOnClickListener {
            stopService(Intent(this, FloatingVolumeService::class.java))
            Toast.makeText(this, "Floating Button बंद हो गया", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onResume() {
        super.onResume()
        updatePermissionStatus()
    }

    private fun updatePermissionStatus() {
        val overlayOk = Settings.canDrawOverlays(this)
        txtOverlayStatus.text = if (overlayOk) {
            "✅ Overlay Permission: मिल चुकी है"
        } else {
            "⚠️ Overlay Permission: ज़रूरी है"
        }
        btnGrantOverlay.isEnabled = !overlayOk

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val dndOk = nm.isNotificationPolicyAccessGranted
        txtDndStatus.text = if (dndOk) {
            "✅ Silent Mode (DND): मिल चुकी है"
        } else {
            "⚠️ Silent Mode (DND): Silent के लिए ज़रूरी"
        }
        btnGrantDnd.isEnabled = !dndOk
    }

    private fun startFloatingService() {
        val intent = Intent(this, FloatingVolumeService::class.java)
        ContextCompat.startForegroundService(this, intent)
        Toast.makeText(this, "छोटा Floating Volume Button चालू हो गया!", Toast.LENGTH_SHORT).show()
    }

    private fun notifyStyleChanged() {
        if (!FloatingVolumeService.isRunning) return
        val intent = Intent(this, FloatingVolumeService::class.java).apply {
            action = FloatingVolumeService.ACTION_REFRESH_STYLE
        }
        try {
            startService(intent)
        } catch (_: Exception) { }
    }
}
