package com.notsonata.comixium.spice

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Spice mode's private reading, kept only on this phone: titles saved, the last chapter read per
 * title (and the page), and the chapters read to the end. Immutable; every change returns a copy.
 * Pure Kotlin, unit-tested. Titles are keyed by the series id (the slug's first part), which stays
 * when the site renames a slug.
 */
data class SpiceData(
    /** Newest first. */
    val library: List<Saved> = emptyList(),
    /** One entry per title, newest first. */
    val history: List<Read> = emptyList(),
    /** Series id -> ids of the chapters read to the end. */
    val read: Map<String, Set<String>> = emptyMap(),
) {
    data class Saved(val slug: String, val title: String, val cover: String, val savedAt: Long) {
        val key: String get() = keyOf(slug)
    }

    data class Read(
        val slug: String,
        val title: String,
        val cover: String,
        /** The chapter's path, `/title/<slug>/<id>-chapter-<n>`. */
        val chapter: String,
        val label: String,
        /** 1-based page reached, and the chapter's page count (0 if unknown). */
        val page: Int,
        val pages: Int,
        val at: Long,
    ) {
        val key: String get() = keyOf(slug)
        /** Where to reopen it: the chapter at that page. */
        val resumePath: String get() = if (page > 1) "$chapter#page=$page" else chapter
    }

    fun isSaved(slug: String) = library.any { it.key == keyOf(slug) }

    fun save(s: Saved): SpiceData = copy(library = listOf(s) + library.filter { it.key != s.key })

    fun unsave(slug: String): SpiceData = copy(library = library.filter { it.key != keyOf(slug) })

    fun lastRead(slug: String): Read? = history.firstOrNull { it.key == keyOf(slug) }

    /** Reading [r]: it becomes the title's entry, at the top. */
    fun record(r: Read): SpiceData {
        val title = r.title.ifBlank { lastRead(r.slug)?.title.orEmpty() }
        val cover = r.cover.ifBlank { lastRead(r.slug)?.cover.orEmpty() }
        return copy(history = (listOf(r.copy(title = title, cover = cover)) + history.filter { it.key != r.key }).take(MAX_HISTORY))
    }

    fun forget(slug: String): SpiceData = copy(history = history.filter { it.key != keyOf(slug) }, read = read - keyOf(slug))

    fun markRead(slug: String, chapterId: String): SpiceData {
        val key = keyOf(slug)
        return copy(read = read + (key to ((read[key] ?: emptySet()) + chapterId)))
    }

    fun readIn(slug: String): Set<String> = read[keyOf(slug)] ?: emptySet()

    /** [other] added to this: the newer entry of a title wins, read chapters add up. */
    fun merge(other: SpiceData): SpiceData {
        val lib = (library + other.library).groupBy { it.key }.values.map { v -> v.maxBy { it.savedAt } }.sortedByDescending { it.savedAt }
        val hist = (history + other.history).groupBy { it.key }.values.map { v -> v.maxBy { it.at } }.sortedByDescending { it.at }.take(MAX_HISTORY)
        val marks = (read.keys + other.read.keys).associateWith { (read[it] ?: emptySet()) + (other.read[it] ?: emptySet()) }
        return SpiceData(lib, hist, marks)
    }

    fun toJson(): String = JSONObject()
        .put("app", "comixium")
        .put("kind", "spice")
        .put("version", VERSION)
        .put("library", JSONArray(library.map {
            JSONObject().put("slug", it.slug).put("title", it.title).put("cover", it.cover).put("savedAt", it.savedAt)
        }))
        .put("history", JSONArray(history.map {
            JSONObject().put("slug", it.slug).put("title", it.title).put("cover", it.cover).put("chapter", it.chapter)
                .put("label", it.label).put("page", it.page).put("pages", it.pages).put("at", it.at)
        }))
        .put("read", JSONObject().apply { read.forEach { (k, v) -> put(k, JSONArray(v.sorted())) } })
        .toString()

    companion object {
        const val VERSION = 1
        const val MAX_HISTORY = 1000

        fun keyOf(slug: String): String = slug.substringBefore('-').trim()

        private val SLUG = Regex("^[A-Za-z0-9][A-Za-z0-9._-]*$")
        private val CHAPTER = Regex("^/title/[A-Za-z0-9][A-Za-z0-9._-]*/\\d+-chapter-[A-Za-z0-9._-]+$")

        /** Reads a saved or exported file; null if it isn't one (wrong kind or not JSON). */
        fun fromJson(json: String): SpiceData? = runCatching {
            val o = JSONObject(json)
            if (o.optString("kind") != "spice") return null
            val lib = o.optJSONArray("library").objects().mapNotNull { x ->
                val slug = x.optString("slug").takeIf { SLUG.matches(it) } ?: return@mapNotNull null
                Saved(slug, x.optString("title"), x.optString("cover").takeIf(::isWebAddress).orEmpty(), x.optLong("savedAt"))
            }
            val hist = o.optJSONArray("history").objects().mapNotNull { x ->
                val slug = x.optString("slug").takeIf { SLUG.matches(it) } ?: return@mapNotNull null
                val chapter = x.optString("chapter").takeIf { CHAPTER.matches(it) } ?: return@mapNotNull null
                Read(
                    slug, x.optString("title"), x.optString("cover").takeIf(::isWebAddress).orEmpty(), chapter,
                    x.optString("label"), x.optInt("page").coerceAtLeast(1), x.optInt("pages").coerceAtLeast(0), x.optLong("at"),
                )
            }
            val marks = o.optJSONObject("read")?.let { r ->
                r.keys().asSequence().associateWith { k ->
                    val a = r.optJSONArray(k)
                    (0 until (a?.length() ?: 0)).mapNotNull { a?.optString(it)?.takeIf { id -> id.all(Char::isDigit) && id.isNotEmpty() } }.toSet()
                }
            } ?: emptyMap()
            SpiceData(lib.distinctBy { it.key }, hist.distinctBy { it.key }, marks)
        }.getOrNull()

        private fun JSONArray?.objects(): List<JSONObject> = (0 until (this?.length() ?: 0)).mapNotNull { this?.optJSONObject(it) }
        private fun isWebAddress(u: String) = u.startsWith("https://")
    }
}

/** [SpiceData] on disk, written atomically. Call from a background thread. */
class SpiceStore(val dir: File) {
    private val file = File(dir, "spice.json")

    @Synchronized
    fun load(): SpiceData = runCatching { if (file.isFile) SpiceData.fromJson(file.readText()) else null }.getOrNull() ?: SpiceData()

    @Synchronized
    fun write(data: SpiceData) {
        dir.mkdirs()
        val tmp = File(dir, "spice.json.tmp")
        tmp.writeText(data.toJson())
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    /** A title's cover, kept beside the data so the lists show it offline. */
    fun coverFile(slug: String): File = File(File(dir, "covers"), SpiceData.keyOf(slug).filter { it.isLetterOrDigit() } + ".img")

    @Synchronized
    fun clear() {
        dir.deleteRecursively()
    }
}
