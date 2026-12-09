package com.notsonata.comixium.web

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import com.notsonata.comixium.backup.TitleIds
import com.notsonata.comixium.backup.TrackerExport
import com.notsonata.comixium.offline.ChapterDownloads
import com.notsonata.comixium.offline.ChapterLink
import com.notsonata.comixium.offline.Connectivity
import com.notsonata.comixium.offline.DownloadPrefs
import com.notsonata.comixium.spice.SpiceMode
import com.notsonata.comixium.ui.theme.ComixColors
import com.notsonata.comixium.ui.theme.withSiteTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * App-wide web state: which domain we're on, the site's current theme and login state, the ad
 * blocker, and the injected page script. Lives as long as the process so tabs (and their pages)
 * survive activity recreation.
 */
class WebEngine(private val app: Application) {

    private val prefs = app.getSharedPreferences("comixium", Context.MODE_PRIVATE)

    val adBlocker = AdBlocker { runCatching { app.assets.open(HOSTS_ASSET) }.getOrNull() }.apply {
        enabled = prefs.getBoolean(KEY_ADBLOCK, true)
        loadAsync()
    }

    /** Whether the phone is online, for downloads and for answering pages from them. */
    val connectivity = Connectivity(app).also {
        // Pages hide the site's "Http Error" messages while offline.
        it.onChange = { pushPagePrefs() }
    }

    val downloadPrefs = DownloadPrefs(prefs)

    /** Chapters saved for offline reading. */
    val downloads = ChapterDownloads(app, adBlocker, downloadPrefs, connectivity).also {
        it.onChange = { pushDownloadStates() }
        it.domain = { domain }
    }

    /** Spice mode: a private session in its own WebView profile (see SpiceMode). */
    val spice = SpiceMode(app, prefs).also {
        it.onSwitch = { on -> if (!on) closeSpiceTabs(); pushPagePrefs() }
        it.onRestart = { closeSpiceTabs() }
        it.onData = { pushSpice(); onSpiceData?.invoke() }
    }

    private var spiceDownloadsMade = false

    /** Spice mode's downloads: their own folder, prepared in the spice profile. */
    val spiceDownloads: ChapterDownloads by lazy {
        spiceDownloadsMade = true
        ChapterDownloads(app, adBlocker, downloadPrefs, connectivity, File(app.filesDir, "downloads-spice"), SpiceMode.PROFILE).also {
            it.onChange = { pushDownloadStates() }
            it.domain = { domain }
            waitForSiteData(it, SpiceMode.PROFILE)
            // Made after the app came on screen: catch up with it.
            (services as? android.content.Context)?.let { a -> it.collectors.forEach { pc -> pc.retarget(a) } }
            it.setForeground(foreground)
        }
    }

    /** Whether the app is on screen (downloads prepare chapters only then). */
    private var foreground = false

    fun setForeground(on: Boolean) {
        foreground = on
        allDownloads.forEach { it.setForeground(on) }
    }

    /** The downloads the screens show: spice mode's while it's on. */
    val activeDownloads: ChapterDownloads get() = if (spice.on) spiceDownloads else downloads

    fun downloadsFor(tab: WebTab): ChapterDownloads = if (tab.spice) spiceDownloads else downloads

    /** Every download queue made so far (spice mode's only once used). */
    val allDownloads: List<ChapterDownloads> get() = if (spiceDownloadsMade) listOf(downloads, spiceDownloads) else listOf(downloads)

    /** "Prefer scanlator": where Prev and Next go from the chapter a page shows. */
    val chapterChoices = ChapterChoices({ activeDownloads.finder }, { connectivity.online }, { domain }).also {
        it.onFound = { path -> pushChapterChoice(path) }
    }

    /** A reader page wants to know where Prev and Next go (it has a preferred group, or its settings are open). */
    fun onChapterChoiceWanted(tab: WebTab, path: String) {
        // The Downloaded screen's reader goes between downloaded chapters; the site decides there.
        if (tab.preferOffline) return
        chapterChoices.request(path)
    }

