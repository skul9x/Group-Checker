package com.example.groupchecker

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.ImageLabeler
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.lang.ref.WeakReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Data class representing the result of ML analysis.
 */
data class MLResult(
    val phoneDetected: Boolean,
    val confidence: Float,
    val inferenceTimeMs: Long,
    val allLabels: List<String>,
    val objectCount: Int,
    val debugInfo: String
)

/**
 * ML Analyzer using Image Labeling API for better classification.
 * Image Labeling tells us WHAT is in the image (phone, electronics, food, etc.)
 */
class MLAnalyzer {

    private val labeler: ImageLabeler
    private var analyzeCount = 0

    init {
        log("═══════════════════════════════════════")
        log("🧠 MLAnalyzer INITIALIZING...")
        log("   Using: IMAGE LABELING API")
        
        // Configure Image Labeler with lower confidence threshold
        val options = ImageLabelerOptions.Builder()
            .setConfidenceThreshold(0.5f) // Labels with 50%+ confidence
            .build()
        
        log("   Confidence threshold: 50%")

        labeler = ImageLabeling.getClient(options)
        log("✅ MLAnalyzer (Image Labeling) initialized")
        log("═══════════════════════════════════════")
    }

    /**
     * Analyzes a bitmap for phone detection using Image Labeling.
     */
    suspend fun analyze(bitmap: Bitmap): MLResult {
        analyzeCount++
        val currentAnalysis = analyzeCount
        
        val startTime = System.currentTimeMillis()
        
        log("   🔬 [Analysis #$currentAnalysis] Starting...")
        log("   📐 Input bitmap: ${bitmap.width}x${bitmap.height}")
        
        val bitmapRef = WeakReference(bitmap)
        
        return try {
            val currentBitmap = bitmapRef.get() 
                ?: throw IllegalStateException("Bitmap was garbage collected")
            
            log("   🖼️ Creating InputImage...")
            val image = InputImage.fromBitmap(currentBitmap, 0)
            
            log("   🏷️ Running Image Labeling...")
            val processStartTime = System.currentTimeMillis()
            
            val labels = suspendCancellableCoroutine { continuation ->
                labeler.process(image)
                    .addOnSuccessListener { labelList ->
                        val processTime = System.currentTimeMillis() - processStartTime
                        log("   ✅ Labeling SUCCESS in ${processTime}ms")
                        log("   🏷️ Labels found: ${labelList.size}")
                        continuation.resume(labelList)
                    }
                    .addOnFailureListener { e ->
                        log("   ❌ Labeling FAILED: ${e.message}")
                        continuation.resumeWithException(e)
                    }
            }
            
            val inferenceTime = System.currentTimeMillis() - startTime
            
            // Labels to IGNORE (not useful for content detection)
            val ignoredLabels = setOf(
                "screenshot", "display", "screen", "text", "font",
                "software", "multimedia", "graphics", "number", "rectangle",
                "line", "pattern", "design", "art", "parallel", "material property"
            )
            
            // Phone-related keywords (expanded list)
            val phoneKeywords = setOf(
                "phone", "mobile", "cell", "smartphone", "iphone", "android",
                "electronic", "gadget", "device", "technology", "communication",
                "telephony", "portable", "wireless", "tablet", "handheld"
            )
            
            // Process labels
            val allLabels = mutableListOf<String>()
            val filteredLabels = mutableListOf<String>() // Labels after filtering
            var phoneDetected = false
            var maxPhoneConfidence = 0f
            
            if (labels.isEmpty()) {
                log("   ⚠️ NO LABELS DETECTED!")
            } else {
                log("   ═══ LABELS ═══")
                labels.forEach { label ->
                    val confidence = (label.confidence * 100).toInt()
                    val labelLower = label.text.lowercase()
                    
                    // Check if this label should be ignored
                    val isIgnored = ignoredLabels.any { labelLower.contains(it) }
                    
                    if (isIgnored) {
                        log("   ⏭️ ${label.text}: ${confidence}% (ignored)")
                    } else {
                        log("   🏷️ ${label.text}: ${confidence}%")
                        allLabels.add("${label.text} (${confidence}%)")
                        filteredLabels.add(label.text)
                        
                        // Check for phone-related labels
                        val isPhoneRelated = phoneKeywords.any { labelLower.contains(it) }
                        
                        if (isPhoneRelated) {
                            log("   📱 PHONE DETECTED: ${label.text}!")
                            if (label.confidence > maxPhoneConfidence) {
                                maxPhoneConfidence = label.confidence
                            }
                            // Lower threshold to 40% for phone detection
                            if (label.confidence > 0.4f) {
                                phoneDetected = true
                            }
                        }
                    }
                }
                log("   ═════════════")
            }
            
            val result = MLResult(
                phoneDetected = phoneDetected,
                confidence = maxPhoneConfidence,
                inferenceTimeMs = inferenceTime,
                allLabels = allLabels,
                objectCount = labels.size,
                debugInfo = if (labels.isEmpty()) "No labels" else "Found ${labels.size} labels"
            )
            
            log("   ═══ RESULT ═══")
            log("   ⏱️ Time: ${inferenceTime}ms")
            log("   📱 Phone: $phoneDetected (${(maxPhoneConfidence * 100).toInt()}%)")
            log("   ═════════════")
            
            result
            
        } catch (e: Exception) {
            log("   ❌ EXCEPTION: ${e.message}")
            
            MLResult(
                phoneDetected = false,
                confidence = 0f,
                inferenceTimeMs = System.currentTimeMillis() - startTime,
                allLabels = emptyList(),
                objectCount = 0,
                debugInfo = "Error: ${e.message}"
            )
        } finally {
            bitmapRef.get()?.let { bmp ->
                if (!bmp.isRecycled) {
                    bmp.recycle()
                    log("   🗑️ Bitmap recycled")
                }
            }
        }
    }

    fun close() {
        log("🧠 MLAnalyzer closing... (analyzed $analyzeCount images)")
        labeler.close()
    }
    
    private fun log(message: String) {
        DebugOverlayService.log(message)
    }
}
