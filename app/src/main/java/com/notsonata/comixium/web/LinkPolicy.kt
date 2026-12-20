package com.notsonata.comixium.web

import java.net.URI
import java.net.URLDecoder

sealed interface LinkAction {
    /** Let the WebView load it (site pages, iframes, captcha flows). */
    data object Internal : LinkAction
    /** Open in a Custom Tab (external sites the user tapped on). */
    data class External(val url: String) : LinkAction
    /** Hand to Android (mailto:, intent:, market: ...). */
    data class System(val url: String) : LinkAction
    /** Swallow (ads, popunders, redirects nobody tapped). */
    data object Block : LinkAction
    /** Google's sign-in inside a sign-in the site started: Google refuses it inside apps, so the user is told instead. */
    data object GoogleInApp : LinkAction
}

object LinkPolicy {
    private val PASS_THROUGH_SCHEMES = setOf("about", "data", "blob", "javascript")

    /**
     * [signingIn]: the page is in a sign-in the site started ([startsSignIn]), e.g. comix's Connect
     * MangaBaka or Connect AniList. Every page of it stays in the WebView, where the site's login is:
     * in a browser tab the tracker would send the user back to the site without it, and comix answers
     * `{"message":"Unauthenticated."}`.
     */
    fun decide(url: String, hasGesture: Boolean, isMainFrame: Boolean, adBlocker: AdBlocker, signingIn: Boolean = false): LinkAction {
        if (!isMainFrame) return LinkAction.Internal
        val scheme = Site.schemeOf(url) ?: return LinkAction.Block
        if (scheme in PASS_THROUGH_SCHEMES) return LinkAction.Internal
        if (scheme != "http" && scheme != "https") {
            return if (hasGesture) LinkAction.System(url) else LinkAction.Block
        }
        val host = Site.hostOf(url) ?: return LinkAction.Block
        if (Site.isSiteHost(host)) return LinkAction.Internal
        if (host == "cloudflare.com" || host.endsWith(".cloudflare.com")) return LinkAction.Internal
        if (adBlocker.enabled && adBlocker.isBlockedHost(host)) return LinkAction.Block
        if (signingIn || startsSignIn(url)) return if (host in GOOGLE_SIGN_IN) LinkAction.GoogleInApp else LinkAction.Internal
        if (!hasGesture) return LinkAction.Block
        return LinkAction.External(url)
    }

    /**
     * A tracker's sign-in that comes back to the site (comix's Connect MangaBaka / AniList): on one of
     * [TRACKER_AUTHORIZE]'s hosts, its `redirect_uri` on one of the site's domains, or its authorize
     * page coming back to a website (a comix domain the app doesn't know yet) or naming none. Only
     * those hosts, so nothing else (an ad's redirect) gets into the WebView this way; the app's own
     * MangaBaka sign-in (back to the app) isn't one.
     */
    fun startsSignIn(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return false
        val authorize = TRACKER_AUTHORIZE[host] ?: return false
        val params = uri.rawQuery.orEmpty().split('&').mapNotNull { part ->
            val k = part.substringBefore('=')
            if (k.isEmpty()) null else decode(k) to decode(part.substringAfter('=', ""))
        }.toMap()
        val atAuthorize = uri.path.orEmpty().trimEnd('/') == authorize
        val back = params["redirect_uri"] ?: return atAuthorize
        return Site.isSiteUrl(back) || (atAuthorize && Site.schemeOf(back).let { it == "https" || it == "http" })
    }

    private fun decode(s: String): String = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)

    /** Tracker authorize pages (host to path) comix's Sync tab sends the user to. */
    private val TRACKER_AUTHORIZE = mapOf(
        "mangabaka.org" to "/auth/oauth2/authorize",
        "anilist.co" to "/api/v2/oauth/authorize",
    )

    /** Google's sign-in pages: refused inside an app's WebView (Google's rule), whatever the site. */
    private val GOOGLE_SIGN_IN = setOf("accounts.google.com")
}