    /** Tells pages showing [path] (or every reader page, when null) where Prev and Next go. */
    fun pushChapterChoice(path: String? = null) {
        tabs.values.filter { it.isCreated && !it.preferOffline }.forEach { tab ->
            val here = Site.pathOnly(tab.url ?: return@forEach)
            val link = ChapterLink.parse(here) ?: return@forEach
            if (path != null && link.path != path) return@forEach
            chapterChoices.callFor(link.path, reader.preferredGroup(link.seriesSlug))?.let(tab::js)
        }
    }

    /** An account page asked for the app's Library or History tab ("library" / "history"). */
    /**
     * Titles' tracker ids (AniList, MyAnimeList, MangaUpdates, MangaDex, MangaBaka) as comix's pages
     * list them, per profile: for backups' tracker files and for syncing.
     */
    val titleIds = TitleIds(File(app.filesDir, "backup/ids-app.json"))
    val spiceTitleIds = TitleIds(File(app.filesDir, "backup/ids-spice.json"))
    fun titleIdsFor(spiceTab: Boolean) = if (spiceTab) spiceTitleIds else titleIds
    private val idsScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
    private var idsSaving = false

    /** A page listed titles with their tracker links ({hid, links} items). */
    fun onTitleIds(spiceTab: Boolean, items: org.json.JSONArray) {
        val store = titleIdsFor(spiceTab)
        for (i in 0 until minOf(items.length(), 200)) {
            val o = items.optJSONObject(i) ?: continue
            store.put(o.optString("hid"), TrackerExport.Ids.fromLinks(o.optJSONObject("links")))
        }
        if (idsSaving) return
        idsSaving = true
        idsScope.launch {
            delay(5_000)
            idsSaving = false
            titleIds.save()
            spiceTitleIds.save()
        }
    }

    /** Spice mode's reading or library changed (MangaBaka sync listens). */
    var onSpiceData: (() -> Unit)? = null

    var tabRequest by mutableStateOf<String?>(null)

    /** A page in [tab] went (by a tap) to [path], an app tab's start page: that tab should show. */
    class TabRoot(val tab: WebTab, val path: String)
    var tabRoot by mutableStateOf<TabRoot?>(null)

    /** A downloaded (or downloading) chapter whose button was tapped: the UI offers what to do with it. */
    var downloadPrompt by mutableStateOf<ChapterLink?>(null)

    /** A series page's Download button was tapped: the UI offers what to download. */
    var seriesDownload by mutableStateOf<SeriesDownloadOffer?>(null)

    /** What a series page knows when its Download button is tapped. */
    data class SeriesDownloadOffer(
        val slug: String,
        val title: String,
        val cover: String,
        /** Scanlation groups, as the page's group filter lists them. */
        val groups: List<String>,
        /** Where the reader left off ("185"), from the page's Continue button; "" if not started. */
        val current: String,
    )

    fun onSeriesDownloadTap(o: SeriesDownloadOffer) {
        seriesDownload = o
    }

    /** Downloaded chapters read to the end, deleted once no page shows them (setting). */
    private val readToDelete = mutableSetOf<ChapterLink>()

    /** A reader page reached the end of its chapter. */
    fun onReadEnd(tab: WebTab, link: ChapterLink) {
        if (tab.spice && spice.private) spice.onReadEnd(link)
        val d = downloadsFor(tab)
        if (!d.isDownloaded(link)) return
        d.markRead(link)
        if (downloadPrefs.deleteAfterRead) readToDelete += link
    }

    /** A tab moved to another page: delete read chapters nothing shows any more. */
    fun onTabUrl() {
        if (readToDelete.isEmpty()) return
        val shown = tabs.values.filter { it.isCreated }.mapNotNull { ChapterLink.parse(Site.pathOnly(it.url)) }.toSet()
        readToDelete.filter { it !in shown }.forEach { link ->
            readToDelete -= link
            allDownloads.forEach { d -> if (d.isDownloaded(link)) d.delete(link) }
        }
    }

