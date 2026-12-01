package com.notsonata.comixium.alerts

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.webkit.WebViewClientCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.notsonata.comixium.web.AdBlocker
import com.notsonata.comixium.web.Site
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.ByteArrayInputStream

/**
 * New chapters of followed series, as phone notifications. comix already tracks them for signed-in
 * users (its header bell, "Comics" tab); its API only answers the site's own scripts, so a check
 * loads one light page of the site in a WebView nobody sees (no images, no ads), reads the bell's
 * unread items (assets/inject/alerts.js) and closes it. [BackgroundCheck] runs it every few hours,
 * only on a connection and when the battery isn't low; Android batches it with other apps' work.
 */
class ChapterAlerts(private val app: Context, private val prefs: SharedPreferences, private val adBlocker: AdBlocker) {

    data class Item(val title: String, val text: String, val time: String, val url: String, val poster: String) {
        /** Same notification on the site = same key (its address and wording). */
        val key: String get() = "$url|$text"
    }

    var enabled by mutableStateOf(prefs.getBoolean(KEY_ENABLED, true))
        private set
    /** Hours between checks. */
    var intervalHours by mutableStateOf(prefs.getInt(KEY_INTERVAL, 3).takeIf { it in INTERVALS } ?: 3)
        private set
    /** When the last check finished, and what it found ("2 new chapters", "Not signed in"). */
    var lastResult by mutableStateOf(prefs.getString(KEY_RESULT, "").orEmpty())
        private set

    fun updateEnabled(on: Boolean) { enabled = on; prefs.edit { putBoolean(KEY_ENABLED, on) } }
    fun updateInterval(h: Int) { if (h in INTERVALS) { intervalHours = h; prefs.edit { putInt(KEY_INTERVAL, h) } } }

    private val script: String by lazy { app.assets.open("inject/alerts.js").bufferedReader().use { it.readText() } }

    /** Runs one check on [domain] and returns the unread items not notified before. Main thread. */
    suspend fun check(domain: String): List<Item> {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return emptyList()
        val answer = CompletableDeferred<String>()
        val wv = create(answer)
        try {
            wv.loadUrl(Site.url(domain, PAGE))
            val json = withTimeoutOrNull(TIMEOUT_MS) { answer.await() } ?: run { note("Didn't finish"); return emptyList() }
            val o = runCatching { JSONObject(json) }.getOrNull() ?: return emptyList()
            when (o.optString("auth")) {
                "in" -> {}
                "out" -> {
                    // Later checks wait until a page says the user signed in again (WebEngine.lastSignedIn).
                    prefs.edit { putBoolean("signed_in", false) }
                    note("Not signed in")
                    return emptyList()
                }
                "check" -> { note("The site asked for a browser check"); return emptyList() }
                else -> { note("Couldn't read the site"); return emptyList() }
            }
            val arr = o.optJSONArray("items")
            val items = (0 until (arr?.length() ?: 0)).mapNotNull { i ->
                val x = arr?.optJSONObject(i) ?: return@mapNotNull null
                Item(x.optString("title"), x.optString("text"), x.optString("time"), x.optString("url").takeIf(Site::isSiteUrl).orEmpty(), x.optString("poster"))
                    .takeIf { it.text.isNotBlank() }
            }
            val seen = seen()
            val fresh = items.filter { it.key !in seen }
            remember(fresh)
            note(if (fresh.isEmpty()) "Nothing new" else "${fresh.size} new")
            return fresh
        } finally {
            wv.stopLoading()
            wv.destroy()
        }
    }

    private fun note(what: String) {
        lastResult = what
        prefs.edit { putString(KEY_RESULT, what); putLong(KEY_LAST, System.currentTimeMillis()) }
    }

    val lastChecked: Long get() = prefs.getLong(KEY_LAST, 0L)

    private fun seen(): Set<String> = prefs.getString(KEY_SEEN, "").orEmpty().split('\n').filter { it.isNotEmpty() }.toSet()

    private fun remember(items: List<Item>) {
        if (items.isEmpty()) return
        val all = prefs.getString(KEY_SEEN, "").orEmpty().split('\n').filter { it.isNotEmpty() } + items.map { it.key.replace('\n', ' ') }
        prefs.edit { putString(KEY_SEEN, all.takeLast(MAX_SEEN).joinToString("\n")) }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun create(answer: CompletableDeferred<String>): WebView {
        val wv = WebView(app)
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true // the site keeps the login state there
            loadsImagesAutomatically = false
            blockNetworkImage = true
            mediaPlaybackRequiresUserGesture = true
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(wv, script, Site.ORIGIN_RULES)
        }
        WebViewCompat.addWebMessageListener(wv, "ComixiumAlerts", Site.ORIGIN_RULES) { _, message, _, isMainFrame, _ ->
            if (isMainFrame) message.data?.let { answer.complete(it) }
        }
        wv.webViewClient = object : WebViewClientCompat() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                !(request.isForMainFrame && Site.isSiteUrl(request.url.toString()))

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url.toString()
                val accept = request.requestHeaders["Accept"] ?: request.requestHeaders["accept"]
                // Only the page, its scripts and the account's data are needed.
                if (adBlocker.shouldBlock(url, accept, request.isForMainFrame) || (accept != null && accept.startsWith("image/")) ||
                    url.substringBefore('?').let { it.endsWith(".woff2") || it.endsWith(".woff") }
                ) {
                    return WebResourceResponse("text/plain", "utf-8", 204, "No Content", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                }
                return null
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) && Site.isSiteUrl(url)) view.evaluateJavascript(script, null)
            }

            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                answer.complete("{}")
                return true
            }
        }
        return wv
    }

    companion object {
        val INTERVALS = listOf(1, 3, 6, 12)
        /** A light page of the site: it has the header bell and little else. */
        private const val PAGE = "/privacy"
        private const val TIMEOUT_MS = 60_000L
        private const val MAX_SEEN = 300
        private const val KEY_ENABLED = "alerts_enabled"
        private const val KEY_INTERVAL = "alerts_interval_h"
        private const val KEY_SEEN = "alerts_seen"
        private const val KEY_RESULT = "alerts_result"
        private const val KEY_LAST = "alerts_last"
    }
}
