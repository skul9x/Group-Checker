package com.example.groupchecker

import android.app.Application

/**
 * Application class to initialize global components.
 * Sets up the GlobalCrashHandler to catch all uncaught exceptions.
 */
class GroupCheckerApp : Application() {
    
    override fun onCreate() {
        super.onCreate()
        
        // Initialize Global Crash Handler
        GlobalCrashHandler.init(this)
    }
}
