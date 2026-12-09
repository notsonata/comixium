package com.notsonata.comixium.backup

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.text.format.DateUtils
import android.webkit.CookieManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import com.notsonata.comixium.BuildConfig
import com.notsonata.comixium.MainActivity
import com.notsonata.comixium.backup.BackupFormat.Kind
import com.notsonata.comixium.spice.SpiceData
import com.notsonata.comixium.spice.SpiceMode
import com.notsonata.comixium.web.Site
import com.notsonata.comixium.web.cookieManagerFor
import com.notsonata.comixium.web.WebEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Backups to a folder the user picks, by hand or on a schedule ([BackupJob]), so what's kept in
 * the app survives a lost phone, an uninstall, or comix going away:
 *
 * - The app's: its settings, what comix keeps on the phone (settings, search history, recently
 *   viewed, reader choices; not the login), and the comix follow list as comix exports it
 *   ([FollowList]), asked for at backup time and kept from the last time comix answered.
 * - Spice mode's, on their own and optionally to another folder: its private library, history and
 *   progress (the same file Spice settings → Export makes), covers, settings and site data, and the
 *   follow list of a separate spice account.
 *
 * The newest few of each kind stay in the folder; older ones are deleted, other files never.
 */
class Backups(private val app: Context, private val prefs: SharedPreferences, private val engine: WebEngine) {

    val follows = FollowList(app, engine.adBlocker)

    // --- Settings ------------------------------------------------------------------------------
    var auto by mutableStateOf(prefs.getBoolean(K_AUTO, false)); private set
    var folder by mutableStateOf(prefs.getString(K_FOLDER, null)?.let(Uri::parse)); private set
    var intervalHours by mutableStateOf(prefs.getInt(K_INTERVAL, 24).takeIf { it in INTERVALS } ?: 24); private set
    var keep by mutableStateOf(prefs.getInt(K_KEEP, 7).takeIf { it in KEEPS } ?: 7); private set
    var spiceAuto by mutableStateOf(prefs.getBoolean(K_SPICE_AUTO, false)); private set
    /** Spice mode's own folder; null: the app's. */
    var spiceFolder by mutableStateOf(prefs.getString(K_SPICE_FOLDER, null)?.let(Uri::parse)); private set

    /** The backup being made now, if any. */
    var running by mutableStateOf<Kind?>(null); private set

    data class Status(val okAt: Long, val tried: Long, val ok: Boolean, val text: String) {
        fun encode() = "$okAt|$tried|$ok|$text"
        companion object {
            fun decode(s: String?): Status = s?.split('|', limit = 4)?.takeIf { it.size == 4 }
                ?.let { Status(it[0].toLongOrNull() ?: 0, it[1].toLongOrNull() ?: 0, it[2] == "true", it[3]) } ?: Status(0, 0, false, "")
        }
    }
    var appStatus by mutableStateOf(Status.decode(prefs.getString(K_STATUS + Kind.APP.id, null))); private set
    var spiceStatus by mutableStateOf(Status.decode(prefs.getString(K_STATUS + Kind.SPICE.id, null))); private set
    fun status(kind: Kind) = if (kind == Kind.APP) appStatus else spiceStatus

    fun folderFor(kind: Kind): Uri? = if (kind == Kind.SPICE) spiceFolder ?: folder else folder
    fun enabled(kind: Kind) = if (kind == Kind.APP) auto else spiceAuto
    private val labels = HashMap<Uri, String>()
    fun label(tree: Uri?): String? = tree?.let { t -> labels.getOrPut(t) { SafFolder.label(app, t) } }

    /** The app's folder. Spice mode keeps using it too unless it has its own. */
    fun updateFolder(tree: Uri) {
        if (!SafFolder.keep(app, tree)) return
        folder?.takeIf { it != tree && it != spiceFolder }?.let { SafFolder.release(app, it) }
        folder = tree
        prefs.edit { putString(K_FOLDER, tree.toString()) }
        sync()
    }

