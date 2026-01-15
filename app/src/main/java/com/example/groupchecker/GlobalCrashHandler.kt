package com.example.groupchecker

import android.app.Application
import android.content.Intent
import android.os.Process
import java.io.PrintWriter
import java.io.StringWriter
import kotlin.system.exitProcess

/**
 * Global Crash Handler that catches all uncaught exceptions.
 * Instead of letting the app force close silently, it launches
 * a CrashReportActivity showing the full stack trace.
 */
class GlobalCrashHandler private constructor(
    private val app: Application
) : Thread.UncaughtExceptionHandler {

    private val defaultHandler: Thread.UncaughtExceptionHandler? = 
        Thread.getDefaultUncaughtExceptionHandler()

    companion object {
        const val EXTRA_CRASH_INFO = "extra_crash_info"
        
        @Volatile
        private var instance: GlobalCrashHandler? = null
        
        fun init(app: Application) {
            if (instance == null) {
                synchronized(this) {
                    if (instance == null) {
                        instance = GlobalCrashHandler(app)
                        Thread.setDefaultUncaughtExceptionHandler(instance)
                    }
                }
            }
        }
    }

    override fun uncaughtException(thread: Thread, throwable: Throwable) {
        try {
            // Convert stack trace to string
            val sw = StringWriter()
            val pw = PrintWriter(sw)
            throwable.printStackTrace(pw)
            
            val crashInfo = buildString {
                appendLine("=== CRASH REPORT ===")
                appendLine()
                appendLine("Thread: ${thread.name}")
                appendLine("Time: ${System.currentTimeMillis()}")
                appendLine()
                appendLine("Exception: ${throwable.javaClass.name}")
                appendLine("Message: ${throwable.message}")
                appendLine()
                appendLine("=== STACK TRACE ===")
                appendLine()
                append(sw.toString())
            }
            
            // Launch CrashReportActivity
            val intent = Intent(app, CrashReportActivity::class.java).apply {
                putExtra(EXTRA_CRASH_INFO, crashInfo)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
                addFlags(Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
            }
            
            app.startActivity(intent)
            
            // Give time for the activity to start
            Thread.sleep(500)
            
        } catch (e: Exception) {
            // If our crash handler fails, fall back to default
            defaultHandler?.uncaughtException(thread, throwable)
        } finally {
            // Kill the process
            Process.killProcess(Process.myPid())
            exitProcess(1)
        }
    }
}