    /** A page's download button: start the chapter, or ask about one already saved or on its way. */
    fun onDownloadTap(tab: WebTab, link: ChapterLink, series: String, label: String, group: String, cover: String) {
        val d = downloadsFor(tab)
        if (d.isDownloaded(link) || d.itemFor(link) != null) {
            downloadPrompt = link
            return
        }
        d.enqueue(ChapterDownloads.Request(link, domain, series, label, group, cover))
    }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var downloadPushQueued = false

    /** Sends download states to pages with download buttons; changes are batched (progress is frequent). */
    fun pushDownloadStates() {
        if (downloadPushQueued) return
        downloadPushQueued = true
        main.postDelayed({
            downloadPushQueued = false
            tabs.values.filter { it.isCreated }.forEach { it.pushDownloadStates() }
        }, 150)
    }

    /** comix's domains, from mycomix.info. */
    val domains = Domains(app, prefs)

    /** The site's own data (page storage, login cookies), kept with the domain in use. */
    val siteData = SiteDataMover(app, prefs)

    /** Hidden pages wait for the site's data too, like tabs. */
    private fun waitForSiteData(d: ChapterDownloads, profile: String?) {
        d.collectors.forEach { pc ->
            pc.beforeLoad = { url -> Site.domainOf(Site.hostOf(url))?.let { siteData.awaitOn(profile, it) } }
        }
    }

    init {
        waitForSiteData(downloads, null)
    }

    /**
     * Domain new loads go to: the one picked in Settings while comix uses it. Another one of comix's
     * for the rest of the session if it can't be reached.
     */
    var domain by mutableStateOf(startDomain())
        private set

    init {
        domains.onChange = { onDomainsChanged() }
        domains.refresh()
    }

    private fun startDomain(): String {
        val saved = prefs.getString(KEY_DOMAIN, null)
        // Until this version the site's data was wherever the app was: the picked domain, or comix.ws.
        siteData.adopt(saved ?: Site.DEFAULT, listOf(null, SpiceMode.PROFILE))
        val d = DomainList.pick(saved, Site.active)
        if (saved != null && d != saved) prefs.edit { putString(KEY_DOMAIN, d) }
        Site.current = d
        return d
    }

    private fun useDomain(d: String) {
        domain = d
        Site.current = d
    }

    /** The site's colours, from the pages: spice mode keeps its own (its pages have their own theme). */
    private var mainColors by mutableStateOf(loadCachedTheme(KEY_THEME, KEY_THEME_LIGHT))
    private var spiceColors by mutableStateOf(loadCachedTheme(KEY_THEME_SPICE, KEY_THEME_SPICE_LIGHT))
    val colors: ComixColors get() = if (spice.on) spiceColors else mainColors

    /** Signed in to comix in the app's own pages. */
    var mainAuth by mutableStateOf(AuthState.UNKNOWN)
        private set
    /** Signed in in spice mode's pages (its own profile). */
    private var spiceAuth by mutableStateOf(AuthState.UNKNOWN)

    /** Who the pages on screen are signed in as: spice mode's own while it's on. */
    val auth: AuthState get() = if (spice.on) spiceAuth else mainAuth

    /** Signed in the last time a page said (kept, so the background check can skip signed-out phones). */
    val lastSignedIn: Boolean get() = prefs.getBoolean(KEY_SIGNED_IN, true)

    val recentSearches = RecentSearches(prefs)
    val reader = ReaderPrefs(prefs)
    val appPrefs = AppPrefs(prefs)

    /** All options the page script applies, as one setPrefs call. */
    fun pagePrefsCall(): String =
        "window.__comixium && (window.__comixium.setPrefs({${reader.pageScriptFields()},${appPrefs.pageScriptFields()}})," +
            " window.__comixium.setOffline && window.__comixium.setOffline(${!connectivity.online}))"

