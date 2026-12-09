package com.notsonata.comixium.backup

import com.notsonata.comixium.spice.SpiceData
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Lists other apps and trackers can read: JSON, CSV, and MyAnimeList's XML export, the file trackers'
 * "import from MyAnimeList" takes (AniList: Settings → Import), matching titles by their MyAnimeList
 * id. Plain Kotlin, unit-tested.
 */
object TrackerExport {

    /** A title's ids on the trackers comix links to (its page's `links`: al, mal, mu, md, mb). */
    data class Ids(val anilist: String = "", val mal: String = "", val mangaupdates: String = "", val mangadex: String = "", val mangabaka: String = "") {
        val isEmpty: Boolean get() = anilist.isEmpty() && mal.isEmpty() && mangaupdates.isEmpty() && mangadex.isEmpty() && mangabaka.isEmpty()

        fun toJson(): JSONObject = JSONObject().put("anilist", anilist).put("mal", mal).put("mangaupdates", mangaupdates).put("mangadex", mangadex).put("mangabaka", mangabaka)

        companion object {
            private val AL = Regex("anilist\\.co/manga/(\\d+)")
            private val MAL = Regex("myanimelist\\.net/manga/(\\d+)")
            private val MU = Regex("mangaupdates\\.com/series/([A-Za-z0-9]+)")
            private val MD = Regex("mangadex\\.org/title/([0-9a-fA-F-]{36})")
            private val MB = Regex("mangabaka\\.(?:org|dev)/(?:[a-z]+/)?(\\d+)")

            /** From a comix page's `links` object ({"al": "https://anilist.co/manga/1", ...}). */
            fun fromLinks(links: JSONObject?): Ids {
                if (links == null) return Ids()
                fun id(key: String, re: Regex) = links.optString(key).let { re.find(it)?.groupValues?.get(1).orEmpty() }
                return Ids(id("al", AL), id("mal", MAL), id("mu", MU), id("md", MD), id("mb", MB))
            }

            fun fromJson(o: JSONObject?): Ids = if (o == null) Ids() else Ids(
                o.optString("anilist").filter(Char::isDigit), o.optString("mal").filter(Char::isDigit),
                o.optString("mangaupdates").filter(Char::isLetterOrDigit), o.optString("mangadex").filter { it.isLetterOrDigit() || it == '-' },
                o.optString("mangabaka").filter(Char::isDigit),
            )
        }
    }

    /** One title of a library, as trackers see it. */
    data class Entry(
        val title: String,
        val url: String,
        /** "Reading" or "Plan to Read" (MyAnimeList's names). */
        val status: String,
        /** Chapters read, as a tracker counts them (the last one finished). */
        val progress: Int,
        val lastChapter: String,
        val lastChapterUrl: String,
        val page: Int,
        val pages: Int,
        val chaptersFinished: Int,
        val savedAt: Long,
        val lastReadAt: Long,
        val ids: Ids,
    )

    /** Spice mode's library: every title saved or read, newest activity first. */
    fun spiceEntries(data: SpiceData, base: String, ids: (String) -> Ids): List<Entry> {
        val saved = data.library.associateBy { it.key }
        val read = data.history.associateBy { it.key }
        val keys = (data.history.map { it.key } + data.library.map { it.key }).distinct()
        return keys.map { k ->
            val s = saved[k]
            val r = read[k]
            val slug = r?.slug ?: s!!.slug
            Entry(
                title = r?.title?.ifBlank { null } ?: s?.title.orEmpty(),
                url = "$base/title/$slug",
                status = if (r != null) "Reading" else "Plan to Read",
                progress = r?.let { progressOf(it) } ?: 0,
                lastChapter = r?.label.orEmpty(),
                lastChapterUrl = r?.let { base + it.chapter }.orEmpty(),
                page = r?.page ?: 0,
                pages = r?.pages ?: 0,
                chaptersFinished = data.readIn(slug).size,
                savedAt = s?.savedAt ?: 0,
                lastReadAt = r?.at ?: 0,
                ids = ids(k),
            )
        }.sortedByDescending { maxOf(it.lastReadAt, it.savedAt) }
    }

    /** The chapter a tracker would count as read: the last one opened, unless it was left early on. */
    fun progressOf(r: SpiceData.Read): Int {
        val n = chapterNumber(r.chapter) ?: return 0
        val whole = n.toInt()
        val finished = r.pages <= 0 || r.page >= r.pages
        return if (finished) whole else (whole - 1).coerceAtLeast(0)
    }