    /** Spice mode's own folder; null puts its backups with the app's again. */
    fun updateSpiceFolder(tree: Uri?) {
        if (tree != null && !SafFolder.keep(app, tree)) return
        spiceFolder?.takeIf { it != tree && it != folder }?.let { SafFolder.release(app, it) }
        spiceFolder = tree
        prefs.edit { if (tree == null) remove(K_SPICE_FOLDER) else putString(K_SPICE_FOLDER, tree.toString()) }
        sync()
    }

    fun updateAuto(on: Boolean) { auto = on; prefs.edit { putBoolean(K_AUTO, on) }; sync() }
    fun updateSpiceAuto(on: Boolean) { spiceAuto = on; prefs.edit { putBoolean(K_SPICE_AUTO, on) }; sync() }
    fun updateInterval(h: Int) { if (h in INTERVALS) { intervalHours = h; prefs.edit { putInt(K_INTERVAL, h) }; sync() } }
    fun updateKeep(n: Int) { if (n in KEEPS) { keep = n; prefs.edit { putInt(K_KEEP, n) } } }

    /** Schedules [BackupJob] to match the settings (or cancels it). */
    fun sync() {
        val on = (auto && folder != null) || (spiceAuto && folderFor(Kind.SPICE) != null)
        BackupJob.sync(app, on, intervalHours)
    }

    /** "Daily, to Documents/Comixium · last 2 hours ago", for More. */
    fun summary(): String {
        val where = label(folder)
        if (!auto || where == null) return if (appStatus.okAt > 0) "Last backup " + ago(appStatus.okAt) else "Keep your settings and comix follow list safe"
        val last = if (appStatus.okAt > 0) " · last " + ago(appStatus.okAt) else ""
        return "${intervalLabel(intervalHours)}, to $where$last"
    }

