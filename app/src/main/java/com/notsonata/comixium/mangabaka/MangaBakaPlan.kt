package com.notsonata.comixium.mangabaka

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * MangaBaka sync, the parts that are plain logic (unit-tested): signing in (OAuth 2 with PKCE, as
 * MangaBaka's guide has it for phone apps: no secret), reading its answers, and deciding what to
 * write. The rules: a title not in the MangaBaka library is added (private, unless chosen
 * otherwise); one already there only ever gets more chapters read, never fewer, and "plan to read"
 * becomes "reading" once a chapter is opened. Nothing is ever removed from MangaBaka.
 */
object MangaBakaPlan {
    const val CLIENT_ID = "XdjdBhxgrQPzzanWugXmwSzMfDkAuojS"
    /** Registered with the app on MangaBaka; must match exactly. */
    const val REDIRECT = "com.notsonata.comixium:/oauth/mangabaka"
    const val REDIRECT_SCHEME = "com.notsonata.comixium"
    const val REDIRECT_PATH = "/oauth/mangabaka"
    const val AUTHORIZE = "https://mangabaka.org/auth/oauth2/authorize"
    const val TOKEN = "https://mangabaka.org/auth/oauth2/token"
    const val REVOKE = "https://mangabaka.org/auth/oauth2/revoke"
    const val API = "https://api.mangabaka.org"
    /** openid is required by the API; offline_access gives the refresh token. */
    const val SCOPES = "openid profile library.read library.write offline_access"
    /** MangaBaka takes up to 100 entries per batch. */
    const val BATCH = 100
    /** The list spice titles go on, made when it isn't there. */
    const val SPICE_LIST = "Comixium: Spice"

    // --- Signing in ------------------------------------------------------------------------------

    /** A PKCE code verifier from 32 random bytes (43 characters, base64url). */
    fun verifier(random: ByteArray): String = b64url(random)

    /** Its S256 challenge. */
    fun challenge(verifier: String): String = b64url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

    private fun b64url(b: ByteArray): String = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(b)

    fun authorizeUrl(state: String, challenge: String): String = AUTHORIZE + "?" + form(
        "response_type" to "code", "client_id" to CLIENT_ID, "redirect_uri" to REDIRECT, "scope" to SCOPES,
        "state" to state, "code_challenge" to challenge, "code_challenge_method" to "S256",
    )

    fun codeRequest(code: String, verifier: String): String = form(
        "grant_type" to "authorization_code", "code" to code, "redirect_uri" to REDIRECT, "client_id" to CLIENT_ID, "code_verifier" to verifier,
    )

    fun refreshRequest(refresh: String): String = form("grant_type" to "refresh_token", "refresh_token" to refresh, "client_id" to CLIENT_ID)

    fun revokeRequest(refresh: String): String = form("token" to refresh, "token_type_hint" to "refresh_token", "client_id" to CLIENT_ID)

    fun form(vararg pairs: Pair<String, String>): String =
        pairs.joinToString("&") { (k, v) -> URLEncoder.encode(k, "UTF-8") + "=" + URLEncoder.encode(v, "UTF-8").replace("+", "%20") }

    data class Tokens(val access: String, val refresh: String?, val expiresAt: Long)

    /** A token answer; null if it isn't one (an `error` answer). */
    fun tokens(json: String, now: Long): Tokens? = runCatching {
        val o = JSONObject(json)
        val access = o.optString("access_token").takeIf { it.isNotEmpty() } ?: return null
        val expires = o.optLong("expires_in", 3600).coerceIn(60, 365L * 24 * 3600)
        Tokens(access, o.optString("refresh_token").takeIf { it.isNotEmpty() }, now + expires * 1000)
    }.getOrNull()

    /** The account's name, from /v1/my/profile. */
    fun profileName(json: String): String? = runCatching {
        val d = JSONObject(json).getJSONObject("data")
        listOf("preferred_username", "nickname").map { d.optString(it) }.firstOrNull { it.isNotBlank() && it != "null" } ?: "your account"
    }.getOrNull()

    // --- Matching ------------------------------------------------------------------------------

    /**
     * The MangaBaka series from /v1/source/<tracker>/<id>: the first one listed, or the series it was
     * merged into. Null if there's none.
     */
    fun seriesFromSource(json: String): Int? = runCatching {
        val list = JSONObject(json).getJSONObject("data").optJSONArray("series") ?: return null
        val s = list.optJSONObject(0) ?: return null
        val merged = s.optInt("merged_with", 0)
        if (s.optString("state") == "merged" && merged > 0) merged else s.optInt("id", 0).takeIf { it > 0 }
    }.getOrNull()

    // --- What to write -------------------------------------------------------------------------

    /** A title as read here: MangaBaka series, "reading" or "plan_to_read", chapters read, first read. */
    data class Local(val series: Int, val state: String, val progress: Int, val startDate: String? = null)

    /** The entry MangaBaka has. */
    data class Remote(val series: Int, val state: String, val progress: Double)

    /** One entry to send: only the fields set are changed. */
    data class Write(val series: Int, val state: String? = null, val progress: Int? = null, val private: Boolean? = null, val startDate: String? = null) {
        val isCreate: Boolean get() = private != null
    }

    /** The library entries of /v1/my/library/batch. */
    fun remote(json: String): Map<Int, Remote> = runCatching {
        val a = JSONObject(json).optJSONArray("data") ?: return emptyMap()
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optInt("series_id", 0).takeIf { it > 0 } ?: return@mapNotNull null
            id to Remote(id, o.optString("state"), if (o.isNull("progress_chapter")) 0.0 else o.optDouble("progress_chapter", 0.0))
        }.toMap()
    }.getOrDefault(emptyMap())

    private val BEFORE_READING = setOf("plan_to_read", "considering")

    /** What to send so MangaBaka has [locals], given the entries it has ([remote]); new ones go in [private] or not. */
    fun plan(locals: List<Local>, remote: Map<Int, Remote>, private: Boolean): List<Write> = locals.mapNotNull { l ->
        val r = remote[l.series]
        if (r == null) {
            Write(l.series, l.state, l.progress.takeIf { it > 0 }, private, l.startDate.takeIf { l.state == "reading" })
        } else {
            val more = l.progress.takeIf { it > r.progress }
            val reading = "reading".takeIf { l.state == "reading" && r.state in BEFORE_READING }
            if (more == null && reading == null) null else Write(l.series, reading, more)
        }
    }

    /** The titles changed since they were last sent ([sent]: series -> [stamp]). */
    fun changed(locals: List<Local>, sent: Map<Int, String>): List<Local> = locals.filter { sent[it.series] != stamp(it) }

    fun stamp(l: Local) = "${l.state}|${l.progress}"

    /**
     * The body of POST /v1/my/library/batch. New entries go on [list] (`lists` replaces an entry's
     * lists, so it's only sent for entries made here; ones already there are put on it one by one).
     */
    fun batchBody(writes: List<Write>, list: Int? = null): String = JSONArray(writes.map { w ->
        JSONObject().put("series_id", w.series).apply {
            w.state?.let { put("state", it) }
            w.progress?.let { put("progress_chapter", it) }
            w.private?.let { put("is_private", it) }
            w.startDate?.let { put("start_date", it) }
            if (w.isCreate && list != null) put("lists", JSONArray(listOf(list)))
        }
    }).toString()

    // --- The spice list --------------------------------------------------------------------------

    /** The id of the list called [name] in /v2/my/library/lists, or null. */
    fun listId(json: String, name: String = SPICE_LIST): Int? = runCatching {
        val a = JSONObject(json).optJSONArray("data") ?: return null
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }
            .firstOrNull { it.optString("name").trim().equals(name, ignoreCase = true) }?.optInt("id", 0)?.takeIf { it > 0 }
    }.getOrNull()

    fun newListBody(private: Boolean, name: String = SPICE_LIST): String = JSONObject().put("name", name).put("is_private", private).toString()

    /** The id of a list just made (POST /v2/my/library/lists). */
    fun createdListId(json: String): Int? = runCatching { JSONObject(json).getJSONObject("data").optInt("id", 0).takeIf { it > 0 } }.getOrNull()
}
