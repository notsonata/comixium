package com.notsonata.comixium.web

/** Everything the app knows about the site's domains and URL structure. Pure Kotlin, unit-tested. */
object Site {
    /** comix's domains as mycomix.info listed them when this version was made (the app keeps a fresher copy, see Domains). */
    val BUILT_IN = listOf("comix.li", "comix.st", "comix.ws")

    /** Domains comix has left. Still the site (links, and the data the app kept there), never opened. */
    val RETIRED = listOf("comix.to")

    /** Where the app starts when nothing was picked: the domain it always used, while comix still lists it. */
    const val DEFAULT = "comix.ws"

    /** The domains comix uses now, in its own order: the ones to switch between. */
    @Volatile var active: List<String> = BUILT_IN
        private set

    /** Every domain counted as the site: the active ones, and the ones comix has left. */
    @Volatile var known: Set<String> = (BUILT_IN + RETIRED).toSet()
        private set

    /** Where the page script and its messages are allowed (every known domain and its subdomains). */
    @Volatile var originRules: Set<String> = rulesFor(known)
        private set

    /** The domain new loads go to (kept here for code that has no engine at hand). */
    @Volatile var current: String = DEFAULT

    /** Takes in what the app knows now: [now] in use, [others] left behind. */
    @Synchronized
    fun learn(now: List<String>, others: Collection<String>) {
        if (now.isEmpty()) return
        active = now
        known = (now + others + BUILT_IN + RETIRED).toSet()
        val rules = rulesFor(known)
        if (rules != originRules) originRules = rules
    }

    private fun rulesFor(domains: Set<String>): Set<String> = domains.flatMap { listOf("https://$it", "https://*.$it") }.toSet()

    /** The site domain [host] belongs to ("www.comix.li" → "comix.li"), or null if it isn't the site. */
    fun domainOf(host: String?): String? {
        if (host.isNullOrEmpty()) return null
        val h = host.lowercase()
        return known.firstOrNull { h == it || h.endsWith(".$it") }
    }

    private val URL_PARTS = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*):(?://(?:[^/?#@]*@)?([^/?#:]*)(?::\\d+)?)?([^?#]*)(\\?[^#]*)?(#.*)?$")

    fun schemeOf(url: String?): String? = url?.let { URL_PARTS.find(it.trim())?.groupValues?.get(1)?.lowercase() }

    fun hostOf(url: String?): String? =
        url?.let { URL_PARTS.find(it.trim())?.groupValues?.get(2)?.lowercase()?.ifEmpty { null } }

    fun isSiteHost(host: String?): Boolean = domainOf(host) != null

    fun isSiteUrl(url: String?): Boolean = isSiteHost(hostOf(url))

    private val READER_PATH = Regex("^/title/[^/]+/\\d+-chapter-[^/?#]+/?$")

    fun isReaderPath(path: String?): Boolean = path != null && READER_PATH.matches(path)

    fun isReaderUrl(url: String?): Boolean = isSiteUrl(url) && isReaderPath(pathOnly(url))

    private val TITLE_PATH = Regex("^/title/[^/]+/?$")

    /** A series page (not a chapter). */
    fun isTitleUrl(url: String?): Boolean = isSiteUrl(url) && TITLE_PATH.matches(pathOnly(url))

    /** The page comix sends visitors of a domain it's leaving to ("We're moving to a new domain"). */
    const val MOVE_PATH = "/user/domain-move"

    fun isMovePage(url: String?): Boolean = isSiteUrl(url) && pathOnly(url).trimEnd('/') == MOVE_PATH

    fun url(domain: String, path: String): String = "https://$domain" + (if (path.startsWith("/")) path else "/$path")

    /** Same path on another domain (switching domains, or falling back from one that's down). */
    fun swapDomain(url: String, domain: String): String = url(domain, pathOf(url))

    /** True if two site URLs/paths point at the same page (ignoring domain, trailing slash and "/home"). */
    fun samePage(a: String?, b: String?): Boolean {
        fun norm(x: String?): String {
            val p = if (x == null) "/" else if (x.startsWith("/")) x else pathOf(x)
            val noFrag = p.substringBefore('#')
            val path = noFrag.substringBefore('?').trimEnd('/').ifEmpty { "/" }.let { if (it == "/home") "/" else it }
            val query = noFrag.substringAfter('?', "")
            return if (query.isEmpty()) path else "$path?$query"
        }
        return norm(a) == norm(b)
    }

    /** Path only, without query or fragment. */
    fun pathOnly(url: String?): String {
        val m = url?.let { URL_PARTS.find(it.trim()) } ?: return "/"
        return m.groupValues[3].ifEmpty { "/" }
    }

    /** The path+query+fragment part of a site URL, or "/" for anything else. */
    fun pathOf(url: String?): String {
        if (!isSiteUrl(url)) return "/"
        val m = URL_PARTS.find(url!!.trim()) ?: return "/"
        return m.groupValues[3].ifEmpty { "/" } + m.groupValues[4] + m.groupValues[5]
    }
}