    private val CHAPTER_NUMBER = Regex("-chapter-(\\d+(?:[.-]\\d+)?)")

    fun chapterNumber(path: String): Double? =
        CHAPTER_NUMBER.find(path)?.groupValues?.get(1)?.replace('-', '.')?.toDoubleOrNull()

    private val INITIAL_DATA = Regex("<script[^>]*id=\"initial-data\"[^>]*>([\\s\\S]*?)</script>")

    /**
     * Series [hid]'s ids from its comix page (the page's data, `#initial-data`): empty ids if comix
     * lists none, null if it isn't a series page (a Cloudflare check, an error page).
     */
    fun idsInPage(html: String, hid: String): Ids? {
        val json = INITIAL_DATA.find(html)?.groupValues?.get(1) ?: return null
        val data = runCatching { JSONObject(json) }.getOrNull() ?: return null
        var found: Ids? = null
        fun walk(o: Any?, depth: Int) {
            if (found != null || depth > 8) return
            when (o) {
                is JSONObject -> {
                    if (o.optString("hid") == hid && o.has("links")) { found = fromLinksAny(o.opt("links")); return }
                    for (k in o.keys()) walk(o.opt(k), depth + 1)
                }
                is JSONArray -> for (i in 0 until o.length()) walk(o.opt(i), depth + 1)
            }
        }
        walk(data.opt("queries") ?: data, 0)
        return found
    }

    private fun fromLinksAny(v: Any?): Ids = if (v is JSONObject) Ids.fromLinks(v) else Ids()

    /** Titles of a list with their ids, for mapping them to a tracker. */
    fun idsCsv(rows: List<Pair<String, Ids>>): String = csv(
        listOf("url", "anilist_id", "mal_id", "mangaupdates_id", "mangadex_id", "mangabaka_id"),
        rows.map { (url, i) -> listOf(url, i.anilist, i.mal, i.mangaupdates, i.mangadex, i.mangabaka) },
    )

    fun idsJson(rows: List<Pair<String, Ids>>): String =
        JSONArray(rows.map { (url, i) -> JSONObject().put("url", url).put("ids", i.toJson()) }).toString(1)

    // --- Writing ---------------------------------------------------------------------------------

    private val HEADER = listOf(
        "title", "url", "status", "chapters_read", "last_chapter", "last_chapter_url", "page", "pages", "chapters_finished",
        "saved_at", "last_read_at", "anilist_id", "mal_id", "mangaupdates_id", "mangadex_id", "mangabaka_id",
    )

    fun libraryCsv(entries: List<Entry>): String = csv(HEADER, entries.map { e ->
        listOf(
            e.title, e.url, e.status, e.progress.toString(), e.lastChapter, e.lastChapterUrl, e.page.toString(), e.pages.toString(),
            e.chaptersFinished.toString(), iso(e.savedAt), iso(e.lastReadAt),
            e.ids.anilist, e.ids.mal, e.ids.mangaupdates, e.ids.mangadex, e.ids.mangabaka,
        )
    })

    fun libraryJson(entries: List<Entry>): String = JSONArray(entries.map { e ->
        JSONObject()
            .put("title", e.title).put("url", e.url).put("status", e.status).put("chapters_read", e.progress)
            .put("last_chapter", e.lastChapter).put("last_chapter_url", e.lastChapterUrl).put("page", e.page).put("pages", e.pages)
            .put("chapters_finished", e.chaptersFinished).put("saved_at", iso(e.savedAt)).put("last_read_at", iso(e.lastReadAt))
            .put("ids", e.ids.toJson())
    }).toString(1)

    /** Every title read, with the chapter and page reached. */
    fun historyCsv(data: SpiceData, base: String): String = csv(
        listOf("title", "url", "chapter", "chapter_url", "page", "pages", "read_at"),
        data.history.map { r -> listOf(r.title, "$base/title/${r.slug}", r.label, base + r.chapter, r.page.toString(), r.pages.toString(), iso(r.at)) },
    )

    fun historyJson(data: SpiceData, base: String): String = JSONArray(data.history.map { r ->
        JSONObject().put("title", r.title).put("url", "$base/title/${r.slug}").put("chapter", r.label).put("chapter_url", base + r.chapter)
            .put("page", r.page).put("pages", r.pages).put("read_at", iso(r.at))
            .put("chapters_finished", JSONArray(data.readIn(r.slug).sorted()))
    }).toString(1)