    /** The tab currently on screen (null on native-only screens); used for hardware keys. */
    var activeTab: WebTab? = null

    /** Set by the activity while it's alive. */
    var services: ActivityServices? = null

    /** Re-sends page options to every open page after they change. */
    fun pushPagePrefs() {
        val call = pagePrefsCall()
        tabs.values.filter { it.isCreated }.forEach { it.js(call) }
    }

    /** Mobile optimizations rewrite some of the site's styles, so turning them off needs a reload. */
    fun setMobileOptimizations(on: Boolean) {
        appPrefs.updateMobileOptimizations(on)
        pushPagePrefs()
        tabs.values.filter { it.isCreated }.forEach { it.reload() }
    }

    /** A setting changed from inside a page (the reader's settings sheet, the ✕ on the home share bar). */
    internal fun onPagePref(key: String, value: Any?) {
        val handled = when (key) {
            "share" -> (value as? Boolean)?.let { appPrefs.updateHomeShareBar(it) } != null
            "announce" -> (value as? Boolean)?.let { appPrefs.updateHomeAnnouncements(it) } != null
            else -> reader.apply(key, value)
        }
        if (handled) pushPagePrefs()
        if (handled && key == "preferGroup") pushChapterChoice()
    }

    /** A comix link (any of its domains) opened from another app, waiting for the UI to show it. */
    var deepLinkPath by mutableStateOf<String?>(null)

    private val tabs = linkedMapOf<String, WebTab>()

    /**
     * Tabs live as long as the process, so switching tabs or recreating the activity keeps pages.
     * In spice mode the same names give spice mode's own tabs (its profile), closed when it ends.
     */
    fun tab(key: String, startPath: String?, preferOffline: Boolean = false): WebTab {
        val spiceTab = spice.on
        val k = if (spiceTab) SPICE_PREFIX + key else key
        return tabs.getOrPut(k) { WebTab(k, startPath, this, preferOffline, if (spiceTab) SpiceMode.PROFILE else null) }
    }

    /** Closes spice mode's tabs: their pages go, and nothing of them stays in memory. */
    private fun closeSpiceTabs() {
        val closing = tabs.keys.filter { it.startsWith(SPICE_PREFIX) }.mapNotNull { tabs.remove(it) }
        if (activeTab?.spice == true) activeTab = null
        // Once the screens have moved off them.
        main.postDelayed({ closing.forEach { it.destroy() } }, 800)
    }

    /**
     * Spice mode on or off, from a switch: turning it on asks for the screen lock first when spice
     * settings say so.
     */
    fun requestSpice(on: Boolean) {
        if (!on) { spice.turnOff(); return }
        if (spice.on || !spice.supported) return
        val s = services
        if (spice.lock && s != null && s.canUnlock) s.unlock("Turn on spice mode") { ok -> if (ok) turnSpiceOn() }
        else if (!spice.lock || s?.canUnlock == false) turnSpiceOn()
    }

    /** Whether spice mode was resumed (or tried) at this launch. */
    private var spiceResumeTried = false

    /** At launch: spice mode back on when it's remembered as on (after the screen lock, if set). */
    fun resumeSpice() {
        if (spiceResumeTried) return
        spiceResumeTried = true
        if (spice.resumeOnLaunch) requestSpice(true)
    }

    /**
     * Turns spice mode on. On "Your comix account" the app pages' record of the login is read first,
     * so spice pages start signed in to it.
     */
    private fun turnSpiceOn() {
        val from = tabs.values.firstOrNull { it.isCreated && !it.spice && Site.isSiteUrl(it.url) }
        if (spice.account != SpiceMode.Account.MAIN || from == null) { spice.turnOn(); return }
        var done = false
        val go = { if (!done) { done = true; spice.turnOn() } }
        from.js("(function(){try{return localStorage.getItem('auth')}catch(e){return null}})()") { v ->
            spice.mainAuthStore = runCatching { org.json.JSONArray("[$v]").opt(0) as? String }.getOrNull()
            go()
        }
        // A page that doesn't answer doesn't hold it up.
        main.postDelayed({ go() }, 1500)
    }

