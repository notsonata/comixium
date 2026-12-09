package com.notsonata.comixium.web

import com.notsonata.comixium.offline.OfflineServer

/**
 * Whether an answer from comix means the site is down, rather than one request failing. Then the app
 * acts as if offline for a while: a downloaded chapter opens from the phone, and the site's error
 * messages are hidden. Plain Kotlin, for tests.
 */
object SiteDown {
    /** Cloudflare's "comix's own server didn't answer" codes: the whole site, whatever was asked. */
    private val ORIGIN = setOf(520, 521, 522, 523, 524, 525, 526, 530)

    /** [knownDown]: the site already said so a moment ago, and any of its answers keeps that going. */
    fun says(url: String, status: Int, headers: Map<String, String>?, mainFrame: Boolean, knownDown: Boolean = false): Boolean {
        if (!Site.isSiteUrl(url)) return false
        val down = status in ORIGIN || status == 502 || status == 504 || (status == 503 && !challenge(headers))
        if (!down) return false
        if (mainFrame || status in ORIGIN) return true
        if (!Site.pathOnly(url).startsWith("/api/")) return false
        // Gateway errors and 503 can be one part of the site (an AniList link, say): only what a chapter
        // needs (its data, the account's state for it, its comments) counts, until the site is known to be down.
        return knownDown || OfflineServer.chapterIdOfApi(url) != null || OfflineServer.chapterIdOfState(url) != null ||
            OfflineServer.answerKey(url) != null
    }

    /** Cloudflare checking the browser (it marks those), not the site being down. */
    private fun challenge(headers: Map<String, String>?): Boolean =
        headers.orEmpty().any { (k, _) -> k.equals("cf-mitigated", ignoreCase = true) }
}
