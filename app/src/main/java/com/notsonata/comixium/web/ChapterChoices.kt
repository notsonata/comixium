package com.notsonata.comixium.web

import com.notsonata.comixium.offline.ChapterLink
import com.notsonata.comixium.offline.PageCollector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * "Prefer scanlator", app side. A reader page asks for the chapter it shows; the hidden finder page
 * (shared with series downloads) searches the series page's chapter list for the numbers around it,
 * and the page is told where Prev and Next go ([ChapterChoice]). Answers are kept per chapter for
 * the session, so changing the preferred group or reopening a chapter needs no new look-up.
 */
class ChapterChoices(
    /** The hidden page to look up in (spice mode uses its own profile's). */
    private val finder: () -> PageCollector,
    private val online: () -> Boolean,
    private val domain: () -> String,
) {
    /** A chapter's versions were found: pages showing [path] can be told. */
    var onFound: ((path: String) -> Unit)? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val found = object : LinkedHashMap<String, List<ChapterChoice.Row>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<ChapterChoice.Row>>?) = size > KEEP
    }
    private val looking = mutableSetOf<String>()

    /** The page call for a page showing [path] with [preferred] as its series' group, once known. */
    fun callFor(path: String, preferred: String): String? {
        val link = ChapterLink.parse(path) ?: return null
        val rows = found[link.path] ?: return null
        return "window.__comixium && window.__comixium.setChapterChoice && window.__comixium.setChapterChoice(" +
            toJson(link.path, ChapterChoice.pick(rows, link.path, preferred)) + ")"
    }

    /** Looks the chapter at [path] up, unless it's known or under way, or there's no connection. */
    fun request(path: String) {
        val link = ChapterLink.parse(path) ?: return
        if (found.containsKey(link.path)) { onFound?.invoke(link.path); return }
        val numbers = ChapterChoice.searches(link.number)
        if (numbers.isEmpty() || !online() || !looking.add(link.path)) return
        scope.launch {
            try {
                val pc = finder()
                val r = pc.collect(Site.url(domain(), link.seriesPath), PageCollector.Job("versions", numbers = numbers))
                if (r is PageCollector.Result.Rows && r.rows.isNotEmpty()) {
                    found[link.path] = r.rows.map { ChapterChoice.Row(it.path, it.number, it.group, it.likes) }
                    onFound?.invoke(link.path)
                }
            } finally {
                looking.remove(link.path)
                finder().releaseWhenIdle(IDLE_RELEASE_MS)
            }
        }
    }

    private fun toJson(path: String, p: ChapterChoice.Picks): String {
        fun pick(x: ChapterChoice.Pick?): Any = x?.let {
            JSONObject().put("path", it.path).put("number", it.number).put("group", it.group).put("how", it.how)
        } ?: JSONObject.NULL
        return JSONObject()
            .put("path", path)
            .put("prev", pick(p.prev))
            .put("next", pick(p.next))
            .put("current", p.current)
            .put("groups", JSONArray(p.groups))
            .toString()
    }

    private companion object {
        const val KEEP = 40
        const val IDLE_RELEASE_MS = 90_000L
    }
}
