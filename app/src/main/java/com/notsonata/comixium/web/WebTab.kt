package com.notsonata.comixium.web

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.MutableContextWrapper
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.webkit.WebResourceErrorCompat
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewClientCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.notsonata.comixium.BuildConfig
import com.notsonata.comixium.offline.ChapterLink
import com.notsonata.comixium.offline.OfflineServer
import java.io.ByteArrayInputStream

data class WebError(val url: String, val code: Int, val description: String, val isHttp: Boolean = false)

/**
 * One tab: a WebView with its own back stack, wrapped in a pull-to-refresh layout, plus the
 * observable state the native UI renders (title, progress, errors, reader/dialog flags).
 */
class WebTab(
    val key: String,
    /** Page this tab starts on and returns to when its bottom-bar item is tapped again; null = blank until told. */
    val startPath: String?,
    private val engine: WebEngine,
    /** Open downloaded chapters from disk even when online (the Downloaded screen's reader). */
    val preferOffline: Boolean = false,
    /** The WebView profile (spice mode's), or null for the app's own. */
    val profile: String? = null,
) {
    /** A spice mode tab: its own profile, login and site settings. */
    val spice: Boolean get() = profile != null

    var url by mutableStateOf<String?>(null)
        private set
    var title by mutableStateOf("")
        private set
    var progress by mutableIntStateOf(0)
        private set
    var loading by mutableStateOf(false)
        private set
    var canGoBack by mutableStateOf(false)
        private set
    var isReader by mutableStateOf(false)
        private set
    var dialogOpen by mutableStateOf(false)
    /** See [PageState.dialogSubpage]. */
    var dialogSubpage by mutableStateOf("")
        private set
    var error by mutableStateOf<WebError?>(null)
        private set
    /** Bumped whenever the WebView instance is replaced (after a renderer crash). */
    var generation by mutableIntStateOf(0)
        private set

    val isAtRoot: Boolean get() = startPath != null && Site.samePage(url, startPath)
    val displayTitle: String get() = PageTitle.of(url, title)
    val isCreated: Boolean get() = created

    private val main = Handler(Looper.getMainLooper())
    private val contextWrapper = MutableContextWrapper(null)
    /** The page on screen came from a download (so its chapter data must too: it matches that page's scripts). */
    @Volatile private var replaying = false
    /** The downloaded chapter this tab last reopened from the phone (see [reopenOffline]), so it happens once. */
    private var reopened: String? = null
    private var created = false
    private var clearHistoryOnLoad = false
    /** Path requested before the views existed (e.g. a More-screen link); loaded on attach. */
    private var pendingPath: String? = null
    /** A site helper (openLogin, openSettings...) to run once a page with the site header has loaded. */
    private var pendingAction: String? = null
    lateinit var webView: WebView
        private set
    lateinit var container: SwipeRefreshLayout
        private set

    /** Creates the views on first use, or re-targets them at a new activity. */
    fun attach(activity: Context) {
        contextWrapper.baseContext = activity
        if (created) return
        created = true
        container = SwipeRefreshLayout(contextWrapper).apply {
            setOnRefreshListener { reload() }
            setOnChildScrollUpCallback { _, _ -> !canPullToRefresh() }
        }
        installWebView()
        (pendingPath ?: startPath)?.let(::loadPath)
        pendingPath = null
    }

    /** Load [path] now, or as soon as the tab is first shown. Replaces the tab's history. */
    fun open(path: String) {
        if (!created) {
            pendingPath = path
            return
        }
        // Already showing it (More → Account settings twice): nothing to load.
        if (error == null && !loading && Site.samePage(url, path)) return
        clearHistoryOnLoad = true
        // Don't show the previous page while the new one loads (it looked like a load, then a reload):
        // a site page shows the next page's skeleton (comixium.js showSkeleton) until it's replaced;
        // anything else is hidden until the new page draws.
        if (url != null && Site.isSiteUrl(url) && error == null) {
            js("window.__comixium && window.__comixium.showSkeleton(${org.json.JSONObject.quote(path)})")
        } else if (url != null) {
            webView.alpha = 0f
        }
        loadPath(path)
    }

    /** Point the views at the application context so a destroyed activity isn't leaked. */
    fun detach(appContext: Context) {
        contextWrapper.baseContext = appContext
    }

    fun loadPath(path: String) {
        error = null
        requested = path
        go(Site.url(engine.domain, path))
    }

    fun loadUrl(url: String) {
        error = null
        if (Site.isSiteUrl(url)) requested = Site.pathOf(url)
        go(url)
    }

    /** The last page [Client.onPageStarted] sent to the domain in use, and when (it does it once). */
    private var guarded: String? = null
    private var guardedAt = 0L

    /**
     * In a sign-in the site started that comes back to it (comix's Connect MangaBaka / AniList): its
     * pages stay in this WebView, where comix's login is, until it's back on the site ([LinkPolicy]).
     */
    private var signingIn = false

    /** The site page this tab was last told to open (where it goes when its domain changes under it). */
    private var requested: String? = null
    /** Counts loads, so one waiting for the site's data is dropped when a newer one comes. */
    private var loads = 0

    /**
     * Loads [url]. A site page waits until the site's data is on its domain (see SiteDataMover):
     * otherwise the site would start there without the settings and history it keeps.
     */
    private fun go(url: String) {
        val n = ++loads
        val domain = Site.domainOf(Site.hostOf(url))
        if (domain == null) {
            webView.loadUrl(url)
            return
        }
        engine.siteData.whenOn(profile, domain) {
            if (!created || n != loads) return@whenOn
            refreshRules()
            webView.loadUrl(url)
        }
    }

    /** [url] on the domain the app uses now, if it's a site page on another one. */
    private fun onCurrentDomain(url: String): String =
        if (Site.isSiteUrl(url) && Site.domainOf(Site.hostOf(url)) != engine.domain) Site.swapDomain(url, engine.domain) else url

    /** The same page on [domain] (the app moved there). Tabs not shown yet open there anyway. */
    fun moveTo(domain: String) {
        if (!created) return
        val u = url
        val path = when {
            u != null && Site.isSiteUrl(u) && !Site.isMovePage(u) -> Site.pathOf(u)
            else -> requested ?: startPath ?: return
        }
        // The pages behind it are on the old domain.
        clearHistoryOnLoad = true
        error = null
        requested = path
        go(Site.url(domain, path))
    }

    /** Opens [path] fresh and runs a page-script helper (e.g. openSettings) once it has loaded. */
    fun openWithAction(path: String, action: String) {
        pendingAction = action
        open(path)
    }

    /** Navigate to [path] on top of the current history (deep links), now or once shown. */
    fun push(path: String) {
        if (!created) pendingPath = path else loadPath(path)
    }

    /** Bottom-bar reselect: scroll to top if already on the tab's start page, else go there fresh. */
    fun goRoot() {
        val root = startPath ?: return
        if (isAtRoot && error == null) {
            js("window.scrollTo({top:0,behavior:'smooth'})")
        } else {
            clearHistoryOnLoad = true
            loadPath(root)
        }
    }

    /**
     * Runs one of the page script's helpers (see comixium.js). Helpers that need the site header
     * (login, settings) can't work on reader pages, so the tab hops to the home page and runs it there.
     */
    fun siteAction(name: String) {
        js("window.__comixium ? window.__comixium.$name() : false") { result ->
            if (result != "true") {
                pendingAction = name
                loadPath("/")
            }
        }
    }

    fun reload() {
        val failed = error
        error = null
        val here = url
        when {
            failed != null -> go(onCurrentDomain(failed.url))
            // A page left on a domain the app has since moved from.
            here != null && onCurrentDomain(here) != here -> go(onCurrentDomain(here))
            else -> webView.reload()
        }
    }

    /** Back inside the page: closes a site dialog first, then goes to the previous page (see [BackStack]). */
    fun handleBack(): Boolean {
        if (dialogOpen) {
            js("window.__comixium && window.__comixium.closeDialog()")
            // From a view inside the site's settings, Back returns to the main view: still open.
            if (dialogSubpage.isNotEmpty()) dialogSubpage = "" else dialogOpen = false
            return true
        }
        val list = webView.copyBackForwardList()
        val target = backTarget(list)
        if (target >= 0) {
            val delta = target - list.currentIndex
            // Going back to another page loaded in full (not one the site redraws from its cache): the
            // page shows that page's skeleton until it's there (comixium.js prepareBack). Back goes
            // ahead once the page has answered, or after a moment if it doesn't.
            var gone = false
            val go = {
                if (!gone) {
                    gone = true
                    webView.goBackOrForward(delta)
                }
            }
            val to = list.getItemAtIndex(target)?.url.orEmpty()
            js("window.__comixium && window.__comixium.prepareBack($delta, ${org.json.JSONObject.quote(to)})") { go() }
            main.postDelayed({ go() }, BACK_WAIT_MS)
            return true
        }
        return false
    }

    private fun backTarget(list: android.webkit.WebBackForwardList = webView.copyBackForwardList()): Int =
        BackStack.target((0 until list.size).map { list.getItemAtIndex(it)?.url }, list.currentIndex)

    fun js(script: String, callback: ((String?) -> Unit)? = null) {
        if (!created) return
        webView.evaluateJavascript(script) { callback?.invoke(it) }
    }

    fun setBackgroundColor(argb: Int) {
        if (created) webView.setBackgroundColor(argb)
    }

    private var shown = true
    private var activityResumed = true

    /**
     * Hidden tabs pause their WebView (animations, video, rendering work) so the visible one has
     * the device to itself; the visible one pre-rasterizes offscreen tiles for smoother scrolling.
     */
    fun setShown(visible: Boolean) {
        if (!created || visible == shown) return
        shown = visible
        webView.settings.offscreenPreRaster = visible
        applyPause()
    }

    fun onPause() { activityResumed = false; applyPause() }
    fun onResume() { activityResumed = true; applyPause() }

    private var paused = false
    private fun applyPause() {
        if (!created) return
        val shouldPause = !(shown && activityResumed)
        if (shouldPause == paused) return
        paused = shouldPause
        if (shouldPause) webView.onPause() else webView.onResume()
    }

    private fun canPullToRefresh(): Boolean =
        error == null && !isReader && !dialogOpen && webView.scrollY <= 0

    @SuppressLint("SetJavaScriptEnabled")
    private fun installWebView() {
        val wv = WebView(contextWrapper)
        // Before anything loads: the profile can't change once the WebView is used.
        if (profile != null && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) WebViewCompat.setProfile(wv, profile)
        wv.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        wv.setBackgroundColor(engine.colors.bg.toArgb())
        // Keep the renderer at foreground priority while this tab is on screen.
        wv.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, true)
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = true
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
            useWideViewPort = true
            loadWithOverviewMode = false
            textZoom = 100
            // Pinch zoom is allowed by the WebView, but the site's viewport tag still disables it on
            // every page except chapters, where the page script relaxes it (see applyZoom).
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            offscreenPreRaster = shown
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(wv.settings, false)
        }
        // Back to a page loaded in full comes from memory when the WebView can keep it (pages the
        // site marks no-store usually can't; the page cache in comixium.js covers the rest).
        if (WebViewFeature.isFeatureSupported(WebViewFeature.BACK_FORWARD_CACHE)) {
            WebSettingsCompat.setBackForwardCacheEnabled(wv.settings, true)
        }
        wv.setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
            // blob:/data: downloads are handled in the page script (they can't be fetched from here).
            if (Site.schemeOf(url) == "http" || Site.schemeOf(url) == "https") {
                contextWrapper.baseContext?.let { Downloads.enqueue(it, url, userAgent, contentDisposition, mimetype) }
            }
        }
        wv.setOnLongClickListener {
            val hit = wv.hitTestResult
            val src = hit.extra
            val isImage = hit.type == WebView.HitTestResult.IMAGE_TYPE || hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
            if (isImage && engine.reader.longPressMenu && src != null && (Site.schemeOf(src) == "https" || Site.schemeOf(src) == "http")) {
                engine.services?.onImageLongPress(src, displayTitle.ifBlank { "comixium" })
                true
            } else {
                false
            }
        }
        cookieManagerFor(profile).apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(wv, true)
        }
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)

        val documentStart = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        pageScript = null
        rules = emptySet()
        register(wv)

        wv.webViewClient = Client(injectManually = !documentStart)
        wv.webChromeClient = Chrome()
        webView = wv
        container.addView(wv)
    }

    /** The domains the page script and its messages were allowed on (see [Site.originRules]). */
    private var rules: Set<String> = emptySet()
    private var pageScript: androidx.webkit.ScriptHandler? = null

    /** Lets the page script and its messages onto the domains the app knows now. */
    private fun register(wv: WebView) {
        val now = Site.originRules
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            pageScript?.remove()
            pageScript = WebViewCompat.addDocumentStartJavaScript(wv, engine.pageScriptFor(spice), now)
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            if (rules.isNotEmpty()) WebViewCompat.removeWebMessageListener(wv, "ComixiumNative")
            WebViewCompat.addWebMessageListener(wv, "ComixiumNative", now) { _, message, _, isMainFrame, _ ->
                if (isMainFrame) message.data?.let(::onMessage)
            }
        }
        rules = now
    }

    /** comix added a domain since this tab was made: its pages get the page script too. */
    private fun refreshRules() {
        if (Site.originRules != rules) runCatching { register(webView) }
    }

    private fun onMessage(json: String) {
        if (PageState.type(json) == "pref") {
            runCatching { org.json.JSONObject(json) }.getOrNull()?.let { engine.onPagePref(it.optString("key"), it.opt("value")) }
            return
        }
        if (spice && (PageState.type(json) == "spiceSave" || PageState.type(json) == "spiceRead")) {
            val o = runCatching { org.json.JSONObject(json) }.getOrNull() ?: return
            onSpiceMessage(o)
            return
        }
        if (PageState.type(json) == "siteSettings") {
            val o = runCatching { org.json.JSONObject(json) }.getOrNull() ?: return
            engine.siteSettings.save(spice, o.optString("value"), o.optLong("rev"), o.optJSONObject("marks"))
            return
        }
        if (PageState.type(json) == "image") {
            val o = runCatching { org.json.JSONObject(json) }.getOrNull() ?: return
            val src = o.optString("src").takeIf { Site.schemeOf(it) == "https" } ?: return
            engine.services?.onImageView(src, o.optString("title").take(200), o.optString("caption").take(100), profile)
            return
        }
        if (PageState.type(json) == "titleIds") {
            val o = runCatching { org.json.JSONObject(json) }.getOrNull() ?: return
            o.optJSONArray("items")?.let { engine.onTitleIds(spice, it) }
            return
        }
        if (PageState.type(json) == "tabRoot") {
            val o = runCatching { org.json.JSONObject(json) }.getOrNull() ?: return
            engine.tabRoot = WebEngine.TabRoot(this, o.optString("path").take(100))
            return
        }
        if (PageState.type(json) == "appTab") {
            val o = runCatching { org.json.JSONObject(json) }.getOrNull() ?: return
            o.optString("tab").takeIf { it == "library" || it == "history" }?.let { engine.tabRequest = it }
            return
        }
        if (PageState.type(json) == "chapterChoice") {
            val o = runCatching { org.json.JSONObject(json) }.getOrNull() ?: return
            engine.onChapterChoiceWanted(this, o.optString("path"))
            return
        }
        if (PageState.type(json) == "readEnd") {
            val o = runCatching { org.json.JSONObject(json) }.getOrNull() ?: return
            ChapterLink.parse(o.optString("path"))?.let { engine.onReadEnd(this, it) }
            return
        }
        if (PageState.type(json) == "downloadMany") {
            val o = runCatching { org.json.JSONObject(json) }.getOrNull() ?: return
            val slug = ChapterLink.seriesSlugOf(o.optString("path")) ?: return
            val arr = o.optJSONArray("groups")
            val groups = (0 until (arr?.length() ?: 0)).map { arr!!.optString(it) }.filter { it.isNotBlank() }.distinct()
            engine.onSeriesDownloadTap(
                WebEngine.SeriesDownloadOffer(slug, o.optString("series"), o.optString("cover"), groups, o.optString("current")),
            )
            return
        }
        if (PageState.type(json) == "download") {
            val o = runCatching { org.json.JSONObject(json) }.getOrNull() ?: return
            val link = ChapterLink.parse(o.optString("path")) ?: return
            engine.onDownloadTap(this, link, o.optString("series"), o.optString("label"), o.optString("group"), o.optString("cover"))
            return
        }
        PageDownload.parse(json)?.let { d ->
            contextWrapper.baseContext?.let { Downloads.saveBytes(it, d.name, d.mime, d.bytes) }
            return
        }
        val state = PageState.parse(json) ?: return
        if (state.title.isNotBlank()) title = state.title
        isReader = state.isReader || Site.isReaderUrl(state.url)
        dialogOpen = state.dialogOpen
        dialogSubpage = state.dialogSubpage
        engine.onPageState(this, state)
        js(engine.pagePrefsCall())
        pushDownloadStates()
        pushSpice()
        val action = pendingAction
        if (action != null && state.auth != AuthState.UNKNOWN) {
            pendingAction = null
            js("window.__comixium && window.__comixium.$action()")
        }
    }

    /** Spice mode's private reading: a title saved or unsaved, or the page reached in a chapter. */
    private fun onSpiceMessage(o: org.json.JSONObject) {
        val sm = engine.spice
        if (!sm.private) return
        val cover = o.optString("cover").takeIf { it.startsWith("https://") }.orEmpty()
        when (o.optString("t")) {
            "spiceSave" -> {
                val slug = ChapterLink.seriesSlugOf(o.optString("path")) ?: return
                sm.onSave(slug, o.optString("title"), cover, o.optBoolean("saved"))
            }
            "spiceRead" -> {
                val link = ChapterLink.parse(o.optString("path")) ?: return
                sm.onRead(link.seriesSlug, o.optString("title"), cover, link.path, o.optString("label"), o.optInt("page"), o.optInt("pages"))
            }
        }
    }

    /** Tells a spice page what spice mode keeps about its series. */
    fun pushSpice() {
        if (!created || !spice || !Site.isSiteUrl(url)) return
        engine.spice.pageCall(Site.pathOnly(url))?.let { js(it) }
    }

    /** Closes the tab for good (spice mode ending): its WebView goes. */
    fun destroy() {
        if (!created) return
        created = false
        (container.parent as? ViewGroup)?.removeView(container)
        runCatching {
            webView.stopLoading()
            webView.destroy()
        }
    }

    /** Tells a series or chapter page which of its chapters are downloaded or on their way. */
    fun pushDownloadStates() {
        if (!created || !Site.isSiteUrl(url)) return
        val slug = ChapterLink.seriesSlugOf(Site.pathOnly(url)) ?: return
        val states = org.json.JSONObject(engine.downloadsFor(this).pageStates(slug) as Map<*, *>)
        js("window.__comixium && window.__comixium.setDownloads($states)")
    }

    /** Renderer crashed or was killed for memory: swap in a fresh WebView at the same URL. */
    private fun recover() {
        val last = url
        container.removeView(webView)
        webView.destroy()
        installWebView()
        generation++
        if (last != null) go(onCurrentDomain(last)) else startPath?.let(::loadPath)
    }

    private fun openExternal(url: String) {
        val ctx = contextWrapper.baseContext ?: return
        val scheme = CustomTabColorSchemeParams.Builder()
            .setToolbarColor(engine.colors.bg.toArgb())
            .setNavigationBarColor(engine.colors.bg.toArgb())
            .build()
        val intent = CustomTabsIntent.Builder()
            .setDefaultColorSchemeParams(scheme)
            .setShowTitle(true)
            .build()
        if (ctx !is android.app.Activity) intent.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { intent.launchUrl(ctx, Uri.parse(url)) }
    }

    private fun openSystem(url: String) {
        val ctx = contextWrapper.baseContext ?: return
        val intent = runCatching {
            if (url.startsWith("intent:", ignoreCase = true)) {
                Intent.parseUri(url, Intent.URI_INTENT_SCHEME).apply {
                    // Never let a page target a specific (possibly non-exported) component.
                    component = null
                    selector = null
                    addCategory(Intent.CATEGORY_BROWSABLE)
                }
            } else {
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
            }
        }.getOrNull() ?: return
        if (ctx !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            ctx.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            intent.getStringExtra("browser_fallback_url")?.let { fallback ->
                if (Site.schemeOf(fallback) == "https") openExternal(fallback)
            }
        }
    }

    private inner class Client(private val injectManually: Boolean) : WebViewClientCompat() {

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val target = request.url.toString()
            if (request.isForMainFrame) {
                if (Site.isSiteUrl(target)) signingIn = false else if (LinkPolicy.startsSignIn(target)) signingIn = true
            }
            // A link to the site on another of its domains (an announcement, a shared link): opened on
            // the one in use, where the site's data is.
            if (request.isForMainFrame && onCurrentDomain(target) != target && !Site.isMovePage(target)) {
                val to = Site.domainOf(Site.hostOf(target))
                // The site itself sending its pages to another domain it uses: go along (for this session),
                // with the site's data. To one it has left: let it (sending it back would go round).
                if (!request.isRedirect || to in Site.active) {
                    if (request.isRedirect) engine.useForNow(to)
                    main.post { loadUrl(onCurrentDomain(target)) }
                    return true
                }
            }
            return when (val action = LinkPolicy.decide(target, request.hasGesture(), request.isForMainFrame, engine.adBlocker, signingIn)) {
                LinkAction.Internal -> false
                is LinkAction.External -> { openExternal(action.url); true }
                is LinkAction.System -> { openSystem(action.url); true }
                LinkAction.Block -> true
                LinkAction.GoogleInApp -> {
                    val ctx = contextWrapper.baseContext ?: return true
                    main.post { Toast.makeText(ctx, GOOGLE_IN_APP, Toast.LENGTH_LONG).show() }
                    true
                }
            }
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val target = request.url.toString()
            val mode = OfflineServer.Mode(online = engine.connectivity.online, preferOffline = preferOffline, replaying = replaying)
            val served = runCatching { engine.downloadsFor(this@WebTab).server.lookup(target, request.method, request.isForMainFrame, mode) }.getOrNull()
            if (request.isForMainFrame) replaying = served?.isPage == true
            if (served != null) {
                val stream = served.open()
                if (stream != null) {
                    val mime = served.type.substringBefore(';').trim()
                    val charset = Regex("charset=([^;]+)", RegexOption.IGNORE_CASE).find(served.type)?.groupValues?.get(1)?.trim()
                    return WebResourceResponse(mime, charset, 200, "OK", served.headers, stream)
                }
            }
            val accept = request.requestHeaders["Accept"] ?: request.requestHeaders["accept"]
            if (!engine.adBlocker.shouldBlock(target, accept, request.isForMainFrame)) return null
            return WebResourceResponse("text/plain", "utf-8", 204, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            loading = true
            // Back or Forward to a page from before the app moved to another domain: that page on this one.
            val here = onCurrentDomain(url)
            if (here != url && !Site.isMovePage(url) && !(here == guarded && System.currentTimeMillis() - guardedAt < GUARD_MS)) {
                guarded = here
                guardedAt = System.currentTimeMillis()
                view.stopLoading()
                main.post { loadUrl(here) }
                return
            }
            if (injectManually && Site.isSiteUrl(url)) view.evaluateJavascript(engine.pageScriptFor(spice), null)
        }

        override fun onPageCommitVisible(view: WebView, url: String) {
            view.alpha = 1f
        }

        override fun onPageFinished(view: WebView, url: String) {
            view.alpha = 1f
            loading = false
            container.isRefreshing = false
            if (clearHistoryOnLoad) {
                clearHistoryOnLoad = false
                view.clearHistory()
            }
            canGoBack = backTarget() >= 0
            if (injectManually && Site.isSiteUrl(url)) view.evaluateJavascript(engine.pageScriptFor(spice), null)
            if (error == null && Site.isSiteUrl(url)) engine.onLoadSucceeded(Site.hostOf(url))
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            this@WebTab.url = url
            // Back on the site (the sign-in done, or left with Back).
            if (Site.isSiteUrl(url)) signingIn = false
            // comix sent the page to its "we're moving" page: it's leaving this domain.
            if (Site.isMovePage(url)) main.post { engine.onMovePage(this@WebTab, url) }
            if (reopened != null && ChapterLink.parse(Site.pathOnly(url))?.path != reopened) reopened = null
            canGoBack = backTarget() >= 0
            isReader = Site.isReaderUrl(url)
            engine.onTabUrl()
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, err: WebResourceErrorCompat) {
            val failedUrl = request.url.toString()
            val code = if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_RESOURCE_ERROR_GET_CODE)) err.errorCode else ERROR_UNKNOWN
            val desc = if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_RESOURCE_ERROR_GET_DESCRIPTION)) err.description.toString() else ""
            if (Site.isSiteUrl(failedUrl) && (code in NO_CONNECTION || "INTERNET_DISCONNECTED" in desc)) {
                engine.connectivity.noteUnreachable()
                if (request.isForMainFrame) {
                    if (reopenPage(failedUrl)) return
                } else {
                    reopenOffline(failedUrl)
                }
            }
            if (!request.isForMainFrame) return
            view.alpha = 1f
            if (code in UNREACHABLE && tryFallback(failedUrl)) return
            error = WebError(failedUrl, code, desc)
            loading = false
            container.isRefreshing = false
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            val failedUrl = request.url.toString()
            val status = response.statusCode
            // comix answering that it's down (or in maintenance) is no better than no answer: a downloaded
            // chapter opens from the phone, as it does when the connection drops.
            val knownDown = engine.connectivity.net.value.siteDown
            if (SiteDown.says(failedUrl, status, response.responseHeaders, request.isForMainFrame, knownDown)) {
                engine.connectivity.noteSiteDown()
                if (!request.isForMainFrame) return reopenOffline(failedUrl)
                if (reopenPage(failedUrl)) return
            }
            if (!request.isForMainFrame) return
            // 403/503 are usually Cloudflare challenges that resolve themselves; 52x means the origin is down.
            if (status in 520..526 || status == 530 || status == 502 || status == 504) {
                if (tryFallback(failedUrl)) return
                error = WebError(failedUrl, status, response.reasonPhrase ?: "HTTP $status", isHttp = true)
            }
        }

        /**
         * The connection dropped (or comix said it's down) while the app thought it was online, and a
         * downloaded chapter on screen couldn't get its data or the account's state for it: open it again,
         * from the phone this time (the failure counts as offline for a while, see
         * [com.notsonata.comixium.offline.Connectivity]).
         */
        private fun reopenOffline(failedUrl: String) {
            val id = OfflineServer.chapterIdOfApi(failedUrl) ?: OfflineServer.chapterIdOfState(failedUrl) ?: return
            main.post {
                val here = ChapterLink.parse(Site.pathOnly(url)) ?: return@post
                if (here.chapterId != id || !engine.downloadsFor(this@WebTab).server.hasChapter(id) || reopened == here.path) return@post
                reopened = here.path
                webView.reload()
            }
        }

        /** The same for a downloaded chapter's page itself (rather than trying the other domain). */
        private fun reopenPage(failedUrl: String): Boolean {
            val link = ChapterLink.parse(Site.pathOnly(failedUrl)) ?: return false
            if (!engine.downloadsFor(this@WebTab).server.hasChapter(link.chapterId) || reopened == link.path) return false
            reopened = link.path
            main.post { webView.loadUrl(failedUrl) }
            return true
        }

        private fun tryFallback(failedUrl: String): Boolean {
            val failedDomain = Site.domainOf(Site.hostOf(failedUrl)) ?: return false
            val next = engine.fallbackFrom(failedDomain) ?: return false
            main.post { loadUrl(Site.swapDomain(failedUrl, next)) }
            return true
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            main.post { recover() }
            return true
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) {
            progress = newProgress
        }

        override fun onShowFileChooser(
            view: WebView,
            callback: android.webkit.ValueCallback<Array<Uri>>,
            params: FileChooserParams,
        ): Boolean = engine.services?.chooseFiles(callback, params) ?: false

        override fun onReceivedTitle(view: WebView, t: String?) {
            if (!t.isNullOrBlank() && !t.startsWith("http")) title = t
        }
    }

    companion object {
        private const val ERROR_UNKNOWN = -1
        /** Google refuses its sign-in inside apps; comix keeps the tracker connection, so a browser works too. */
        private const val GOOGLE_IN_APP = "Google doesn't allow its sign-in inside apps. Sign in to MangaBaka or AniList another way here, or connect from comix in a browser."
        /** How long Back waits for the page to get ready (prepareBack) before going anyway. */
        private const val BACK_WAIT_MS = 250L
        /** A page sent to the domain in use again this soon is let through (the site sends it back). */
        private const val GUARD_MS = 10_000L
        /** Errors that mean no connection (no route, no DNS answer, nothing answering). */
        private val NO_CONNECTION = setOf(
            WebViewClient.ERROR_HOST_LOOKUP,
            WebViewClient.ERROR_CONNECT,
            WebViewClient.ERROR_TIMEOUT,
        )
        val UNREACHABLE = setOf(
            WebViewClient.ERROR_HOST_LOOKUP,
            WebViewClient.ERROR_CONNECT,
            WebViewClient.ERROR_TIMEOUT,
            WebViewClient.ERROR_FAILED_SSL_HANDSHAKE,
        )
    }
}
