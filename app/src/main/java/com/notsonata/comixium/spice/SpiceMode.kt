package com.notsonata.comixium.spice

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.webkit.CookieManager
import android.webkit.WebSettings
import com.notsonata.comixium.web.cookieManagerFor
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewFeature
import com.notsonata.comixium.offline.ChapterLink
import com.notsonata.comixium.web.Site
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Spice mode: a private session for adult titles. It runs the site in its own WebView profile (its
 * own login, storage, cache and site settings: the normal ones are never touched), with the content
 * filter set to adult titles and a rosy theme, and, while private (the default), signed out of
 * comix: what's read and saved stays in the app ([SpiceData]), only on this phone.
 */
class SpiceMode(private val app: Context, private val prefs: SharedPreferences) {

    /** Who the spice profile is on comix. */
    enum class Account(val id: String) {
        /** Signed out: reading and saving stay in the app. */
        PRIVATE("private"),
        /** The app's own comix login, copied in: everything goes to that account. */
        MAIN("main"),
        /** Another comix account, logged into in spice mode only. */
        SEPARATE("separate");

        companion object { fun of(id: String?) = entries.firstOrNull { it.id == id } ?: PRIVATE }
    }

    // --- Settings -----------------------------------------------------------------------------
    var remember by mutableStateOf(prefs.getBoolean(K_REMEMBER, false)); private set
    /** "Adult only": the site's erotica and pornographic ratings (true), or every rating. */
    var adultOnly by mutableStateOf(prefs.getString(K_RATINGS, "adult") != "all"); private set
    var theme by mutableStateOf(prefs.getBoolean(K_THEME, true)); private set
    var accent by mutableStateOf(prefs.getString(K_ACCENT, null)?.takeIf { HEX.matches(it) } ?: ACCENTS[0].second); private set
    var account by mutableStateOf(Account.of(prefs.getString(K_ACCOUNT, null))); private set
    /** Ask for the phone's screen lock (PIN, pattern, fingerprint...) before turning it on. */
    var lock by mutableStateOf(prefs.getBoolean(K_LOCK, false)); private set
    /**
     * Screenshots (and screen recording) allowed while on. Off: they're blocked (FLAG_SECURE), which
     * also blanks the app in recent apps. Turning off "Hide from recent apps" in 2.0.0-beta.1 allowed
     * them, so that choice carries over.
     */
    var allowScreenshots by mutableStateOf(prefs.getBoolean(K_SHOTS, prefs.contains(K_HIDE) && !prefs.getBoolean(K_HIDE, true))); private set
    /** Blank in recent apps while on (with screenshots allowed, only on Android 13 and later). */
    var hideRecents by mutableStateOf(prefs.getBoolean(K_HIDE, true)); private set
    /** A toggle in the top bar, besides the one in More. */
    var topBarIcon by mutableStateOf(prefs.getBoolean(K_TOPBAR, false)); private set

    val private: Boolean get() = account == Account.PRIVATE

    /** Needs WebView profiles (Android System WebView 123 or newer). */
    val supported: Boolean get() = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

    // --- State --------------------------------------------------------------------------------
    var on by mutableStateOf(false); private set
    /** Bumped when spice pages have to start over (a setting they load with changed). */
    var generation by mutableIntStateOf(0); private set

    val store = SpiceStore(File(app.filesDir, "spice"))
    var data by mutableStateOf(SpiceData()); private set

    /** The engine closes spice pages (and downloads pause) when this says so. */
    var onSwitch: ((on: Boolean) -> Unit)? = null
    /** Spice pages start over (settings they load with changed). */
    var onRestart: (() -> Unit)? = null
    /** Pages showing spice data should be told again. */
    var onData: (() -> Unit)? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    init {
        scope.launch { data = withContext(Dispatchers.IO) { store.load() } }
    }

    /** At launch: back on if it's remembered as on (the lock, if any, is asked by the UI first). */
    val resumeOnLaunch: Boolean get() = supported && remember && prefs.getBoolean(K_WAS_ON, false)

    /**
     * The site's own record of who is signed in (its "auth" store in the page's storage), read from
     * an app page when spice mode starts on "Your comix account": copied in with the cookies.
     */
    var mainAuthStore: String? = null

    fun turnOn() {
        if (!supported || on) return
        if (account == Account.MAIN) copyMainSession()
        on = true
        prefs.edit { putBoolean(K_WAS_ON, true) }
        onSwitch?.invoke(true)
    }

