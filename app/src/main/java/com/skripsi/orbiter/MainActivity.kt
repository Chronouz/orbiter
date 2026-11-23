package com.skripsi.orbiter

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.switchmaterial.SwitchMaterial
import com.skripsi.orbiter.service.FloatingBubbleService
import com.skripsi.orbiter.service.OrbiterAccessibilityService

class MainActivity : AppCompatActivity() {

    private lateinit var btnGrantOverlay: Button
    private lateinit var btnGrantAccessibility: Button
    private lateinit var btnToggleBubble: Button
    private lateinit var rgModels: RadioGroup
    private lateinit var switchSatPruning: SwitchMaterial

    private var isBubbleRunning = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        initViews()
        setupListeners()
    }

    override fun onResume() {
        super.onResume()
        updatePermissionStatus()
    }

    private fun initViews() {
        btnGrantOverlay = findViewById(R.id.btn_grant_overlay)
        btnGrantAccessibility = findViewById(R.id.btn_grant_accessibility)
        btnToggleBubble = findViewById(R.id.btn_toggle_bubble)
        rgModels = findViewById(R.id.rg_models)
        switchSatPruning = findViewById(R.id.switch_sat_pruning)
    }

    private fun setupListeners() {
        btnGrantOverlay.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                if (!Settings.canDrawOverlays(this)) {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                    startActivity(intent)
                } else {
                    Toast.makeText(this, "Izin Overlay sudah aktif!", Toast.LENGTH_SHORT).show()
                }
            }
        }

        btnGrantAccessibility.setOnClickListener {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            startActivity(intent)
            Toast.makeText(this, "Cari dan aktifkan 'Orbiter Agent Accessibility'", Toast.LENGTH_LONG).show()
        }

        btnToggleBubble.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Harap aktifkan izin Overlay terlebih dahulu!", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }

            if (!isBubbleRunning) {
                startBubbleService()
            } else {
                stopBubbleService()
            }
        }

        rgModels.setOnCheckedChangeListener { _, checkedId ->
            val selectedModel = when (checkedId) {
                R.id.rb_lfm3 -> "LFM3 1.7B"
                R.id.rb_qwen -> "Qwen 3.5 2B"
                R.id.rb_gemma -> "Gemma 4 E2B"
                else -> "LFM3 1.7B"
            }
            if (isBubbleRunning) {
                val intent = Intent("com.skripsi.orbiter.ACTION_SWITCH_MODEL").apply {
                    putExtra("model", selectedModel)
                    putExtra("EXTRA_MODEL", selectedModel)
                }
                sendBroadcast(intent)
                Toast.makeText(this, "Mengalihkan model ke $selectedModel...", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun updatePermissionStatus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val hasOverlay = Settings.canDrawOverlays(this)
            btnGrantOverlay.text = if (hasOverlay) "Aktif (OK)" else "Aktifkan"
            btnGrantOverlay.isEnabled = !hasOverlay
        }

        val hasA11y = OrbiterAccessibilityService.isRunning()
        btnGrantAccessibility.text = if (hasA11y) "Aktif (OK)" else "Aktifkan"

        // Request All Files Access for /sdcard/Orbiter/models
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (!android.os.Environment.isExternalStorageManager()) {
                try {
                    val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                        data = Uri.parse("package:$packageName")
                    }
                    startActivity(intent)
                } catch (e: Exception) {
                    val intent = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                    startActivity(intent)
                }
            }
        }
    }

    private fun startBubbleService() {
        val selectedModel = when (rgModels.checkedRadioButtonId) {
            R.id.rb_lfm3 -> "LFM3 1.7B"
            R.id.rb_qwen -> "Qwen 3.5 2B"
            R.id.rb_gemma -> "Gemma 4 E2B"
            else -> "LFM3 1.7B"
        }
        val useSatPruning = switchSatPruning.isChecked

        val intent = Intent(this, FloatingBubbleService::class.java).apply {
            putExtra("EXTRA_MODEL", selectedModel)
            putExtra("EXTRA_SAT_PRUNING", useSatPruning)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
        isBubbleRunning = true
        btnToggleBubble.text = "Hentikan Floating Bubble"
        Toast.makeText(this, "Orbiter Bubble Aktif ($selectedModel)!", Toast.LENGTH_SHORT).show()
    }

    private fun stopBubbleService() {
        val intent = Intent(this, FloatingBubbleService::class.java)
        stopService(intent)
        isBubbleRunning = false
        btnToggleBubble.text = "Mulai Floating Bubble"
        Toast.makeText(this, "Floating Bubble dihentikan.", Toast.LENGTH_SHORT).show()
    }
}

