package com.notsonata.comixium.web

/** Reading comix's list of domains (mycomix.info) and choosing one. Pure Kotlin, unit-tested. */
object DomainList {
    /** comix's hub page: "Bookmark mycomix.info: it always lists our current domains." */
    const val HUB = "https://mycomix.info/"

    /** More than this on the page would be something other than the list. */
    private const val MAX = 8

    // The "Domains" section, up to the next section ("Hub domains" lists mycomix.info itself).
    private val SECTION = Regex("""id="domains-title"(.*?)</section>""", RegexOption.DOT_MATCHES_ALL)
    private val IN_SECTION = Regex("""(?:data-copy|href)="https://([A-Za-z0-9.-]+)/?"""")
    private val COPY = Regex("""data-copy="https://([A-Za-z0-9.-]+)/?"""")
    private val HOST = Regex("^[a-z0-9-]+(\\.[a-z0-9-]+)+$")

    /** The domains the page lists, in its order; empty if it doesn't look like the list. */
    fun parse(html: String): List<String> {
        val section = SECTION.find(html)?.groupValues?.get(1)
        // Without the section (the page changed), only the copy buttons count: links elsewhere on
        // the page may name domains that are no longer used.
        val found = if (section != null) IN_SECTION.findAll(section) else COPY.findAll(html)
        return found.map { it.groupValues[1].lowercase().removePrefix("www.") }
            .filter(::plausible).distinct().toList()
            .takeIf { it.size <= MAX }.orEmpty()
    }

    /** A comix domain ("comix.li"): "comix" in the name, and not the hub itself. */
    fun plausible(host: String): Boolean {
        if (!HOST.matches(host)) return false
        val name = host.substringBefore('.')
        return "comix" in name && !name.startsWith("mycomix")
    }

    /**
     * The domain to use: the one picked before while comix still uses it, else the one the app
     * always started on, else comix's first.
     */
    fun pick(saved: String?, active: List<String>): String = when {
        saved != null && saved in active -> saved
        Site.DEFAULT in active -> Site.DEFAULT
        active.isNotEmpty() -> active.first()
        else -> Site.DEFAULT
    }

    /** The next domain to try after [failed], skipping [tried]; null when none is left. */
    fun next(failed: String, active: List<String>, tried: Set<String>): String? {
        val from = active.indexOf(failed)
        val order = if (from < 0) active else active.drop(from + 1) + active.take(from)
        return order.firstOrNull { it != failed && it !in tried }
    }
}
