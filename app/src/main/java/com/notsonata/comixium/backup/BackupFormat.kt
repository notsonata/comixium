package com.notsonata.comixium.backup

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * What a Comixium backup is: one zip per backup, with a manifest, a note on what's inside (for a
 * person opening it), and the parts. Two kinds, kept apart: the app's (its settings, the site's data
 * on this phone, the comix follow list) and spice mode's (its private library and history, covers,
 * settings and site data). Plain Kotlin, unit-tested.
 */
object BackupFormat {

    const val FORMAT = 1
    const val MANIFEST = "manifest.json"
    const val README = "README.txt"
    const val SETTINGS = "settings.json"
    const val SITE_DATA = "site-data.json"
    const val SPICE = "spice.json"
    const val COVERS = "covers/"
    /** comix's own export of the account's follow list, and its history and library (see [FollowList]). */
    const val FOLLOWS = "comix/"
    /** Lists for trackers: titles with their AniList, MyAnimeList... ids, MyAnimeList XML ([TrackerExport]). */
    const val TRACKERS = "trackers/"

    enum class Kind(val id: String, val prefix: String) {
        APP("app", "comixium-backup-"),
        SPICE("spice", "comixium-spice-backup-");

        companion object { fun of(id: String?) = entries.firstOrNull { it.id == id } }
    }

    // --- Names and keeping a few -----------------------------------------------------------------

    private const val STAMP = "yyyy-MM-dd_HH-mm-ss"
    private val STAMPED = Regex("^(\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2})\\.zip$")

    /** "comixium-backup-2026-12-09_14-30-05.zip", in the phone's time zone. */
    fun fileName(kind: Kind, at: Long, zone: TimeZone = TimeZone.getDefault()): String =
        kind.prefix + SimpleDateFormat(STAMP, Locale.US).apply { timeZone = zone }.format(Date(at)) + ".zip"

    /** Whether [name] is one of this app's backups of [kind] (other files in the folder are left alone). */
    fun isBackup(name: String, kind: Kind): Boolean =
        name.startsWith(kind.prefix) && STAMPED.matches(name.removePrefix(kind.prefix))

    /** The backups of [kind] to delete so that the newest [keep] stay. */
    fun toDelete(names: List<String>, kind: Kind, keep: Int): List<String> =
        names.filter { isBackup(it, kind) }.sortedDescending().drop(keep.coerceAtLeast(1))

    // --- Settings ------------------------------------------------------------------------------

    /** The app's own settings that a backup carries (state, timers and spice mode's are left out). */
    private val APP_KEYS = setOf(
        "back_animation", "back_speed", "mobile_optimizations", "home_announcements", "home_share_bar", "home_columns",
        "adblock", "download_comments", "download_delete_after_read", "download_wifi_only",
        "alerts_enabled", "alerts_interval_h", "update_check", "update_prerelease",
        "recent_searches", "site_settings", "theme_vars", "theme_light",
        "backup_interval_h", "backup_keep",
    )
    private const val APP_PREFIX = "reader_"

    /** Spice mode's settings, without whether it was on when the app closed. */
    private val SPICE_KEYS = setOf(
        "spice_remember", "spice_ratings", "spice_theme", "spice_accent", "spice_account", "spice_lock",
        "spice_screenshots", "spice_hide_recents", "spice_topbar", "spice_site_settings", "spice_theme_vars", "spice_theme_light",
    )

    fun carries(kind: Kind, key: String): Boolean = when (kind) {
        Kind.APP -> key in APP_KEYS || key.startsWith(APP_PREFIX)
        Kind.SPICE -> key in SPICE_KEYS
    }

    /** [all] (a SharedPreferences' contents) as the backup's settings part, typed. */
    fun settingsJson(all: Map<String, *>, kind: Kind): String {
        val o = JSONObject()
        for ((k, v) in all.toSortedMap()) {
            if (!carries(kind, k)) continue
            val typed = when (v) {
                is Boolean -> JSONObject().put("b", v)
                is Int -> JSONObject().put("i", v)
                is Long -> JSONObject().put("l", v)
                is Float -> JSONObject().put("f", v.toDouble())
                is String -> JSONObject().put("s", v)
                is Set<*> -> JSONObject().put("ss", JSONArray(v.filterIsInstance<String>().sorted()))
                else -> null
            } ?: continue
            o.put(k, typed)
        }
        return o.toString()
    }