    /** Tells spice pages what spice mode keeps about their series (saved, read, where to continue). */
    fun pushSpice() {
        tabs.values.filter { it.isCreated && it.spice }.forEach { it.pushSpice() }
    }

    /** The app's copy of the site's settings, per mode (see SiteSettingsCopy). */
    val siteSettings = SiteSettingsCopy(prefs)

    /**
     * The page script for a tab: every page starts with the app's copy of the site's settings, and
     * spice pages with their own (see SpiceMode.startConfig).
     */
    fun pageScriptFor(spiceTab: Boolean): String =
        "window.__cxSite=${siteSettings.forPage(spiceTab)};\n" +
            (if (spiceTab) "window.__cxSpice=${spice.startConfig()};\n" else "") + pageScript

    val createdTabs: Collection<WebTab> get() = tabs.values

    /** Moves every open tab to the same page on [d] (the user picked it, or comix left the one in use). */
    fun switchDomain(d: String) {
        if (d !in Site.active) return
        selectDomain(d)
        failedDomains.clear()
        tabs.values.filter { it.isCreated }.forEach { it.moveTo(d) }
    }

    /** For the picker: reads comix's list again if it's a few minutes old, and tries each domain. */
    fun checkDomains(force: Boolean = false) {
        domains.refresh(maxAgeMs = if (force) 0L else 5 * 60 * 1000L)
        domains.probe(maxAgeMs = if (force) 0L else 60 * 1000L)
    }

    /** comix's list changed: if the domain in use is no longer on it, move to one that is. */
    private fun onDomainsChanged() {
        if (domain in Site.active) return
        val left = domain
        val next = DomainList.pick(prefs.getString(KEY_DOMAIN, null), Site.active)
        if (next == left) return
        switchDomain(next)
        android.widget.Toast.makeText(app, "comix left $left. Now on $next.", android.widget.Toast.LENGTH_LONG).show()
    }

    /**
     * New loads go to [d] for this session: the site sent a page there, or the error page's
     * "Try" was tapped.
     */
    fun useForNow(d: String?) {
        if (d == null || d == domain || d !in Site.active) return
        failedDomains -= d
        useDomain(d)
    }

    /** A page landed on comix's "we're moving" page: comix is leaving that domain. */
    fun onMovePage(tab: WebTab, url: String) {
        val d = Site.domainOf(Site.hostOf(url)) ?: return
        domains.leaving(d)
        // Left on it after all (comix uses no other domain), or the tab was on another one than the app.
        if (d != domain) tab.moveTo(domain)
    }

    /** Bytes in the app's cache folder (the WebView's HTTP cache plus shared-image copies). */
    suspend fun cacheBytes(): Long = withContext(Dispatchers.IO) { dirSize(app.cacheDir) }

    /**
     * Clears the WebView's disk cache and the app's own cached files; returns the bytes freed.
     * The WebView deletes its files in the background, so this waits for the size to settle.
     */
    suspend fun clearCache(): Long {
        val before = cacheBytes()
        tabs.values.firstOrNull { it.isCreated }?.webView?.clearCache(true)
        withContext(Dispatchers.IO) { File(app.cacheDir, Downloads.SHARED_DIR).deleteRecursively() }
        var last = cacheBytes()
        if (before < 1024) return (before - last).coerceAtLeast(0)
        repeat(15) {
            delay(200)
            val now = cacheBytes()
            if (now == last && now < before) return (before - now).coerceAtLeast(0)
            last = now
        }
        return (before - last).coerceAtLeast(0)
    }

    /** Domains we already fell back from during this process, so a total outage can't ping-pong. */
    private val failedDomains = mutableSetOf<String>()

    val pageScript: String by lazy {
        val css = app.assets.open("inject/comixium.css").bufferedReader().use { it.readText() }
        val js = app.assets.open("inject/comixium.js").bufferedReader().use { it.readText() }
        js.replace("__COMIXIUM_CSS__", JSONObject.quote(css))
    }