    fun turnOff() {
        if (!on) return
        on = false
        prefs.edit { putBoolean(K_WAS_ON, false) }
        onSwitch?.invoke(false)
    }

    fun updateRemember(v: Boolean) { remember = v; prefs.edit { putBoolean(K_REMEMBER, v) } }
    fun updateAdultOnly(v: Boolean) { adultOnly = v; prefs.edit { putString(K_RATINGS, if (v) "adult" else "all") }; restart() }
    fun updateTheme(v: Boolean) { theme = v; prefs.edit { putBoolean(K_THEME, v) }; restart() }
    fun updateAccent(hex: String) { if (HEX.matches(hex)) { accent = hex; prefs.edit { putString(K_ACCENT, hex) }; restart() } }
    fun updateLock(v: Boolean) { lock = v; prefs.edit { putBoolean(K_LOCK, v) } }
    fun updateHideRecents(v: Boolean) { hideRecents = v; prefs.edit { putBoolean(K_HIDE, v) } }
    fun updateAllowScreenshots(v: Boolean) { allowScreenshots = v; prefs.edit { putBoolean(K_SHOTS, v) } }
    fun updateTopBarIcon(v: Boolean) { topBarIcon = v; prefs.edit { putBoolean(K_TOPBAR, v) } }

    /**
     * Who spice mode is on comix. Leaving an account signs the spice profile out (its cookies and
     * site storage go), so nothing of it is left behind; your comix account is copied in fresh.
     */
    fun updateAccount(a: Account) {
        if (a == account) return
        account = a
        prefs.edit { putString(K_ACCOUNT, a.id) }
        signOut()
        if (a == Account.MAIN) copyMainSession()
        restart()
    }

    private fun restart() {
        if (!on) return
        generation++
        onRestart?.invoke()
    }

    // --- The spice profile --------------------------------------------------------------------
    private fun profile() = if (supported) runCatching { ProfileStore.getInstance().getOrCreateProfile(PROFILE) }.getOrNull() else null

    /** The app's comix login, into the spice profile (for "Your comix account"). */
    private fun copyMainSession() {
        val spice = profile()?.cookieManager ?: return
        val main = CookieManager.getInstance()
        for (d in Site.known) {
            val url = "https://$d"
            main.getCookie(url)?.split(';')?.map { it.trim() }?.filter { it.contains('=') }?.forEach { c ->
                spice.setCookie(url, "$c; Path=/; Secure")
            }
        }
        spice.flush()
    }

    /** Signs the spice profile out: its cookies and site storage go. */
    private fun signOut() {
        val p = profile() ?: return
        runCatching { p.cookieManager.removeAllCookies(null); p.cookieManager.flush() }
        runCatching { p.webStorage.deleteAllData() }
    }

    // --- What pages need to know --------------------------------------------------------------

    /** Prepended to the page script in spice pages: the site settings to start with (comixium.js). */
    fun startConfig(): String = JSONObject()
        .put("ratings", JSONArray(if (adultOnly) listOf("erotica", "pornographic") else listOf("safe", "suggestive", "erotica", "pornographic")))
        .put("theme", if (theme) JSONObject().put("bg", BASE_BG).put("text", BASE_TEXT).put("accent", accent) else JSONObject.NULL)
        .put("private", private)
        .put("auth", if (account == Account.MAIN) mainAuthStore ?: JSONObject.NULL else JSONObject.NULL)
        .toString()

    /** For a page showing [path]: whether its series is saved, its chapters read, where to continue. */
    fun pageCall(path: String): String? {
        val slug = ChapterLink.seriesSlugOf(path) ?: return null
        val d = data
        val last = d.lastRead(slug)
        val o = JSONObject()
            .put("series", SpiceData.keyOf(slug))
            .put("saved", d.isSaved(slug))
            .put("read", JSONArray(d.readIn(slug).toList()))
            .put("last", last?.let { JSONObject().put("path", it.resumePath).put("label", it.label).put("page", it.page).put("pages", it.pages) } ?: JSONObject.NULL)
        return "window.__comixium && window.__comixium.setSpice && window.__comixium.setSpice($o)"
    }

    // --- Messages from spice pages ------------------------------------------------------------
    fun onSave(slug: String, title: String, cover: String, saved: Boolean) {
        change {
            if (saved) it.save(SpiceData.Saved(slug, title, cover, System.currentTimeMillis())) else it.unsave(slug)
        }
        if (saved) fetchCover(slug, cover)
    }

