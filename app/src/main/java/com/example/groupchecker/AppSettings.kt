package com.example.groupchecker

import android.content.Context
import android.content.SharedPreferences

/**
 * App settings manager using SharedPreferences.
 * Stores scroll percentages and other configurable values.
 */
object AppSettings {
    private const val PREFS_NAME = "group_checker_settings"
    private const val KEY_BIG_SCROLL = "big_scroll_percent"
    private const val KEY_SMALL_SCROLL = "small_scroll_percent"
    
    // Default values (as percentages 1-100)
    const val DEFAULT_BIG_SCROLL = 25
    const val DEFAULT_SMALL_SCROLL = 5
    
    private fun getPrefs(context: Context): SharedPreferences {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
    
    /**
     * Get Big Scroll percentage (for moving to next post after capture).
     * Returns value as 1-100 integer.
     */
    fun getBigScroll(context: Context): Int {
        return getPrefs(context).getInt(KEY_BIG_SCROLL, DEFAULT_BIG_SCROLL)
    }
    
    /**
     * Get Small Scroll percentage (for precise footer positioning).
     * Returns value as 1-100 integer.
     */
    fun getSmallScroll(context: Context): Int {
        return getPrefs(context).getInt(KEY_SMALL_SCROLL, DEFAULT_SMALL_SCROLL)
    }
    
    /**
     * Get Big Scroll as float (0.01 - 1.0) for use in scroll calculations.
     */
    fun getBigScrollFloat(context: Context): Float {
        return getBigScroll(context) / 100f
    }
    
    /**
     * Get Small Scroll as float (0.01 - 1.0) for use in scroll calculations.
     */
    fun getSmallScrollFloat(context: Context): Float {
        return getSmallScroll(context) / 100f
    }
    
    /**
     * Save Big Scroll percentage.
     * @param value Percentage as integer (1-100)
     */
    fun setBigScroll(context: Context, value: Int) {
        getPrefs(context).edit().putInt(KEY_BIG_SCROLL, value.coerceIn(1, 100)).apply()
    }
    
    /**
     * Save Small Scroll percentage.
     * @param value Percentage as integer (1-100)
     */
    fun setSmallScroll(context: Context, value: Int) {
        getPrefs(context).edit().putInt(KEY_SMALL_SCROLL, value.coerceIn(1, 100)).apply()
    }
    
    /**
     * Save both scroll settings at once.
     */
    fun saveSettings(context: Context, bigScroll: Int, smallScroll: Int) {
        getPrefs(context).edit()
            .putInt(KEY_BIG_SCROLL, bigScroll.coerceIn(1, 100))
            .putInt(KEY_SMALL_SCROLL, smallScroll.coerceIn(1, 100))
            .apply()
    }
}