    private fun ago(at: Long) = DateUtils.getRelativeTimeSpanString(at, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString().lowercase()

    // --- Making one ----------------------------------------------------------------------------

    /** Whether an automatic backup of [kind] is due. */
    fun due(kind: Kind, now: Long = System.currentTimeMillis()): Boolean =
        enabled(kind) && folderFor(kind) != null && now - status(kind).okAt >= intervalHours * HOUR / 2

    /** The scheduled run: each kind that's due. Main thread. */
    suspend fun runDue() {
        for (k in Kind.entries) if (due(k)) backUp(k)
    }

    /** Makes a backup of [kind] in its folder now. Main thread. */
    suspend fun backUp(kind: Kind): Status {
        if (running != null) return status(kind)
        running = kind
        val st = try {
            make(kind)
        } catch (e: Exception) {
            fail(kind, "Backup failed: " + (e.message ?: e.javaClass.simpleName))
        } finally {
            running = null
        }
        return st
    }

    private suspend fun make(kind: Kind): Status {
        val tree = folderFor(kind) ?: return fail(kind, "Choose a folder first")
        if (!withContext(Dispatchers.IO) { SafFolder.usable(app, tree) }) {
            return fail(kind, "Can't write to ${label(tree)} any more. Choose the folder again.")
        }
        val parts = LinkedHashMap<String, ByteArray>()
        val domain = engine.domain
        var note: String? = null
        var follow: FollowList.Export? = null
        when (kind) {
            Kind.APP -> {
                parts[BackupFormat.SETTINGS] = BackupFormat.settingsJson(prefs.all, Kind.APP).toByteArray()
                engine.siteData.read(null, engine.siteData.domainOf(null) ?: domain)
                    ?.let { parts[BackupFormat.SITE_DATA] = BackupFormat.siteDataJson(it).toByteArray() }
                if (engine.lastSignedIn || follows.saved(null) != null) {
                    val (e, n) = followList(null, domain, ask = engine.lastSignedIn)
                    follow = e
                    note = n
                }
            }
            Kind.SPICE -> {
                val spice = engine.spice
                parts[BackupFormat.SPICE] = spice.exportJson().toByteArray()
                withContext(Dispatchers.IO) {
                    File(spice.store.dir, "covers").listFiles()?.filter { it.isFile && it.length() in 1..MAX_COVER }?.sortedBy { it.name }
                        ?.forEach { f -> parts[BackupFormat.COVERS + f.name] = f.readBytes() }
                }
                parts[BackupFormat.SETTINGS] = BackupFormat.settingsJson(prefs.all, Kind.SPICE).toByteArray()
                if (spice.supported) {
                    engine.siteData.read(SpiceMode.PROFILE, engine.siteData.domainOf(SpiceMode.PROFILE) ?: domain)
                        ?.let { parts[BackupFormat.SITE_DATA] = BackupFormat.siteDataJson(it).toByteArray() }
                }
                if (spice.supported && (spice.account == SpiceMode.Account.SEPARATE || follows.saved(SpiceMode.PROFILE) != null)) {
                    val (e, n) = followList(SpiceMode.PROFILE, domain, ask = spice.account == SpiceMode.Account.SEPARATE)
                    follow = e
                    note = n
                }
            }
        }
        follow?.files?.forEach { (n, bytes) -> parts[BackupFormat.FOLLOWS + n] = bytes }
        // For trackers: each title with its ids on AniList, MyAnimeList, MangaUpdates, MangaDex and
        // MangaBaka (from comix's pages; the ones not seen yet looked up, a few each time).
        val base = "https://$domain"
        when (kind) {
            Kind.APP -> follow?.let { f ->
                val links = f.files["manga-list.txt"]?.toString(Charsets.UTF_8)?.lines()?.map { it.trim() }
                    ?.filter { it.startsWith("http") && "/title/" in it }.orEmpty()
                lookUpIds(engine.titleIds, links.map { "/title/" + it.substringAfter("/title/").substringBefore('?') }, null)
                val rows = links.map { l -> l to engine.titleIds.get(hidOf(l)) }
                parts[BackupFormat.TRACKERS + "library-ids.csv"] = TrackerExport.idsCsv(rows).toByteArray()
                parts[BackupFormat.TRACKERS + "library-ids.json"] = TrackerExport.idsJson(rows).toByteArray()
            }
            Kind.SPICE -> {
                val data = SpiceData.fromJson(engine.spice.exportJson()) ?: SpiceData()
                val store = engine.spiceTitleIds
                if (engine.spice.supported) {
                    lookUpIds(store, (data.history.map { it.slug } + data.library.map { it.slug }).distinct().map { "/title/$it" }, SpiceMode.PROFILE)
                }
                val entries = TrackerExport.spiceEntries(data, base) { store.get(it) }
                parts[BackupFormat.TRACKERS + "library.csv"] = TrackerExport.libraryCsv(entries).toByteArray()
                parts[BackupFormat.TRACKERS + "library.json"] = TrackerExport.libraryJson(entries).toByteArray()
                parts[BackupFormat.TRACKERS + "history.csv"] = TrackerExport.historyCsv(data, base).toByteArray()
                parts[BackupFormat.TRACKERS + "history.json"] = TrackerExport.historyJson(data, base).toByteArray()
                parts[BackupFormat.TRACKERS + "myanimelist.xml"] = TrackerExport.malXml(entries).toByteArray()
            }
        }
        val at = System.currentTimeMillis()
        val manifest = BackupFormat.Manifest(
            kind, BackupFormat.FORMAT, at, BuildConfig.VERSION_NAME,
            followsAt = follow?.at ?: 0, account = follow?.account.orEmpty(), titles = follow?.titles ?: 0,
        )
        val name = BackupFormat.fileName(kind, at)
        val written = withContext(Dispatchers.IO) {
            val file = SafFolder.create(app, tree, "application/zip", name) ?: return@withContext false
            val ok = runCatching { app.contentResolver.openOutputStream(file, "w")!!.use { BackupFormat.write(it, manifest, parts) } }.isSuccess
            if (!ok) SafFolder.delete(app, file)
            else runCatching {
                val files = SafFolder.files(app, tree)
                BackupFormat.toDelete(files.keys.toList(), kind, keep).forEach { n -> files[n]?.let { SafFolder.delete(app, it) } }
            }
            ok
        }
        if (!written) return fail(kind, "Couldn't write to ${label(tree)}")
        val list = follow?.let { "comix follow list (${it.titles} titles)" }
        val what = when (kind) {
            Kind.APP -> if (list != null) "settings, site data and your $list" else "settings and site data"
            Kind.SPICE -> "library, history and progress" + (list?.let { ", and the spice account's $it" } ?: "")
        }
        return done(kind, at, what + (note?.let { ". $it" } ?: ""))
    }

    /**
     * The follow list for [profile]: asked of comix now if [ask] and online, else (or if comix didn't
     * answer) the last one kept, with a note saying how old it is.
     */
    private suspend fun followList(profile: String?, domain: String, ask: Boolean): Pair<FollowList.Export?, String?> {
        val kept = { why: String ->
            val s = follows.saved(profile)
            s to (if (s != null) "Follow list from ${ago(s.at)} ($why)" else why)
        }
        if (!ask) return kept("not signed in")
        if (!engine.connectivity.online) return kept("offline")
        engine.siteData.awaitOn(profile, domain)
        return when (val r = follows.export(profile, domain)) {
            is FollowList.Result.Saved -> r.export to null
            FollowList.Result.SignedOut -> kept("not signed in to comix")
            is FollowList.Result.Failed -> kept(r.why)
        }
    }

    private fun done(kind: Kind, at: Long, text: String): Status = save(kind, Status(at, at, true, text))
    private fun fail(kind: Kind, text: String): Status = save(kind, Status(status(kind).okAt, System.currentTimeMillis(), false, text))

    private fun save(kind: Kind, s: Status): Status {
        if (kind == Kind.APP) appStatus = s else spiceStatus = s
        prefs.edit { putString(K_STATUS + kind.id, s.encode()) }
        return s
    }

    private fun hidOf(link: String) = link.substringAfter("/title/").substringBefore('-').substringBefore('/')

    /**
     * Looks up the ids of titles in [paths] ("/title/<slug>") not seen on a page yet, from their comix
     * page, at most [LOOKUPS] at a time and politely spaced; the rest wait for the next backup.
     */
    private suspend fun lookUpIds(store: TitleIds, paths: List<String>, profile: String?) {
        if (!engine.connectivity.online) return
        withContext(Dispatchers.IO) {
            val missing = paths.filter { !store.has(hidOf(it)) }.take(LOOKUPS)
            val agent = runCatching { android.webkit.WebSettings.getDefaultUserAgent(app) }.getOrDefault("Mozilla/5.0 (Linux; Android)")
            for (path in missing) {
                val url = Site.url(engine.domain, path)
                val cookies = runCatching { cookieManagerFor(profile).getCookie(url) }.getOrNull()
                val html = runCatching {
                    val c = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
                        connectTimeout = 10_000
                        readTimeout = 15_000
                        setRequestProperty("User-Agent", agent)
                        setRequestProperty("Accept", "text/html")
                        if (cookies != null) setRequestProperty("Cookie", cookies)
                    }
                    try {
                        if (c.responseCode != 200) null
                        else c.inputStream.use { s -> String(s.readNBytesCompat(MAX_PAGE), Charsets.UTF_8) }
                    } finally { c.disconnect() }
                }.getOrNull() ?: break // comix not answering (or checking the browser): try again next time
                val ids = TrackerExport.idsInPage(html, hidOf(path)) ?: break
                store.put(hidOf(path), ids)
                delay(LOOKUP_GAP_MS)
            }
            store.save()
        }
    }

