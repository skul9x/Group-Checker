package com.example.groupchecker

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.example.groupchecker.databinding.ActivityMainBinding

/**
 * Main Activity for Group Checker app.
 * Handles permission setup and service control.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        updatePermissionStatus()
    }
    
    // Handler for log refresh
    private val logHandler = Handler(Looper.getMainLooper())
    private val logRefreshRunnable = object : Runnable {
        override fun run() {
            refreshLogs()
            logHandler.postDelayed(this, 500) // Refresh every 500ms
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupViews()
        updatePermissionStatus()
    }

    override fun onResume() {
        super.onResume()
        updatePermissionStatus()
        // Start log refresh
        logHandler.post(logRefreshRunnable)
    }
    
    override fun onPause() {
        super.onPause()
        // Stop log refresh to save battery
        logHandler.removeCallbacks(logRefreshRunnable)
    }

    private fun setupViews() {
        binding.apply {
            // Overlay permission
            btnGrantOverlay.setOnClickListener {
                requestOverlayPermission()
            }

            // Accessibility permission
            btnGrantAccessibility.setOnClickListener {
                openAccessibilitySettings()
            }

            // Start automation
            btnStartService.setOnClickListener {
                if (checkAllPermissions()) {
                    startAutomation()
                } else {
                    Toast.makeText(this@MainActivity, 
                        "Please grant all permissions first", 
                        Toast.LENGTH_SHORT).show()
                }
            }

            // Stop automation
            btnStopService.setOnClickListener {
                stopAutomation()
            }

            // Log action buttons
            btnCopyLogs.setOnClickListener {
                copyLogs()
            }
            
            btnShareLogs.setOnClickListener {
                shareLogs()
            }
            
            btnClearLogs.setOnClickListener {
                clearLogs()
            }
            
            // Scroll Settings
            seekBigScroll.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                    tvBigScrollValue.text = "${progress}%"
                }
                override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) {}
            })
            
            seekSmallScroll.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                    tvSmallScrollValue.text = "${progress}%"
                }
                override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) {}
            })
            
            btnSaveSettings.setOnClickListener {
                saveScrollSettings()
            }
            
            // Load saved settings
            loadSettings()
        }
    }

    private fun updatePermissionStatus() {
        val hasOverlay = Settings.canDrawOverlays(this)
        val hasAccessibility = isAccessibilityServiceEnabled()
        val isRunning = CoreAutomationService.isServiceRunning()

        binding.apply {
            // Overlay status
            tvOverlayStatus.text = if (hasOverlay) "✅ Granted" else "❌ Not Granted"
            btnGrantOverlay.isEnabled = !hasOverlay

            // Accessibility status
            tvAccessibilityStatus.text = if (hasAccessibility) "✅ Enabled" else "❌ Disabled"
            btnGrantAccessibility.isEnabled = !hasAccessibility

            // Service status with detailed info
            tvServiceStatus.text = when {
                !hasAccessibility -> "⚠️ Enable Accessibility first"
                !hasOverlay -> "⚠️ Grant Overlay first"
                isRunning -> "🟢 Running"
                else -> "⚪ Ready to start"
            }

            // Button states - Start is enabled when both permissions are granted
            btnStartService.isEnabled = hasOverlay && hasAccessibility
            btnStopService.isEnabled = true // Always allow stop attempt
            
            // Visual feedback - change button text to show why disabled
            if (!btnStartService.isEnabled) {
                val missing = mutableListOf<String>()
                if (!hasOverlay) missing.add("Overlay")
                if (!hasAccessibility) missing.add("Accessibility")
                btnStartService.text = "▶️ Need: ${missing.joinToString(", ")}"
            } else {
                btnStartService.text = "▶️ Start"
            }
        }
    }

    private fun requestOverlayPermission() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        overlayPermissionLauncher.launch(intent)
    }

    private fun openAccessibilitySettings() {
        Toast.makeText(
            this,
            "Enable 'Group Checker' in the list",
            Toast.LENGTH_LONG
        ).show()
        
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        startActivity(intent)
    }

    private fun isAccessibilityServiceEnabled(): Boolean {
        val enabledServices = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        
        // Log all enabled services for debugging
        android.util.Log.d("MainActivity", "Enabled services: $enabledServices")
        
        // Check multiple patterns - Android may use different formats
        val servicePatterns = listOf(
            "$packageName/.CoreAutomationService",
            "$packageName/com.example.groupchecker.CoreAutomationService",
            "${CoreAutomationService::class.java.canonicalName}"
        )
        
        val isEnabled = servicePatterns.any { pattern ->
            enabledServices.contains(pattern, ignoreCase = true)
        }
        
        android.util.Log.d("MainActivity", "Accessibility enabled: $isEnabled")
        return isEnabled
    }

    private fun checkAllPermissions(): Boolean {
        return Settings.canDrawOverlays(this) && isAccessibilityServiceEnabled()
    }

    private fun startAutomation() {
        // Start debug overlay first
        DebugOverlayService.start(this)
        
        // Start automation via the accessibility service
        CoreAutomationService.startAutomation()
        
        Toast.makeText(this, "Automation started", Toast.LENGTH_SHORT).show()
        updatePermissionStatus()
    }

    private fun stopAutomation() {
        CoreAutomationService.stopAutomation()
        DebugOverlayService.stop(this)
        
        Toast.makeText(this, "Automation stopped", Toast.LENGTH_SHORT).show()
        updatePermissionStatus()
    }

    private fun refreshLogs() {
        val logs = DebugOverlayService.getLogs()
        val displayText = if (logs.isEmpty()) {
            "Waiting for logs..."
        } else {
            logs.takeLast(50).joinToString("\n")
        }
        
        binding.tvDebugLogs.text = displayText
        
        // Auto-scroll to bottom
        binding.scrollViewLogs.post {
            binding.scrollViewLogs.fullScroll(android.view.View.FOCUS_DOWN)
        }
    }

    private fun copyLogs() {
        val logs = DebugOverlayService.getLogs()
        if (logs.isEmpty()) {
            Toast.makeText(this, "No logs to copy", Toast.LENGTH_SHORT).show()
            return
        }
        
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText("Debug Logs", logs.joinToString("\n"))
        clipboard.setPrimaryClip(clip)
        Toast.makeText(this, "Logs copied to clipboard", Toast.LENGTH_SHORT).show()
    }

    private fun shareLogs() {
        val logs = DebugOverlayService.getLogs()
        if (logs.isEmpty()) {
            Toast.makeText(this, "No logs to share", Toast.LENGTH_SHORT).show()
            return
        }
        
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Group Checker Debug Logs")
            putExtra(Intent.EXTRA_TEXT, logs.joinToString("\n"))
        }
        startActivity(Intent.createChooser(shareIntent, "Share Logs"))
    }

    private fun clearLogs() {
        DebugOverlayService.clearLogs()
        binding.tvDebugLogs.text = "Logs cleared"
        Toast.makeText(this, "Logs cleared", Toast.LENGTH_SHORT).show()
    }
    
    private fun saveScrollSettings() {
        val bigScroll = binding.seekBigScroll.progress
        val smallScroll = binding.seekSmallScroll.progress
        
        AppSettings.saveSettings(this, bigScroll, smallScroll)
        
        Toast.makeText(this, "✅ Settings saved!\nBig: ${bigScroll}%, Small: ${smallScroll}%", Toast.LENGTH_SHORT).show()
    }
    
    private fun loadSettings() {
        val bigScroll = AppSettings.getBigScroll(this)
        val smallScroll = AppSettings.getSmallScroll(this)
        
        binding.seekBigScroll.progress = bigScroll
        binding.seekSmallScroll.progress = smallScroll
        binding.tvBigScrollValue.text = "${bigScroll}%"
        binding.tvSmallScrollValue.text = "${smallScroll}%"
    }
}