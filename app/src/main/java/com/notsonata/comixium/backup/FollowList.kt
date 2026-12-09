package com.notsonata.comixium.backup

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.WebViewClientCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.notsonata.comixium.web.AdBlocker
import com.notsonata.comixium.web.Site
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Properties

/**
 * The comix account's follow list, as comix itself exports it (Import / Export / Sync on the
 * account page): CSV, the titles' links, and MyAnimeList XML. The account's list lives on comix's
 * servers, so a backup asks comix for it while comix is up, and keeps the last one it got on the
 * phone: a backup made while comix is down (or gone) still carries it, with its date.
 *
 * Exporting loads the account page in a WebView nobody sees (no images, no ads) and presses Export
 * for each format (assets/inject/export.js). It never changes anything on the account.
 */
class FollowList(private val app: Context, private val adBlocker: AdBlocker) {

    /** One export: when, whose (comix's display name), and the files by extension (csv, txt, xml). */
    class Export(val at: Long, val account: String, val files: Map<String, ByteArray>) {
        /** How many titles: the links file has one per line. */
        val titles: Int get() = files["txt"]?.toString(Charsets.UTF_8)?.lines()?.count { it.trim().startsWith("http") } ?: 0
    }

    sealed interface Result {
        data class Saved(val export: Export) : Result
        data object SignedOut : Result
        data class Failed(val why: String) : Result
    }

    private val script: String by lazy { app.assets.open("inject/export.js").bufferedReader().use { it.readText() } }

    private fun dir(profile: String?) = File(File(app.filesDir, "backup"), "follows-" + (profile ?: "app"))

    /** The last export kept for [profile] (null: the app's own), or null. */
    fun saved(profile: String?): Export? = runCatching {
        val d = dir(profile)
        val meta = Properties().apply { File(d, META).inputStream().use { load(it) } }
        val files = EXTENSIONS.mapNotNull { ext -> File(d, "manga-list.$ext").takeIf { it.isFile }?.let { ext to it.readBytes() } }.toMap()
        if (files.isEmpty()) null else Export(meta.getProperty("at").toLong(), meta.getProperty("account").orEmpty(), files)
    }.getOrNull()

    /** Asks comix for the list (main thread), and keeps it if it came. */
    suspend fun export(profile: String?, domain: String): Result {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        ) return Result.Failed("This phone's WebView is too old")
        val answer = CompletableDeferred<String>()
        val wv = runCatching { create(profile, answer) }.getOrNull() ?: return Result.Failed("Couldn't open comix")
        try {
            wv.loadUrl(Site.url(domain, PAGE))
            val json = withTimeoutOrNull(TIMEOUT_MS) { answer.await() } ?: return Result.Failed("comix didn't answer")
            val o = runCatching { JSONObject(json) }.getOrNull() ?: return Result.Failed("comix didn't answer")
            return when (o.optString("type")) {
                "signedOut" -> Result.SignedOut
                "files" -> {
                    val f = o.optJSONObject("files") ?: return Result.Failed("No list")
                    val files = mapOf("csv" to f.optString("csv"), "txt" to f.optString("txt"), "xml" to f.optString("mal"))
                        .filterValues { it.isNotEmpty() && it.length <= MAX_CHARS }
                        .mapValues { it.value.toByteArray() }
                    if (files.size < 3) return Result.Failed("comix sent an empty list")
                    val e = Export(System.currentTimeMillis(), o.optString("account").take(80), files)
                    withContext(Dispatchers.IO) { keep(profile, e) }
                    Result.Saved(e)
                }
                else -> Result.Failed(o.optString("why").ifBlank { "comix didn't answer" })
            }
        } finally {
            runCatching { wv.stopLoading(); wv.destroy() }
        }
    }

    private fun keep(profile: String?, e: Export) {
        val d = dir(profile)
        val tmp = File(d.parentFile, d.name + ".tmp")
        tmp.deleteRecursively()
        tmp.mkdirs()
        e.files.forEach { (ext, bytes) -> File(tmp, "manga-list.$ext").writeBytes(bytes) }
        Properties().apply {
            setProperty("at", e.at.toString())
            setProperty("account", e.account)
        }.let { p -> File(tmp, META).outputStream().use { p.store(it, null) } }
        d.deleteRecursively()
        if (!tmp.renameTo(d)) { tmp.copyRecursively(d, overwrite = true); tmp.deleteRecursively() }
    }

    /** Forgets [profile]'s kept list (its data was cleared). */
    fun forget(profile: String?) {
        dir(profile).deleteRecursively()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun create(profile: String?, answer: CompletableDeferred<String>): WebView {
        val wv = WebView(app)
        if (profile != null) {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) { wv.destroy(); error("no profiles") }
            WebViewCompat.setProfile(wv, profile)
        }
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
        WebViewCompat.addDocumentStartJavaScript(wv, script, Site.originRules)
        WebViewCompat.addWebMessageListener(wv, "ComixiumExport", Site.originRules) { _, message, _, isMainFrame, _ ->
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
                // Nothing on the account changes: only reading is let through.
                if (Site.isSiteUrl(url) && Site.pathOnly(url).startsWith("/api/") && !request.method.equals("GET", ignoreCase = true)) {
                    return WebResourceResponse("application/json", "utf-8", 200, "OK", emptyMap(), ByteArrayInputStream("{\"status\":\"ok\",\"result\":null}".toByteArray()))
                }
                return null
            }

            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                answer.complete("{\"type\":\"failed\",\"why\":\"The page crashed\"}")
                return true
            }
        }
        return wv
    }

    companion object {
        private const val PAGE = "/user?tab=backup"
        private const val META = "export.properties"
        private const val TIMEOUT_MS = 6 * 60 * 1000L
        private const val MAX_CHARS = 8 * 1024 * 1024
        val EXTENSIONS = listOf("csv", "txt", "xml")
    }
}