    private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (out.size() < max) {
            val n = read(buf, 0, minOf(buf.size, max - out.size()))
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /** Spice data was cleared: its kept follow list goes too. */
    fun spiceCleared() {
        follows.forget(SpiceMode.PROFILE)
        engine.spiceTitleIds.clear()
    }

    // --- Restoring -----------------------------------------------------------------------------

    sealed interface Restore {
        /** Put back; [follows] are the comix follow list files in it (by name), for comix's own Import. */
        data class Done(val manifest: BackupFormat.Manifest, val follows: Map<String, ByteArray>) : Restore
        data class Failed(val why: String) : Restore
    }

    /** Peeks at a file: what kind of backup it is, or null. */
    suspend fun inspect(uri: Uri): BackupFormat.Contents? = withContext(Dispatchers.IO) {
        runCatching { app.contentResolver.openInputStream(uri)!!.use { BackupFormat.read(it) } }.getOrNull()
    }

    /**
     * Puts a backup back: the app's settings and site data, or spice mode's library, history,
     * covers, settings and site data (added to what's there). The app restarts afterwards
     * ([restart]) so everything picks it up. Main thread.
     */
    suspend fun restore(c: BackupFormat.Contents): Restore {
        val kind = c.manifest.kind
        val settings = c.text(BackupFormat.SETTINGS)?.let { BackupFormat.settingsFrom(it, kind) }.orEmpty()
        val site = c.text(BackupFormat.SITE_DATA)?.let { BackupFormat.siteDataFrom(it) }
        when (kind) {
            Kind.APP -> {
                put(settings)
                site?.let { engine.siteData.merge(null, engine.siteData.domainOf(null) ?: engine.domain, it) }
            }
            Kind.SPICE -> {
                val spice = engine.spice
                val json = c.text(BackupFormat.SPICE) ?: return Restore.Failed("No spice data in it")
                withContext(Dispatchers.IO) {
                    c.covers.forEach { (name, bytes) ->
                        val f = File(File(spice.store.dir, "covers"), name)
                        if (!f.isFile) runCatching { f.parentFile?.mkdirs(); f.writeBytes(bytes) }
                    }
                }
                if (!spice.importJson(json)) return Restore.Failed("Its spice data couldn't be read")
                put(settings)
                if (site != null && spice.supported) {
                    engine.siteData.merge(SpiceMode.PROFILE, engine.siteData.domainOf(SpiceMode.PROFILE) ?: engine.domain, site)
                }
            }
        }
        return Restore.Done(c.manifest, c.follows)
    }

    private fun put(values: Map<String, Any>) {
        if (values.isEmpty()) return
        prefs.edit(commit = true) {
            values.forEach { (k, v) ->
                when (v) {
                    is Boolean -> putBoolean(k, v)
                    is Int -> putInt(k, v)
                    is Long -> putLong(k, v)
                    is Float -> putFloat(k, v)
                    is String -> putString(k, v)
                    is Set<*> -> putStringSet(k, v.filterIsInstance<String>().toSet())
                }
            }
        }
    }

    /**
     * Starts the app over so restored settings take effect. The WebView writes page storage to disk
     * a few seconds after a change, so it waits for that first.
     */
    suspend fun restart(activity: Activity) {
        runCatching { CookieManager.getInstance().flush() }
        delay(STORAGE_SETTLE_MS)
        activity.startActivity(Intent.makeRestartActivityTask(ComponentName(app, MainActivity::class.java)))
        Runtime.getRuntime().exit(0)
    }

    companion object {
        private const val K_AUTO = "backup_auto"
        private const val K_FOLDER = "backup_folder"
        private const val K_INTERVAL = "backup_interval_h"
        private const val K_KEEP = "backup_keep"
        private const val K_SPICE_AUTO = "backup_spice_auto"
        private const val K_SPICE_FOLDER = "backup_spice_folder"
        private const val K_STATUS = "backup_status_"
        private const val HOUR = 60 * 60 * 1000L
        private const val MAX_COVER = 2L * 1024 * 1024
        private const val STORAGE_SETTLE_MS = 6_000L
        private const val LOOKUPS = 40
        private const val LOOKUP_GAP_MS = 400L
        private const val MAX_PAGE = 3 * 1024 * 1024

        val INTERVALS = listOf(12, 24, 72, 168)
        val KEEPS = listOf(3, 7, 14, 30)

        fun intervalLabel(h: Int) = when (h) {
            12 -> "Every 12 hours"
            24 -> "Daily"
            72 -> "Every 3 days"
            168 -> "Weekly"
            else -> "Every $h hours"
        }
    }
}
