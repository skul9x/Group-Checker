package com.example.groupchecker

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Core Accessibility Service for Facebook feed automation.
 * With DETAILED DEBUG LOGGING for troubleshooting.
 */
class CoreAutomationService : AccessibilityService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var automationJob: Job? = null
    private var mlAnalyzer: MLAnalyzer? = null
    private var mediaPlayer: MediaPlayer? = null
    private val mediaPlayerLock = Any() // Fix #6: Thread-safe lock for mediaPlayer
    private var windowManager: WindowManager? = null
    private var resumeOverlay: LinearLayout? = null
    
    private val isRunning = AtomicBoolean(false)
    private val isPaused = AtomicBoolean(false)
    private val screenshotExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    
    // Counters
    private val loopCount = AtomicInteger(0)
    private val scrollCount = AtomicInteger(0)
    private val screenshotCount = AtomicInteger(0)
    private val successfulScrolls = AtomicInteger(0)
    
    // Admin moderation stats
    private val phonePostsCount = AtomicInteger(0)      // ✅ Phone posts (OK)
    private val violationPostsCount = AtomicInteger(0)  // 🚨 Non-phone posts (violations)
    private val skippedCount = AtomicInteger(0)         // ⏭️ Skipped (no labels)

    companion object {
        // Timing constants - ADMIN MODERATION MODE
        // Shorter scroll + faster checking to not miss any posts
        private const val POST_SCROLL_WAIT_MS = 800L   // Wait after scroll
        private const val BETWEEN_POSTS_WAIT_MS = 1000L // Wait between posts (faster)
        private const val SCROLL_DURATION_MS = 350L    // Scroll speed
        
        // Scroll only 25% of screen height (smaller = won't miss posts)
        private const val SCROLL_PERCENT = 0.25f
        
        // Smart Scroll: Target zone for post footer (80%-95% of screen height)
        private const val FOOTER_TARGET_MIN = 0.75f  // Footer should be at least 75% down
        private const val FOOTER_TARGET_MAX = 0.95f  // Footer should be at most 95% down
        private const val SMART_SCROLL_PERCENT = 0.05f // Small scroll for precision (5%)
        private const val MAX_SCROLL_ATTEMPTS = 20  // Max attempts to find footer
        
        // Fix #8: Use WeakReference to prevent memory leak from static reference
        @Volatile
        private var instanceRef: WeakReference<CoreAutomationService>? = null
        
        val instance: CoreAutomationService?
            get() = instanceRef?.get()
        
        private fun setInstance(service: CoreAutomationService?) {
            instanceRef = service?.let { WeakReference(it) }
        }
        
        fun isServiceRunning(): Boolean = instance != null
        
        fun startAutomation() {
            instance?.startAutomationLoop()
        }
        
        fun stopAutomation() {
            instance?.stopAutomationLoop()
        }
    }

    override fun onCreate() {
        super.onCreate()
        setInstance(this)
        
        log("═══════════════════════════════════════")
        log("🚀 SERVICE CREATED")
        log("═══════════════════════════════════════")
        
        // Log service info
        val serviceInfo = this.serviceInfo
        log("📋 Service Info:")
        log("   - Package: ${serviceInfo?.packageNames?.joinToString() ?: "ALL"}")
        log("   - Flags: ${serviceInfo?.flags ?: 0}")
        log("   - canPerformGestures: ${serviceInfo?.let { (it.flags and android.accessibilityservice.AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE) != 0 }}")
        
        try {
            mlAnalyzer = MLAnalyzer()
            log("✅ MLAnalyzer initialized")
        } catch (e: Exception) {
            log("❌ MLAnalyzer FAILED: ${e.message}")
        }
        
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        log("✅ WindowManager obtained")
    }

    override fun onDestroy() {
        log("═══════════════════════════════════════")
        log("🛑 SERVICE DESTROYED")
        log("   - Total loops: ${loopCount.get()}")
        log("   - Total scrolls: ${scrollCount.get()}")
        log("   - Successful scrolls: ${successfulScrolls.get()}")
        log("   - Screenshots: ${screenshotCount.get()}")
        log("═══════════════════════════════════════")
        
        super.onDestroy()
        setInstance(null)
        stopAutomationLoop()
        mlAnalyzer?.close()
        mlAnalyzer = null
        // Fix #6: Synchronized release of mediaPlayer
        synchronized(mediaPlayerLock) {
            mediaPlayer?.release()
            mediaPlayer = null
        }
        serviceScope.cancel()
        screenshotExecutor.shutdown()
        removeResumeOverlay()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        log("═══════════════════════════════════════")
        log("🔗 SERVICE CONNECTED TO SYSTEM")
        
        // Log detailed capability info
        val info = serviceInfo
        if (info != null) {
            log("📱 Capabilities:")
            log("   - canRetrieveWindowContent: ${(info.flags and android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS) != 0}")
            log("   - canPerformGestures: ${info.capabilities and android.accessibilityservice.AccessibilityServiceInfo.CAPABILITY_CAN_PERFORM_GESTURES != 0}")
            log("   - canTakeScreenshot: ${info.capabilities and android.accessibilityservice.AccessibilityServiceInfo.CAPABILITY_CAN_TAKE_SCREENSHOT != 0}")
        } else {
            log("⚠️ serviceInfo is NULL!")
        }
        log("═══════════════════════════════════════")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Silent - we don't need events
    }

    override fun onInterrupt() {
        log("⚠️ SERVICE INTERRUPTED!")
        stopAutomationLoop()
    }
    
    // Dynamic scroll settings from AppSettings
    private fun getBigScrollPercent(): Float = AppSettings.getBigScrollFloat(this)
    private fun getSmallScrollPercent(): Float = AppSettings.getSmallScrollFloat(this)

    fun startAutomationLoop() {
        if (isRunning.getAndSet(true)) {
            log("⚠️ Automation already running, ignoring start request")
            return
        }
        
        // Reset counters
        loopCount.set(0)
        scrollCount.set(0)
        screenshotCount.set(0)
        successfulScrolls.set(0)
        
        // Reset admin moderation stats
        phonePostsCount.set(0)
        violationPostsCount.set(0)
        skippedCount.set(0)
        
        isPaused.set(false)
        removeResumeOverlay()
        
        log("═══════════════════════════════════════")
        log("▶️ ADMIN MODERATION MODE")
        log("   📋 Scroll: ${(SCROLL_PERCENT * 100).toInt()}% of screen")
        log("   ⏱️ Wait after scroll: ${POST_SCROLL_WAIT_MS}ms")
        log("   🔍 Checking for non-phone content...")
        log("═══════════════════════════════════════")
        
        automationJob = serviceScope.launch {
            while (isActive && isRunning.get()) {
                val currentLoop = loopCount.incrementAndGet()
                
                if (isPaused.get()) {
                    if (currentLoop % 10 == 0) {
                        log("⏸️ Paused... (loop $currentLoop)")
                    }
                    delay(100)
                    continue
                }
                
                log("────────────────────────────────────────")
                log("🔄 LOOP #$currentLoop")
                
                try {
                    // Step 1: Smart Scroll - find post footer and position it at bottom
                    log("📜 Step 1: Smart Scroll - looking for post footer...")
                    val smartScrollResult = performSmartScroll()
                    
                    if (!smartScrollResult) {
                        log("⚠️ Smart scroll failed, falling back to normal scroll...")
                        val scrollSuccess = performScrollAndWait()
                        if (!scrollSuccess) {
                            log("⚠️ Scroll failed, retrying in 1s...")
                            delay(1000)
                            continue
                        }
                    }
                    
                    // Step 2: Wait for content to fully load
                    log("⏳ Step 2: Waiting ${POST_SCROLL_WAIT_MS}ms for content...")
                    delay(POST_SCROLL_WAIT_MS)
                    
                    // Step 3: Screenshot & Analyze
                    log("📸 Step 3: Taking screenshot...")
                    takeScreenshotAndAnalyze()
                    
                    // Step 4: Scroll to NEXT post (move past current footer)
                    log("📜 Step 4: Scrolling to next post...")
                    performScrollAndWait(getBigScrollPercent())
                    
                    // Step 5: Wait before next post
                    log("⏳ Step 5: Waiting ${BETWEEN_POSTS_WAIT_MS}ms before next post...")
                    delay(BETWEEN_POSTS_WAIT_MS)
                    
                } catch (e: CancellationException) {
                    // Fix #3: Rethrow CancellationException to respect structured concurrency
                    log("⚠️ Loop cancelled via CancellationException")
                    throw e
                } catch (e: Exception) {
                    log("❌ LOOP ERROR: ${e.javaClass.simpleName}: ${e.message}")
                    e.printStackTrace()
                }
            }
            
            log("🏁 Automation loop ended")
        }
    }

    fun stopAutomationLoop() {
        log("⏹️ Stopping automation...")
        log("   - isRunning was: ${isRunning.get()}")
        
        isRunning.set(false)
        isPaused.set(false)
        automationJob?.cancel()
        automationJob = null
        removeResumeOverlay()
        
        log("✅ Automation stopped")
    }

    fun resumeAutomation() {
        log("▶️ Resuming automation...")
        isPaused.set(false)
        removeResumeOverlay()
    }

    /**
     * Data class to hold footer position info
     */
    private data class FooterInfo(
        val yPosition: Int,
        val confidence: Float
    )

    /**
     * Find footer bar in bitmap using image analysis.
     * Looks for dark horizontal bands characteristic of Facebook Like/Comment/Share bar.
     * Returns Y position of the footer center, or -1 if not found.
     */
    private fun findFooterInBitmap(bitmap: Bitmap): Int {
        val width = bitmap.width
        val height = bitmap.height
        
        // Scan from bottom to top (we want the lowest footer)
        // Footer bar characteristics:
        // - Dark gray background (RGB around 40-80)
        // - Horizontal consistency (same color across width)
        // - Height around 50-120 pixels
        
        val candidates = mutableListOf<FooterInfo>()
        val scanStep = 5 // Check every 5 pixels for speed
        val minBarHeight = 40
        val maxBarHeight = 150
        
        // Sample pixels at 25%, 50%, 75% of width
        val sampleXPositions = listOf(width / 4, width / 2, width * 3 / 4)
        
        var y = height - 50 // Start from near bottom
        
        while (y > height / 3) { // Only scan bottom 2/3 of screen
            var consecutiveDarkRows = 0
            var startY = y
            
            // Check if this row and following rows form a dark horizontal bar
            for (checkY in y downTo maxOf(0, y - maxBarHeight) step scanStep) {
                val isDarkRow = isFooterRow(bitmap, checkY, sampleXPositions)
                
                if (isDarkRow) {
                    consecutiveDarkRows++
                } else {
                    break
                }
            }
            
            val barHeight = consecutiveDarkRows * scanStep
            
            if (barHeight >= minBarHeight) {
                val centerY = startY - (barHeight / 2)
                val confidence = minOf(1f, barHeight.toFloat() / 80f) // Higher bar = more confident
                candidates.add(FooterInfo(centerY, confidence))
                log("   🔍 Found potential footer at Y=$centerY (height=${barHeight}px, conf=${String.format("%.2f", confidence)})")
                
                // Skip past this bar
                y -= barHeight + 50
            } else {
                y -= scanStep
            }
        }
        
        // Return the bottom-most high-confidence footer
        val bestFooter = candidates
            .filter { it.confidence >= 0.5f }
            .maxByOrNull { it.yPosition }
        
        return bestFooter?.yPosition ?: -1
    }

    /**
     * Check if a row looks like part of a Facebook footer bar.
     * Footer bar has dark gray background (RGB 35-80) and is consistent across width.
     */
    private fun isFooterRow(bitmap: Bitmap, y: Int, sampleXPositions: List<Int>): Boolean {
        if (y < 0 || y >= bitmap.height) return false
        
        var darkCount = 0
        var totalBrightness = 0
        
        for (x in sampleXPositions) {
            if (x < 0 || x >= bitmap.width) continue
            
            val pixel = bitmap.getPixel(x, y)
            val r = (pixel shr 16) and 0xFF
            val g = (pixel shr 8) and 0xFF
            val b = pixel and 0xFF
            
            val brightness = (r + g + b) / 3
            totalBrightness += brightness
            
            // Facebook footer is dark gray (brightness 35-80)
            // Also check it's not too colorful (gray means R≈G≈B)
            val maxDiff = maxOf(kotlin.math.abs(r - g), kotlin.math.abs(g - b), kotlin.math.abs(r - b))
            val isGrayish = maxDiff < 30
            val isDark = brightness in 30..90
            
            if (isDark && isGrayish) {
                darkCount++
            }
        }
        
        // At least 2 out of 3 sample points should be dark gray
        return darkCount >= 2
    }

    /**
     * Smart Scroll: Take screenshot and use image analysis to find footer.
     * Returns true if successfully positioned, false if fallback needed.
     */
    private suspend fun performSmartScroll(): Boolean {
        val screenHeight = resources.displayMetrics.heightPixels
        val targetMinY = (screenHeight * FOOTER_TARGET_MIN).toInt()
        val targetMaxY = (screenHeight * FOOTER_TARGET_MAX).toInt()
        
        log("   📐 Target zone: Y=${targetMinY}-${targetMaxY} (${(FOOTER_TARGET_MIN*100).toInt()}%-${(FOOTER_TARGET_MAX*100).toInt()}%)")
        log("   📸 Using image-based footer detection...")
        
        var attempts = 0
        var lastFooterY = -1
        var stuckCount = 0
        
        while (attempts < MAX_SCROLL_ATTEMPTS && isRunning.get() && !isPaused.get()) {
            attempts++
            
            // Take a quick screenshot for analysis
            val footerY = takeQuickScreenshotAndFindFooter()
            
            if (footerY < 0) {
                log("   ⚠️ No footer found in image (attempt $attempts), scrolling...")
                performScrollAndWait(getSmallScrollPercent())
                delay(400)
                continue
            }
            
            log("   📍 Footer detected at Y=$footerY")
            
            // Check if footer is in target zone
            when {
                footerY in targetMinY..targetMaxY -> {
                    log("   ✅ Footer in target zone! Ready to capture.")
                    return true
                }
                footerY < targetMinY -> {
                    // Footer too high - need to scroll down more
                    log("   ⬇️ Footer too high ($footerY < $targetMinY), scrolling down...")
                    performScrollAndWait(getSmallScrollPercent())
                }
                footerY > targetMaxY -> {
                    // Footer too low (past target) - we overshot, but still capture
                    log("   ⚠️ Footer past target ($footerY > $targetMaxY), capturing anyway.")
                    return true
                }
            }
            
            // Check if we're stuck (footer not moving)
            if (footerY == lastFooterY) {
                stuckCount++
                if (stuckCount >= 3) {
                    log("   ⚠️ Footer stuck at Y=$footerY for 3 attempts, capturing.")
                    return true
                }
            } else {
                stuckCount = 0
            }
            lastFooterY = footerY
            
            delay(300)
        }
        
        log("   ⚠️ Smart scroll exhausted $attempts attempts")
        return false
    }

    /**
     * Take a quick screenshot and find footer position using image analysis.
     * Returns Y position of footer, or -1 if not found.
     */
    @SuppressLint("NewApi")
    private suspend fun takeQuickScreenshotAndFindFooter(): Int {
        return kotlinx.coroutines.suspendCancellableCoroutine { continuation ->
            try {
                takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    screenshotExecutor,
                    object : TakeScreenshotCallback {
                        override fun onSuccess(screenshot: ScreenshotResult) {
                            var footerY = -1
                            val buffer = screenshot.hardwareBuffer
                            
                            try {
                                val hardwareBitmap = buffer?.let {
                                    Bitmap.wrapHardwareBuffer(it, screenshot.colorSpace)
                                }
                                
                                if (hardwareBitmap != null) {
                                    val softwareBitmap = hardwareBitmap.copy(Bitmap.Config.ARGB_8888, false)
                                    hardwareBitmap.recycle()
                                    
                                    if (softwareBitmap != null) {
                                        footerY = findFooterInBitmap(softwareBitmap)
                                        softwareBitmap.recycle()
                                    }
                                }
                            } finally {
                                buffer?.close()
                            }
                            
                            if (continuation.isActive) {
                                continuation.resume(footerY, null)
                            }
                        }

                        override fun onFailure(errorCode: Int) {
                            log("   ⚠️ Quick screenshot failed: $errorCode")
                            if (continuation.isActive) {
                                continuation.resume(-1, null)
                            }
                        }
                    }
                )
            } catch (e: Exception) {
                log("   ❌ takeQuickScreenshot error: ${e.message}")
                if (continuation.isActive) {
                    continuation.resume(-1, null)
                }
            }
        }
    }

    /**
     * Performs scroll with custom percentage and WAITS for gesture to complete.
     */
    private suspend fun performScrollAndWait(scrollPercent: Float = getBigScrollPercent()): Boolean {
        val scrollNum = scrollCount.incrementAndGet()
        
        val displayMetrics = resources.displayMetrics
        val screenWidth = displayMetrics.widthPixels
        val screenHeight = displayMetrics.heightPixels
        
        // ADMIN MODERATION MODE: Scroll only 25% of screen
        // Smaller scroll = won't miss any posts
        val startX = screenWidth / 2f
        val centerY = screenHeight / 2f
        val scrollPixels = screenHeight * scrollPercent
        val startY = centerY + (scrollPixels / 2)  // Start below center
        val endY = centerY - (scrollPixels / 2)    // End above center
        
        log("   📍 Scroll: ${scrollPixels.toInt()}px (${(scrollPercent * 100).toInt()}% of screen)")
        
        val path = android.graphics.Path().apply {
            moveTo(startX, startY)
            lineTo(startX, endY)
        }
        
        // Use suspendCancellableCoroutine to WAIT for gesture completion
        return kotlinx.coroutines.suspendCancellableCoroutine { continuation ->
            val gesture = android.accessibilityservice.GestureDescription.Builder()
                .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(
                    path, 
                    0, 
                    SCROLL_DURATION_MS  // Slower = more natural
                ))
                .build()
            
            val dispatchSuccess = dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: android.accessibilityservice.GestureDescription?) {
                    successfulScrolls.incrementAndGet()
                    log("   ✅ Scroll #$scrollNum DONE")
                    if (continuation.isActive) {
                        continuation.resume(true, null)
                    }
                }
                override fun onCancelled(gestureDescription: android.accessibilityservice.GestureDescription?) {
                    log("   ❌ Scroll #$scrollNum CANCELLED")
                    if (continuation.isActive) {
                        continuation.resume(false, null)
                    }
                }
            }, null)
            
            if (!dispatchSuccess) {
                log("   ❌ dispatchGesture() returned FALSE!")
                if (continuation.isActive) {
                    continuation.resume(false, null)
                }
            }
            
            // Timeout after 2 seconds
            continuation.invokeOnCancellation {
                log("   ⚠️ Scroll coroutine cancelled")
            }
        }
    }

    @SuppressLint("NewApi")
    private fun takeScreenshotAndAnalyze() {
        val ssNum = screenshotCount.incrementAndGet()
        log("   📷 Screenshot #$ssNum starting...")
        
        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                screenshotExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        log("   ✅ Screenshot #$ssNum onSuccess callback")
                        
                        val buffer = screenshot.hardwareBuffer
                        log("   📦 HardwareBuffer: ${if (buffer != null) "${buffer.width}x${buffer.height}" else "NULL"}")
                        
                        // Fix #4: Use try-finally to ensure HardwareBuffer is always closed
                        var hardwareBitmap: Bitmap? = null
                        try {
                            hardwareBitmap = buffer?.let { 
                                Bitmap.wrapHardwareBuffer(it, screenshot.colorSpace)
                            }
                        } finally {
                            buffer?.close()
                        }
                        
                        if (hardwareBitmap != null) {
                            log("   🖼️ HW Bitmap: ${hardwareBitmap.width}x${hardwareBitmap.height}, config=${hardwareBitmap.config}")
                            
                            var softwareBitmap: Bitmap? = null
                            try {
                                softwareBitmap = hardwareBitmap.copy(Bitmap.Config.ARGB_8888, false)
                            } finally {
                                hardwareBitmap.recycle()
                            }
                            
                            if (softwareBitmap != null) {
                                log("   🖼️ SW Bitmap: ${softwareBitmap.width}x${softwareBitmap.height}")
                                analyzeScreenshot(softwareBitmap)
                            } else {
                                log("   ❌ Failed to copy to software bitmap!")
                            }
                        } else {
                            log("   ❌ wrapHardwareBuffer returned NULL!")
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        val errorMsg = when (errorCode) {
                            ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR -> "INTERNAL_ERROR"
                            ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS -> "NO_ACCESSIBILITY_ACCESS"
                            ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT -> "INTERVAL_TIME_SHORT"
                            ERROR_TAKE_SCREENSHOT_INVALID_DISPLAY -> "INVALID_DISPLAY"
                            ERROR_TAKE_SCREENSHOT_INVALID_WINDOW -> "INVALID_WINDOW"
                            else -> "UNKNOWN($errorCode)"
                        }
                        log("   ❌ Screenshot #$ssNum FAILED: $errorMsg")
                    }
                }
            )
        } catch (e: Exception) {
            log("   ❌ takeScreenshot() EXCEPTION: ${e.message}")
        }
    }

    private fun analyzeScreenshot(bitmap: Bitmap) {
        log("   🔍 Starting ML analysis...")
        
        // Fix #5: Use Dispatchers.Default for CPU-intensive ML analysis
        serviceScope.launch(Dispatchers.Default) {
            try {
                val startTime = System.currentTimeMillis()
                val result = mlAnalyzer?.analyze(bitmap)
                val totalTime = System.currentTimeMillis() - startTime
                
                if (result != null) {
                    // Fix #2: Atomic snapshot of all counters for consistent logging
                    // Note: Individual AtomicInteger ops are still atomic, logging is best-effort
                    
                    // ADMIN MODERATION: Check if phone content or violation
                    if (result.phoneDetected) {
                        val count = phonePostsCount.incrementAndGet()
                        log("   ════════════════════════════════════")
                        log("   ✅ PHONE CONTENT - OK!")
                        log("   📊 Stats: ✅${count} | 🚨${violationPostsCount.get()} | ⏭️${skippedCount.get()}")
                        log("   ════════════════════════════════════")
                        
                    } else if (result.allLabels.isNotEmpty()) {
                        // Has labels but NO phone = VIOLATION!
                        val count = violationPostsCount.incrementAndGet()
                        log("   ════════════════════════════════════")
                        log("   🚨🚨 VIOLATION DETECTED! 🚨🚨")
                        log("   Not phone: ${result.allLabels.take(2).joinToString(", ")}")
                        log("   📊 Stats: ✅${phonePostsCount.get()} | 🚨${count} | ⏭️${skippedCount.get()}")
                        log("   ════════════════════════════════════")
                        onNonPhoneContentDetected(result.allLabels)
                        
                    } else {
                        // No labels - skip (probably UI element or loading)
                        val count = skippedCount.incrementAndGet()
                        log("   ⏭️ Skipped (no labels) - Stats: ✅${phonePostsCount.get()} | 🚨${violationPostsCount.get()} | ⏭️${count}")
                    }
                } else {
                    log("   ❌ MLAnalyzer returned NULL!")
                }
            } catch (e: Exception) {
                log("   ❌ ML EXCEPTION: ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                // Fix #1: Always recycle bitmap to prevent memory leak
                bitmap.recycle()
            }
        }
    }

    private suspend fun onNonPhoneContentDetected(labels: List<String>) {
        log("═══════════════════════════════════════")
        log("🚨🚨🚨 NON-PHONE CONTENT DETECTED! 🚨🚨🚨")
        log("   Labels: ${labels.take(3).joinToString(", ")}")
        log("═══════════════════════════════════════")
        
        isPaused.set(true)
        
        withContext(Dispatchers.Main) {
            playAlertSound()
            showAlertOverlay(labels)
        }
    }

    private fun playAlertSound() {
        // Fix #6: Synchronized access to mediaPlayer
        synchronized(mediaPlayerLock) {
            try {
                mediaPlayer?.release()
                mediaPlayer = MediaPlayer.create(this, android.provider.Settings.System.DEFAULT_NOTIFICATION_URI)
                mediaPlayer?.setOnCompletionListener { mp ->
                    synchronized(mediaPlayerLock) {
                        mp.release()
                        if (mediaPlayer === mp) {
                            mediaPlayer = null
                        }
                    }
                }
                mediaPlayer?.start()
                log("🔊 Alert sound played")
            } catch (e: Exception) {
                log("❌ Sound error: ${e.message}")
            }
        }
    }

    @SuppressLint("InflateParams")
    private fun showAlertOverlay(labels: List<String>) {
        if (resumeOverlay != null) {
            log("⚠️ Alert overlay already showing")
            return
        }
        
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xEECC0000.toInt()) // Red background for alert
            setPadding(48, 48, 48, 48)
        }
        
        val labelText = labels.take(3).joinToString("\n") { "• $it" }
        val textView = TextView(this).apply {
            text = "🚨 NON-PHONE CONTENT!\n\nDetected:\n$labelText"
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 16f
            gravity = Gravity.CENTER
        }
        
        val button = Button(this).apply {
            text = "▶️ Resume Scrolling"
            setOnClickListener { resumeAutomation() }
        }
        
        layout.addView(textView)
        layout.addView(button)
        
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }
        
        try {
            windowManager?.addView(layout, params)
            resumeOverlay = layout
            log("✅ Resume overlay shown")
        } catch (e: Exception) {
            log("❌ Overlay error: ${e.message}")
        }
    }

    private fun removeResumeOverlay() {
        resumeOverlay?.let { view ->
            try {
                windowManager?.removeView(view)
                log("✅ Resume overlay removed")
            } catch (e: Exception) {
                // Fix #7: Log error instead of silent catch
                log("⚠️ removeResumeOverlay error: ${e.message}")
            }
            resumeOverlay = null
        }
    }
    
    private fun log(message: String) {
        DebugOverlayService.log(message)
    }
}
