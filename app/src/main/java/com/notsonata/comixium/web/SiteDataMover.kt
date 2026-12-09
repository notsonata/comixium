package com.notsonata.comixium.web

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.content.edit
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import java.io.ByteArrayInputStream
import kotlin.coroutines.resume

/**
 * Keeps the site's own data with the domain the app uses. The WebView keeps a site's storage and
 * cookies per domain, so on another domain comix would start over: signed out of nothing, but with
 * its settings, reader choices, search history and recently viewed list gone (and in spice mode's
 * profile, the same for its pages). Before a profile's first page opens on a new domain, its data
 * is copied over from the domain that profile last used:
 *
 * - The page storage is made the same as there (only when there is some: an empty one is never
 *   copied over a full one).
 * - The cookies (the login) come along only if the new domain has none of its own, so a login made
 *   there is never replaced. Cloudflare's own cookies stay with their domain.
 *
 * Both are read from a blank page the app answers itself on each domain, so this works offline and
 * from a domain that's down.
 */
class SiteDataMover(private val app: Context, private val prefs: SharedPreferences) {

    private val main = Handler(Looper.getMainLooper())

    private class Move(val to: String, val then: MutableList<() -> Unit>)

    /** Moves running, per profile. */
    private val moves = HashMap<String, Move>()

    /** The domain [profile]'s data is on (null: the app's own profile). */
    fun domainOf(profile: String?): String? = prefs.getString(key(profile), null)

    /** First run of this version: the data is where the app has always been. */
    fun adopt(domain: String, profiles: List<String?>) {
        prefs.edit { profiles.forEach { p -> if (!prefs.contains(key(p))) putString(key(p), domain) } }
    }

    /** Runs [then] once [profile]'s data is on [domain]: now, if it's there. Main thread. */
    fun whenOn(profile: String?, domain: String, then: () -> Unit) {
        val from = domainOf(profile)
        if (from == null) { prefs.edit { putString(key(profile), domain) }; then(); return }
        if (from == domain) { then(); return }
        val k = key(profile)
        val running = moves[k]
        if (running != null) {
            // Another move first, then on from there.
            if (running.to == domain) running.then += then else running.then += { whenOn(profile, domain, then) }
            return
        }
        val move = Move(domain, mutableListOf(then))
        moves[k] = move
        copy(profile, from, domain) {
            prefs.edit { putString(k, domain) }
            moves.remove(k)
            move.then.forEach { it() }
        }
    }

    /** [whenOn], waiting. */
    suspend fun awaitOn(profile: String?, domain: String) = suspendCancellableCoroutine { c ->
        main.post { whenOn(profile, domain) { if (c.isActive) c.resume(Unit) } }
    }

    /** True while a move is running (the picker shows it). */
    val moving: Boolean get() = moves.isNotEmpty()