    /** A backup's settings part, back as values to put (only keys of [kind], only known types). */
    fun settingsFrom(json: String, kind: Kind): Map<String, Any> {
        val o = runCatching { JSONObject(json) }.getOrNull() ?: return emptyMap()
        val out = LinkedHashMap<String, Any>()
        for (k in o.keys()) {
            if (!carries(kind, k)) continue
            val t = o.optJSONObject(k) ?: continue
            val v: Any? = when {
                t.has("b") -> t.optBoolean("b")
                t.has("i") -> t.optInt("i")
                t.has("l") -> t.optLong("l")
                t.has("f") -> t.optDouble("f").toFloat()
                t.has("s") -> t.optString("s")
                t.has("ss") -> t.optJSONArray("ss")?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() }
                else -> null
            }
            if (v != null) out[k] = v
        }
        return out
    }

    // --- The site's data -------------------------------------------------------------------------

    /** Never in a backup: the login, and anything named like a secret. */
    private val SECRET = Regex("^auth$|token|secret|password|session", RegexOption.IGNORE_CASE)
    private const val MAX_SITE_VALUE = 512 * 1024

    /** The page storage (key -> value) without the login, for the backup. */
    fun siteDataJson(storage: JSONObject): String {
        val o = JSONObject()
        for (k in storage.keys()) {
            if (SECRET.containsMatchIn(k)) continue
            val v = storage.opt(k) as? String ?: continue
            if (v.length <= MAX_SITE_VALUE) o.put(k, v)
        }
        return o.toString()
    }

    /** A backup's site data, checked again (the file could have been edited). */
    fun siteDataFrom(json: String): JSONObject? {
        val o = runCatching { JSONObject(json) }.getOrNull() ?: return null
        return JSONObject(siteDataJson(o))
    }

    // --- The file ------------------------------------------------------------------------------

    data class Manifest(
        val kind: Kind,
        val format: Int,
        val createdAt: Long,
        val appVersion: String,
        /** When the comix follow list in it was exported (0: none in it). */
        val followsAt: Long = 0,
        /** Signed in as (comix's display name), if a follow list is in it. */
        val account: String = "",
        val titles: Int = 0,
    ) {
        fun toJson(): String = JSONObject()
            .put("app", "comixium").put("kind", kind.id).put("format", format)
            .put("createdAt", createdAt).put("appVersion", appVersion)
            .put("followsAt", followsAt).put("account", account).put("titles", titles)
            .toString()

        companion object {
            fun from(json: String): Manifest? = runCatching {
                val o = JSONObject(json)
                if (o.optString("app") != "comixium") return null
                val kind = Kind.of(o.optString("kind")) ?: return null
                Manifest(
                    kind, o.optInt("format"), o.optLong("createdAt"), o.optString("appVersion"),
                    o.optLong("followsAt"), o.optString("account"), o.optInt("titles"),
                )
            }.getOrNull()
        }
    }

    class Contents(val manifest: Manifest, val parts: Map<String, ByteArray>) {
        fun text(name: String): String? = parts[name]?.toString(Charsets.UTF_8)
        val covers: Map<String, ByteArray> get() = parts.filterKeys { it.startsWith(COVERS) }.mapKeys { it.key.removePrefix(COVERS) }
        /** comix's own export files (what its Import takes), by name. */
        val follows: Map<String, ByteArray> get() = parts.filterKeys { it.startsWith(FOLLOWS + "manga-list.") }.mapKeys { it.key.removePrefix(FOLLOWS) }
    }

    /** Writes a backup: the manifest and note first, then [parts] (name -> bytes). */
    fun write(out: OutputStream, manifest: Manifest, parts: Map<String, ByteArray>) {
        ZipOutputStream(out).use { zip ->
            fun put(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
            put(MANIFEST, manifest.toJson().toByteArray())
            put(README, readme(manifest, parts.keys).toByteArray())
            for ((name, bytes) in parts) if (allowed(name)) put(name, bytes)
        }
    }

    /** Reads a backup; null if it isn't one. Only the parts a backup has are read, each size-capped. */
    fun read(input: InputStream): Contents? = runCatching {
        var manifest: Manifest? = null
        val parts = LinkedHashMap<String, ByteArray>()
        var total = 0L
        ZipInputStream(input).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.isDirectory) continue
                val name = e.name
                if (name == README) continue
                if (name != MANIFEST && !allowed(name)) continue
                val bytes = readCapped(zip, if (name.startsWith(COVERS)) MAX_COVER else MAX_PART) ?: return null
                total += bytes.size
                if (total > MAX_TOTAL) return null
                if (name == MANIFEST) manifest = Manifest.from(bytes.toString(Charsets.UTF_8)) else parts[name] = bytes
            }
        }
        val m = manifest ?: return null
        if (m.format > FORMAT) return null
        Contents(m, parts)
    }.getOrNull()

    private const val MAX_PART = 16L * 1024 * 1024
    private const val MAX_COVER = 2L * 1024 * 1024
    private const val MAX_TOTAL = 256L * 1024 * 1024
    private val COVER_NAME = Regex("^covers/[A-Za-z0-9]{1,64}\\.img$")
    private val FOLLOW_NAME = Regex("^comix/(manga-list\\.(csv|txt|xml)|history\\.(json|csv)|library\\.(json|csv))$")
    private val TRACKER_NAME = Regex("^trackers/(library\\.(csv|json)|history\\.(csv|json)|myanimelist\\.xml|library-ids\\.(csv|json))$")

    private fun allowed(name: String): Boolean =
        name in setOf(SETTINGS, SITE_DATA, SPICE) || COVER_NAME.matches(name) || FOLLOW_NAME.matches(name) || TRACKER_NAME.matches(name)

    private fun readCapped(input: InputStream, max: Long): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var n = 0L
        while (true) {
            val r = input.read(buf)
            if (r < 0) break
            n += r
            if (n > max) return null
            out.write(buf, 0, r)
        }
        return out.toByteArray()
    }

    /** For a person opening the zip, maybe with comix gone. */
    fun readme(m: Manifest, names: Collection<String>): String = buildString {
        val date = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(m.createdAt))
        appendLine(if (m.kind == Kind.APP) "Comixium backup, $date" else "Comixium spice mode backup, $date")
        appendLine("Made by Comixium ${m.appVersion}. Restore it in the app: More > Backup > Restore" + (if (m.kind == Kind.SPICE) ", or Spice settings > Import." else "."))
        appendLine()
        if (SETTINGS in names) appendLine("settings.json      The app's settings" + if (m.kind == Kind.SPICE) " for spice mode." else ".")
        if (SITE_DATA in names) appendLine("site-data.json     What comix keeps on the phone: its settings, search history, recently viewed, reader choices. Not the login.")
        if (SPICE in names) appendLine("spice.json         Saved titles, reading history and progress kept in spice mode (also importable on its own).")
        if (names.any { it.startsWith(COVERS) }) appendLine("covers/            Their covers.")
        if (names.any { it.startsWith(FOLLOWS) }) {
            val at = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(m.followsAt))
            appendLine("comix/             Your comix account" + (if (m.account.isNotEmpty()) " (${m.account})" else "") + ", as comix listed it on $at:")
            appendLine("  manga-list.csv   the follow list in comix's own format")
            appendLine("  manga-list.txt   the titles' links; comix's Import takes it as \"Plain text file\"")
            appendLine("  manga-list.xml   MyAnimeList XML; comix's Import (MyAnimeList, file), AniList's import and other trackers take it")
            if (FOLLOWS + "history.json" in names) appendLine("  history.json/csv everything read, as the account's History lists it")
            if (FOLLOWS + "library.json" in names) appendLine("  library.json/csv the library as the account lists it")
        }
        if (names.any { it.startsWith(TRACKERS) }) {
            appendLine("trackers/          For trackers and other apps:")
            if (TRACKERS + "library-ids.csv" in names) appendLine("  library-ids.csv/json  each followed title's ids on AniList, MyAnimeList, MangaUpdates, MangaDex, MangaBaka")
            if (TRACKERS + "library.csv" in names) appendLine("  library.csv/json  every title saved or read: status, chapters read, last chapter, and those ids")
            if (TRACKERS + "history.csv" in names) appendLine("  history.csv/json  every title read: the chapter and page reached")
            if (TRACKERS + "myanimelist.xml" in names) appendLine("  myanimelist.xml   for a tracker's MyAnimeList import (AniList: Settings > Import); titles without a MyAnimeList id aren't in it")
        }
        appendLine()
        appendLine("No login, password or downloaded chapters are in it.")
    }
}
