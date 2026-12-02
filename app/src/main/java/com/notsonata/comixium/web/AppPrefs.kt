package com.notsonata.comixium.web

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit

/** App-wide page options applied by the page script (see setPrefs in comixium.js). */
class AppPrefs(private val prefs: SharedPreferences) {
    /** Touch-friendly fixes to the site's layout (comixium.css, html[data-cx-mobile]). Off = the site's own mobile web. */
    var mobileOptimizations by mutableStateOf(prefs.getBoolean(KEY_MOBILE, true))
        private set
    var homeAnnouncements by mutableStateOf(prefs.getBoolean(KEY_ANNOUNCE, true))
        private set
    var homeShareBar by mutableStateOf(prefs.getBoolean(KEY_SHARE, true))
        private set
    /**
     * Titles per row in the site's title grids (the site shows 2 on phones): the home page's carousels
     * and Latest Updates, and grid view in Browse, the library, groups and collections.
     */
    var gridColumns by mutableStateOf(prefs.getInt(KEY_GRID_COLUMNS, 2).coerceIn(GRID_COLUMNS))
        private set

    /** The predictive-back preview (page shrinks and follows the swipe). App-only, not sent to pages. */
    var backAnimation by mutableStateOf(prefs.getBoolean(KEY_BACK_ANIM, true))
        private set
    /** How fast the page settles after a back swipe: one of [BACK_SPEEDS]. */
    var backSpeed by mutableStateOf(prefs.getString(KEY_BACK_SPEED, null)?.takeIf { it in BACK_SPEEDS } ?: "normal")
        private set

    /** Set when announcements are switched back on, so ones dismissed with ✕ return too. */
    private var clearDismissed = false

    fun updateMobileOptimizations(on: Boolean) { mobileOptimizations = on; prefs.edit { putBoolean(KEY_MOBILE, on) } }
    fun updateHomeAnnouncements(on: Boolean) {
        if (on && !homeAnnouncements) clearDismissed = true
        homeAnnouncements = on
        prefs.edit { putBoolean(KEY_ANNOUNCE, on) }
    }
    fun updateHomeShareBar(on: Boolean) { homeShareBar = on; prefs.edit { putBoolean(KEY_SHARE, on) } }
    fun updateGridColumns(n: Int) {
        if (n !in GRID_COLUMNS) return
        gridColumns = n
        prefs.edit { putInt(KEY_GRID_COLUMNS, n) }
    }
    fun updateBackAnimation(on: Boolean) { backAnimation = on; prefs.edit { putBoolean(KEY_BACK_ANIM, on) } }
    fun updateBackSpeed(v: String) {
        if (v !in BACK_SPEEDS) return
        backSpeed = v
        prefs.edit { putString(KEY_BACK_SPEED, v) }
    }

    /** Milliseconds the page takes to settle once a back swipe is released. */
    val backSettleMillis: Int get() = when (backSpeed) { "fast" -> 60; "slow" -> 220; else -> 90 }

    fun pageScriptFields(): String {
        val clear = clearDismissed
        clearDismissed = false
        return "mobile:$mobileOptimizations,announce:$homeAnnouncements,share:$homeShareBar,gridCols:'$gridColumns'" + if (clear) ",clearDismissed:true" else ""
    }

    companion object {
        val BACK_SPEEDS = listOf("fast", "normal", "slow")
        val GRID_COLUMNS = 2..5
        private const val KEY_BACK_ANIM = "back_animation"
        private const val KEY_BACK_SPEED = "back_speed"
        private const val KEY_MOBILE = "mobile_optimizations"
        private const val KEY_ANNOUNCE = "home_announcements"
        private const val KEY_SHARE = "home_share_bar"
        /** Named for the home page, where the setting started (2.0.0-beta.2); kept so the choice stays. */
        private const val KEY_GRID_COLUMNS = "home_columns"
    }
}