    /**
     * MyAnimeList's export format, for trackers' "import from MyAnimeList" (AniList: Settings →
     * Import). Only titles with a MyAnimeList id can be matched there; the rest are left out.
     */
    fun malXml(entries: List<Entry>): String = buildString {
        val withId = entries.filter { it.ids.mal.isNotEmpty() }
        append("<?xml version=\"1.0\" encoding=\"UTF-8\" ?>\n<myanimelist>\n")
        append("  <myinfo>\n    <user_export_type>2</user_export_type>\n")
        append("    <user_total_manga>").append(withId.size).append("</user_total_manga>\n")
        append("    <user_total_reading>").append(withId.count { it.status == "Reading" }).append("</user_total_reading>\n")
        append("    <user_total_plantoread>").append(withId.count { it.status == "Plan to Read" }).append("</user_total_plantoread>\n")
        append("  </myinfo>\n")
        for (e in withId) {
            append("  <manga>\n")
            append("    <manga_mangadb_id>").append(e.ids.mal).append("</manga_mangadb_id>\n")
            append("    <manga_title>").append(cdata(e.title)).append("</manga_title>\n")
            append("    <manga_volumes>0</manga_volumes>\n    <manga_chapters>0</manga_chapters>\n    <my_id>0</my_id>\n")
            append("    <my_read_volumes>0</my_read_volumes>\n")
            append("    <my_read_chapters>").append(e.progress).append("</my_read_chapters>\n")
            append("    <my_start_date>").append(day(e.lastReadAt.takeIf { e.status == "Reading" } ?: 0)).append("</my_start_date>\n")
            append("    <my_finish_date>0000-00-00</my_finish_date>\n")
            append("    <my_scanalation_group>").append(cdata("")).append("</my_scanalation_group>\n")
            append("    <my_score>0</my_score>\n    <my_storage></my_storage>\n")
            append("    <my_status>").append(e.status).append("</my_status>\n")
            append("    <my_comments>").append(cdata("")).append("</my_comments>\n")
            append("    <my_times_read>0</my_times_read>\n    <my_tags>").append(cdata("")).append("</my_tags>\n")
            append("    <my_reread_value></my_reread_value>\n    <update_on_import>1</update_on_import>\n")
            append("  </manga>\n")
        }
        append("</myanimelist>\n")
    }

    private fun cdata(s: String) = "<![CDATA[" + s.replace("]]>", "]]]]><![CDATA[>") + "]]>"

    private fun iso(at: Long): String =
        if (at <= 0) "" else SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(at))

    private fun day(at: Long): String =
        if (at <= 0) "0000-00-00" else SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(at))

    // --- CSV -------------------------------------------------------------------------------------

    fun csv(header: List<String>, rows: List<List<String>>): String = buildString {
        append(header.joinToString(",") { cell(it) }).append("\r\n")
        for (r in rows) append(r.joinToString(",") { cell(it) }).append("\r\n")
    }

    private fun cell(s: String): String {
        // A leading = + - @ would run as a formula in a spreadsheet.
        val safe = if (s.isNotEmpty() && s[0] in "=+-@" && s.toDoubleOrNull() == null) "'$s" else s
        return if (safe.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
    }

    /**
     * Any list of JSON objects as a table: one column per value found (nested keys joined with a
     * dot, lists of plain values joined with "; ", lists of objects kept as JSON). For comix's own
     * lists, whose fields aren't known here.
     */
    fun flatten(items: JSONArray, maxColumns: Int = 200): String {
        val rows = ArrayList<Map<String, String>>()
        val columns = LinkedHashSet<String>()
        for (i in 0 until items.length()) {
            val o = items.optJSONObject(i) ?: continue
            val row = LinkedHashMap<String, String>()
            walk(o, "", row)
            row.keys.forEach { if (columns.size < maxColumns) columns += it }
            rows += row
        }
        val header = columns.toList()
        return csv(header, rows.map { r -> header.map { r[it].orEmpty() } })
    }

    private fun walk(o: JSONObject, prefix: String, out: MutableMap<String, String>) {
        for (k in o.keys()) {
            val name = if (prefix.isEmpty()) k else "$prefix.$k"
            when (val v = o.opt(k)) {
                null, JSONObject.NULL -> out[name] = ""
                is JSONObject -> walk(v, name, out)
                is JSONArray -> {
                    val plain = (0 until v.length()).all { v.opt(it) !is JSONObject && v.opt(it) !is JSONArray }
                    out[name] = if (plain) (0 until v.length()).joinToString("; ") { v.opt(it).toString() } else v.toString()
                }
                else -> out[name] = v.toString()
            }
        }
    }
}