    fun onRead(slug: String, title: String, cover: String, chapter: String, label: String, page: Int, pages: Int) {
        change { it.record(SpiceData.Read(slug, title, cover, chapter, label, page.coerceAtLeast(1), pages.coerceAtLeast(0), System.currentTimeMillis())) }
        fetchCover(slug, cover)
    }

    fun onReadEnd(link: ChapterLink) = change { it.markRead(link.seriesSlug, link.chapterId) }

    fun forget(slug: String) = change { it.forget(slug) }

    fun unsave(slug: String) = change { it.unsave(slug) }

    /** Everything spice mode kept: reading, library, covers, and the spice profile itself. */
    fun clearAll() {
        data = SpiceData()
        prefs.edit { remove(com.notsonata.comixium.web.SiteSettingsCopy.SPICE_KEY) }
        scope.launch(Dispatchers.IO) { store.clear() }
        signOut()
        onData?.invoke()
        restart()
    }

    fun exportJson(): String = data.toJson()

    /** Adds a file made by [exportJson]; false if it isn't one. */
    fun importJson(json: String): Boolean {
        val other = SpiceData.fromJson(json) ?: return false
        change { it.merge(other) }
        other.library.forEach { fetchCover(it.slug, it.cover) }
        return true
    }

    private fun change(f: (SpiceData) -> SpiceData) {
        val next = f(data)
        if (next == data) return
        data = next
        scope.launch(Dispatchers.IO) { runCatching { store.write(next) } }
        onData?.invoke()
    }

    // --- Covers, kept beside the data so the lists work offline -------------------------------
    var coversVersion by mutableIntStateOf(0); private set

    private val userAgent by lazy { runCatching { WebSettings.getDefaultUserAgent(app) }.getOrDefault("Mozilla/5.0 (Linux; Android)") }

    private fun fetchCover(slug: String, cover: String) {
        if (!cover.startsWith("https://")) return
        // On the domain in use (the page may have been on one comix has since left).
        val url = if (Site.isSiteUrl(cover)) Site.swapDomain(cover, Site.current) else cover
        val file = store.coverFile(slug)
        if (file.isFile) return
        // Covers are on comix itself, behind its Cloudflare check: with the spice profile's cookies.
        val cookies = if (Site.isSiteUrl(url)) runCatching { cookieManagerFor(PROFILE).getCookie(url) }.getOrNull() else null
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val c = (URL(url).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 10_000
                        readTimeout = 15_000
                        setRequestProperty("User-Agent", userAgent)
                        setRequestProperty("Accept", "image/*")
                        if (cookies != null) setRequestProperty("Cookie", cookies)
                    }
                    try {
                        if (c.responseCode != 200 || c.contentType?.startsWith("image/") != true) return@runCatching false
                        val bytes = c.inputStream.use { it.readBytes() }
                        if (bytes.size > 4 * 1024 * 1024) return@runCatching false
                        file.parentFile?.mkdirs()
                        file.writeBytes(bytes)
                        true
                    } finally { c.disconnect() }
                }.getOrDefault(false)
            }
            if (ok) coversVersion++
        }
    }

    /** A title's cover, small, or null. Call off the main thread. */
    fun cover(slug: String): Bitmap? = runCatching {
        val f = store.coverFile(slug).takeIf { it.isFile } ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 160) sample *= 2
        BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()

    companion object {
        const val PROFILE = "spice"
        const val BASE_BG = "#22282a"
        const val BASE_TEXT = "#c8d4d8"
        val HEX = Regex("^#[0-9a-fA-F]{6}$")
        /** Accents to pick from; the first is the default. */
        val ACCENTS = listOf("Rose" to "#f2627b", "Ruby" to "#e0455f", "Coral" to "#ff7f6e", "Magenta" to "#e35bb0")

        private const val K_REMEMBER = "spice_remember"
        private const val K_WAS_ON = "spice_was_on"
        private const val K_RATINGS = "spice_ratings"
        private const val K_THEME = "spice_theme"
        private const val K_ACCENT = "spice_accent"
        private const val K_ACCOUNT = "spice_account"
        private const val K_LOCK = "spice_lock"
        private const val K_HIDE = "spice_hide_recents"
        private const val K_SHOTS = "spice_screenshots"
        private const val K_TOPBAR = "spice_topbar"
    }
}