    @SuppressLint("SetJavaScriptEnabled")
    private fun copy(profile: String?, from: String, to: String, done: () -> Unit) {
        val keepLogin = runCatching { moveCookies(profile, from, to) }.getOrDefault(true)
        val wv = runCatching { WebView(app) }.getOrNull() ?: return done()
        var finished = false
        lateinit var timeout: Runnable
        val end = {
            if (!finished) {
                finished = true
                main.removeCallbacks(timeout)
                finish(wv, done)
            }
        }
        // Given up on: the pages open anyway (better than not at all).
        timeout = Runnable { Log.w(TAG, "moving site data from $from to $to timed out"); end() }
        main.postDelayed(timeout, TIMEOUT_MS)
        if (profile != null && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            runCatching { WebViewCompat.setProfile(wv, profile) }.onFailure { end(); return }
        }
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        wv.settings.allowFileAccess = false
        wv.settings.allowContentAccess = false
        var data: String? = null
        wv.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse = blank(request)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

            override fun onPageFinished(view: WebView, url: String) {
                if (finished) return
                when (Site.hostOf(url)) {
                    from -> if (data == null) view.evaluateJavascript(READ) { v ->
                        data = v ?: "null"
                        val o = runCatching { JSONObject(data!!) }.getOrNull()
                        // Nothing kept there: leave the new domain's data as it is.
                        if (o == null || o.length() == 0) end() else view.loadUrl(page(to))
                    }
                    to -> view.evaluateJavascript("($WRITE)($data, $keepLogin)") { end() }
                }
            }

            // Never take the app down with it.
            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                end()
                return true
            }
        }
        wv.loadUrl(page(from))
    }

    /** [profile]'s page storage on [domain] (key -> value), read offline like a move; null if it can't be read. Main thread. */
    suspend fun read(profile: String?, domain: String): JSONObject? = suspendCancellableCoroutine { c ->
        visit(profile, domain, READ) { v -> if (c.isActive) c.resume(v?.let { runCatching { JSONObject(it) }.getOrNull() }) }
    }

    /** Adds [data] to [profile]'s page storage on [domain], replacing the same keys; the login stays. Main thread. */
    suspend fun merge(profile: String?, domain: String, data: JSONObject): Boolean = suspendCancellableCoroutine { c ->
        visit(profile, domain, "($MERGE)($data)") { v -> if (c.isActive) c.resume(v == "1") }
    }

    /** Opens the blank page on [domain] in [profile], runs [js] there and hands back its result. */
    @SuppressLint("SetJavaScriptEnabled")
    private fun visit(profile: String?, domain: String, js: String, done: (String?) -> Unit) {
        val wv = runCatching { WebView(app) }.getOrNull() ?: return done(null)
        var finished = false
        lateinit var timeout: Runnable
        val end = { v: String? ->
            if (!finished) {
                finished = true
                main.removeCallbacks(timeout)
                finish(wv) { done(v) }
            }
        }
        timeout = Runnable { end(null) }
        main.postDelayed(timeout, TIMEOUT_MS)
        if (profile != null) {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) return end(null)
            runCatching { WebViewCompat.setProfile(wv, profile) }.onFailure { return end(null) }
        }
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        wv.settings.allowFileAccess = false
        wv.settings.allowContentAccess = false
        wv.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse = blank(request)
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
            override fun onPageFinished(view: WebView, url: String) {
                if (!finished && Site.hostOf(url) == domain) view.evaluateJavascript(js) { end(it) }
            }

            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                end(null)
                return true
            }
        }
        wv.loadUrl(page(domain))
    }

    private fun blank(request: WebResourceRequest): WebResourceResponse =
        if (request.isForMainFrame) {
            WebResourceResponse("text/html", "utf-8", 200, "OK", mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(BLANK))
        } else {
            WebResourceResponse("text/plain", "utf-8", 204, "No Content", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        }

    private fun finish(wv: WebView, done: () -> Unit) {
        main.post {
            runCatching { wv.stopLoading(); wv.destroy() }
            done()
        }
    }

    /**
     * Copies the login cookies to [to] if it has none of its own; returns whether [to] keeps its
     * own login (then its own record of who is signed in stays too).
     */
    private fun moveCookies(profile: String?, from: String, to: String): Boolean {
        val cm = cookieManagerFor(profile)
        val mine = siteCookies(cm.getCookie("https://$to"))
        if (mine.isNotEmpty()) return true
        val theirs = siteCookies(cm.getCookie("https://$from"))
        theirs.forEach { c -> cm.setCookie("https://$to", "$c; Path=/; Secure") }
        if (theirs.isNotEmpty()) cm.flush()
        return false
    }

    private fun key(profile: String?) = if (profile == null) KEY else "${KEY}_$profile"

    companion object {
        private const val TAG = "SiteDataMover"
        private const val KEY = "site_data_domain"
        private const val TIMEOUT_MS = 8_000L

        private val BLANK = "<!doctype html><meta charset=utf-8><title></title>".toByteArray()

        /** A path no page of the site uses: the app answers it with a blank page. */
        internal fun page(domain: String) = "https://$domain/__comixium__/site-data"

        /** Cookies that belong to Cloudflare's check of one domain, not to the site. */
        private val CLOUDFLARE = Regex("^(cf_|__cf|_cfuvid)", RegexOption.IGNORE_CASE)

        /** The site's own "name=value" cookies from a CookieManager string. */
        internal fun siteCookies(header: String?): List<String> =
            header.orEmpty().split(';').map { it.trim() }
                .filter { it.indexOf('=') > 0 && !CLOUDFLARE.containsMatchIn(it.substringBefore('=')) }

        /** Everything in the page storage, as an object. */
        private const val READ =
            "(function(){var o={};for(var i=0;i<localStorage.length;i++){var k=localStorage.key(i);o[k]=localStorage.getItem(k);}return o;})()"

        /** Sets every key of [d] (a backup's, which never has the login). */
        private const val MERGE =
            "function(d){if(!d)return 0;for(var k in d){if(k!=='auth'&&Object.prototype.hasOwnProperty.call(d,k))localStorage.setItem(k,String(d[k]));}return 1;}"

        /** Makes the page storage the same as [d]; keeps this domain's own login record if asked. */
        private const val WRITE =
            "function(d,keepLogin){if(!d)return 0;var a=localStorage.getItem('auth');localStorage.clear();" +
                "for(var k in d){if(Object.prototype.hasOwnProperty.call(d,k))localStorage.setItem(k,d[k]);}" +
                "if(keepLogin){if(a===null)localStorage.removeItem('auth');else localStorage.setItem('auth',a);}" +
                "return 1;}"
    }
}