    var adBlockEnabled by mutableStateOf(adBlocker.enabled)
        private set

    fun updateAdBlock(on: Boolean) {
        adBlocker.enabled = on
        adBlockEnabled = on
        prefs.edit { putBoolean(KEY_ADBLOCK, on) }
    }

    fun selectDomain(d: String) {
        if (d !in Site.active) return
        useDomain(d)
        prefs.edit { putString(KEY_DOMAIN, d) }
    }

    /**
     * Called when [failed] could not be reached. Returns the domain to retry on, or null if none is
     * left or the device itself is offline. The switch lasts for this session only; the next launch
     * tries the picked domain again (the site's data goes along both ways, see SiteDataMover).
     */
    fun fallbackFrom(failed: String): String? {
        if (!isOnline()) return null
        failedDomains += failed
        val next = DomainList.next(failed, Site.active, failedDomains)
        if (next == null) {
            // All down: comix may have moved to a domain the app doesn't know yet.
            domains.refresh(maxAgeMs = 10 * 60 * 1000L)
            return null
        }
        useDomain(next)
        return next
    }

    fun isOnline(): Boolean {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    fun onLoadSucceeded(host: String?) {
        Site.domainOf(host)?.let { failedDomains -= it }
    }


    fun onPageState(tab: WebTab, state: PageState) {
        if (tab.spice) {
            // Spice pages never change the app's own sign-in or colours.
            if (state.auth != AuthState.UNKNOWN) spiceAuth = state.auth
            if (state.theme.isNotEmpty()) {
                val next = ComixColors().withSiteTheme(state.theme, state.isLightTone)
                if (next != spiceColors) {
                    spiceColors = next
                    saveTheme(KEY_THEME_SPICE, KEY_THEME_SPICE_LIGHT, state)
                }
            }
            return
        }
        if (state.auth != AuthState.UNKNOWN && state.auth != mainAuth) {
            mainAuth = state.auth
            prefs.edit { putBoolean(KEY_SIGNED_IN, state.auth == AuthState.LOGGED_IN) }
        }
        if (state.theme.isNotEmpty()) {
            val next = ComixColors().withSiteTheme(state.theme, state.isLightTone)
            if (next != mainColors) {
                mainColors = next
                saveTheme(KEY_THEME, KEY_THEME_LIGHT, state)
            }
        }
    }

    private fun saveTheme(key: String, lightKey: String, state: PageState) = prefs.edit {
        putString(key, JSONObject(state.theme).toString())
        putBoolean(lightKey, state.isLightTone)
    }

    private fun loadCachedTheme(key: String, lightKey: String): ComixColors {
        val raw = prefs.getString(key, null) ?: return ComixColors()
        return runCatching {
            val o = JSONObject(raw)
            val map = o.keys().asSequence().associateWith { o.getString(it) }
            ComixColors().withSiteTheme(map, prefs.getBoolean(lightKey, false))
        }.getOrDefault(ComixColors())
    }

    companion object {
        /** Total size of the files under [dir]; symlinks are not followed. */
        internal fun dirSize(dir: File): Long =
            dir.walkTopDown().onEnter { !java.nio.file.Files.isSymbolicLink(it.toPath()) }
                .filter { it.isFile }.sumOf { it.length() }

        const val HOSTS_ASSET = "adblock/hosts.txt"
        private const val KEY_DOMAIN = "domain"
        private const val KEY_THEME = "theme_vars"
        private const val KEY_THEME_LIGHT = "theme_light"
        private const val KEY_THEME_SPICE = "spice_theme_vars"
        private const val KEY_THEME_SPICE_LIGHT = "spice_theme_light"
        private const val KEY_ADBLOCK = "adblock"
        private const val SPICE_PREFIX = "spice:"
        private const val KEY_SIGNED_IN = "signed_in"
    }
}
