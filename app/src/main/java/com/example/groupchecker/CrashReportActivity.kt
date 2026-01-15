package com.example.groupchecker

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.groupchecker.databinding.ActivityCrashReportBinding

/**
 * Activity that displays crash information with options to copy/share.
 * This is launched by GlobalCrashHandler when an uncaught exception occurs.
 */
class CrashReportActivity : AppCompatActivity() {

    private lateinit var binding: ActivityCrashReportBinding
    private var crashInfo: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityCrashReportBinding.inflate(layoutInflater)
        setContentView(binding.root)

        crashInfo = intent.getStringExtra(GlobalCrashHandler.EXTRA_CRASH_INFO) 
            ?: "No crash information available"

        setupViews()
    }

    private fun setupViews() {
        binding.apply {
            tvCrashInfo.text = crashInfo

            btnCopy.setOnClickListener {
                copyToClipboard()
            }

            btnShare.setOnClickListener {
                shareCrashInfo()
            }

            btnRestart.setOnClickListener {
                restartApp()
            }
        }
    }

    private fun copyToClipboard() {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText("Crash Report", crashInfo)
        clipboard.setPrimaryClip(clip)
        Toast.makeText(this, "Copied to clipboard", Toast.LENGTH_SHORT).show()
    }

    private fun shareCrashInfo() {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Group Checker Crash Report")
            putExtra(Intent.EXTRA_TEXT, crashInfo)
        }
        startActivity(Intent.createChooser(shareIntent, "Share Crash Report"))
    }

    private fun restartApp() {
        val intent = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        intent?.let {
            startActivity(it)
            finish()
        }
    }

    @Deprecated("Use OnBackPressedDispatcher instead")
    override fun onBackPressed() {
        // Prevent going back - user must choose an action
        // This is intentional to ensure crash is acknowledged
        super.onBackPressed()
        finishAffinity()
    }
}
