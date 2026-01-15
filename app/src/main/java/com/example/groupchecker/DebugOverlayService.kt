package com.example.groupchecker

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.IBinder
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.example.groupchecker.databinding.OverlayDebugConsoleBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Foreground Service that displays a floating debug console.
 * Shows real-time logs from ML inference and automation.
 */
class DebugOverlayService : Service() {

    private var windowManager: WindowManager? = null
    private var binding: OverlayDebugConsoleBinding? = null
    private val logs = CopyOnWriteArrayList<String>()
    
    // Flag to track if service is destroyed to prevent operations after destruction
    private val isDestroyed = AtomicBoolean(false)
    
    companion object {
        private const val CHANNEL_ID = "debug_overlay_channel"
        private const val NOTIFICATION_ID = 1001
        private const val MAX_LOGS = 100
        
        @Volatile
        private var instance: DebugOverlayService? = null
        
        // Lock object for thread-safe instance access
        private val instanceLock = Any()
        
        /**
         * Add a log entry from anywhere in the app.
         */
        fun log(message: String) {
            // Capture instance in local variable to avoid race condition
            val currentInstance = synchronized(instanceLock) { instance }
            currentInstance?.addLog(message)
        }
        
        /**
         * Get all logs for MainActivity to display.
         */
        fun getLogs(): List<String> {
            val currentInstance = synchronized(instanceLock) { instance }
            return currentInstance?.logs?.toList() ?: emptyList()
        }
        
        /**
         * Clear all logs.
         */
        fun clearLogs() {
            val currentInstance = synchronized(instanceLock) { instance }
            currentInstance?.logs?.clear()
        }
        
        /**
         * Start the debug overlay service.
         */
        fun start(context: Context) {
            val intent = Intent(context, DebugOverlayService::class.java)
            context.startForegroundService(intent)
        }
        
        /**
         * Stop the debug overlay service.
         */
        fun stop(context: Context) {
            val intent = Intent(context, DebugOverlayService::class.java)
            context.stopService(intent)
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, createNotification())
        createOverlay()
        
        // Set instance AFTER all initialization is complete (fixes Visibility Issue)
        synchronized(instanceLock) {
            instance = this
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Debug Overlay",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Shows debug overlay status"
            setShowBadge(false)
        }
        
        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager.createNotificationChannel(channel)
    }

    private fun createNotification(): Notification {
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Debug Console Active")
            .setContentText("Tap to open app")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createOverlay() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        
        binding = OverlayDebugConsoleBinding.inflate(LayoutInflater.from(this))
        
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 100
        }

        // Make the overlay draggable
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        
        // Capture binding reference for touch listener to avoid mutable capture issue
        val currentBinding = binding

        currentBinding?.root?.setOnTouchListener { _, event ->
            // Check if service is destroyed before processing touch events
            if (isDestroyed.get()) return@setOnTouchListener false
            
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX + (event.rawX - initialTouchX).toInt()
                    params.y = initialY + (event.rawY - initialTouchY).toInt()
                    // Use captured binding reference instead of mutable binding
                    try {
                        windowManager?.updateViewLayout(currentBinding.root, params)
                    } catch (e: IllegalArgumentException) {
                        // View may have been removed, ignore
                    }
                    true
                }
                else -> false
            }
        }

        // Setup buttons
        currentBinding?.apply {
            // Start/Stop automation buttons
            btnStart.setOnClickListener {
                addLog("▶️ START pressed")
                CoreAutomationService.startAutomation()
                updateStatus()
            }
            
            btnStop.setOnClickListener {
                addLog("⏹️ STOP pressed")
                CoreAutomationService.stopAutomation()
                updateStatus()
            }
        }

        windowManager?.addView(currentBinding?.root, params)
        
        // Start status update loop
        startStatusUpdater()
        
        addLog("Debug console started")
    }

    private fun removeOverlay() {
        // Clear touch listener to prevent Lapsed Listener issues
        binding?.root?.setOnTouchListener(null)
        
        binding?.root?.let { view ->
            try {
                windowManager?.removeView(view)
            } catch (e: IllegalArgumentException) {
                // View already removed, ignore
            }
        }
        binding = null
    }

    private fun addLog(message: String) {
        // Don't add logs if service is destroyed
        if (isDestroyed.get()) return
        
        val timestamp = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
        val logEntry = "[$timestamp] $message"
        
        logs.add(logEntry)
        
        // Thread-safe log trimming
        trimLogsIfNeeded()
    }
    
    /**
     * Thread-safe log trimming using synchronized block to prevent TOCTOU race condition.
     */
    @Synchronized
    private fun trimLogsIfNeeded() {
        while (logs.size > MAX_LOGS) {
            logs.removeAt(0)
        }
    }
    
    private val statusHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val statusRunnable = object : Runnable {
        override fun run() {
            // Check if service is destroyed before updating
            if (isDestroyed.get()) return
            
            updateStatus()
            statusHandler.postDelayed(this, 1000) // Update every second
        }
    }
    
    private fun startStatusUpdater() {
        statusHandler.post(statusRunnable)
    }
    
    private fun stopStatusUpdater() {
        statusHandler.removeCallbacksAndMessages(null) // Remove ALL callbacks to prevent leaks
    }
    
    private fun updateStatus() {
        // Check if service is destroyed
        if (isDestroyed.get()) return
        
        val isRunning = CoreAutomationService.isServiceRunning()
        val hasInstance = CoreAutomationService.instance != null
        
        // Capture binding reference to avoid mutable capture issue
        val currentBinding = binding
        
        currentBinding?.apply {
            tvStatus.text = when {
                isRunning && hasInstance -> "🟢 Running"
                hasInstance -> "🟡 Service ready (not running)"
                else -> "⚪ Service not connected"
            }
            tvStatus.setTextColor(when {
                isRunning && hasInstance -> 0xFF00FF00.toInt() // Green
                hasInstance -> 0xFFFFFF00.toInt() // Yellow
                else -> 0xFFAAAAAA.toInt() // Gray
            })
        }
    }
    
    override fun onDestroy() {
        // Set destroyed flag FIRST to prevent any new operations
        isDestroyed.set(true)
        
        // Clear instance before cleanup to prevent new log calls
        synchronized(instanceLock) {
            instance = null
        }
        
        stopStatusUpdater()
        removeOverlay()
        
        super.onDestroy()
    }
}
