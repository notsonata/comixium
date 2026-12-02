package com.notsonata.comixium.web

import android.content.SharedPreferences
import androidx.core.content.edit
import org.json.JSONObject

/**
 * The app's copy of the site's settings (localStorage `settings_v2`: content filter, content
 * preferences, theme, home sections), one per mode. WebView writes page storage to disk with a
 * delay, so a change made shortly before the app is closed could be lost; the page script sends
 * every change here (`siteSettings`) and gets the copy back at start (`window.__cxSite`), putting it
 * back in when storage turns out older (see comixium.js, "The site's settings").
 */
class SiteSettingsCopy(private val prefs: SharedPreferences) {

    /** For the start of a page: `{"value": "...", "rev": n, "marks": {...}}`, or `null`. */
    fun forPage(spice: Boolean): String = prefs.getString(key(spice), null)?.takeIf { parse(it) != null } ?: "null"

    /**
     * A change from a page: kept if it's newer than the copy. [value] must be the site's settings
     * (a JSON object with `state`); [marks] are spice mode's notes of what it applied.
     */
    fun save(spice: Boolean, value: String, rev: Long, marks: JSONObject?): Boolean {
        if (rev <= 0 || value.length > MAX_CHARS) return false
        val state = runCatching { JSONObject(value).optJSONObject("state") }.getOrNull() ?: return false
        if (state.length() == 0) return false
        val known = prefs.getString(key(spice), null)?.let(::parse)
        if (known != null && known.optLong("rev") >= rev) return false
        val m = JSONObject()
        marks?.keys()?.forEach { k -> if (k in MARKS) marks.optString(k, "").takeIf { it.isNotEmpty() && marks.opt(k) is String }?.let { m.put(k, it) } }
        prefs.edit { putString(key(spice), JSONObject().put("value", value).put("rev", rev).put("marks", m).toString()) }
        return true
    }

    fun clear(spice: Boolean) = prefs.edit { remove(key(spice)) }

    private fun parse(raw: String): JSONObject? = runCatching { JSONObject(raw) }.getOrNull()
        ?.takeIf { it.optLong("rev") > 0 && it.opt("value") is String }

    companion object {
        const val MAIN_KEY = "site_settings"
        /** Cleared with spice mode's data (SpiceMode.clearAll). */
        const val SPICE_KEY = "spice_site_settings"
        private const val MAX_CHARS = 256 * 1024
        private val MARKS = setOf("comixium.spiceRatings", "comixium.spiceTheme")
        private fun key(spice: Boolean) = if (spice) SPICE_KEY else MAIN_KEY
    }
}
