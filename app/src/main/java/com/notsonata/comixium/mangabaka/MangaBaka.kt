package com.notsonata.comixium.mangabaka

import android.content.Context
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import com.notsonata.comixium.BuildConfig
import com.notsonata.comixium.backup.TrackerExport
import com.notsonata.comixium.spice.SpiceData
import com.notsonata.comixium.web.WebEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Spice mode's reading, synced to the user's MangaBaka library (opt-in). Signed-in comix accounts
 * have comix's own MangaBaka sync (its account page, Import / Export / Sync); spice mode's private
 * reading never reaches comix, so the app sends it itself: each title read or saved, as a private
 * entry unless chosen otherwise, its chapters read only ever going up. Nothing is removed there.
 *
 * Signing in is MangaBaka's OAuth with PKCE in a browser tab ([MangaBakaRedirectActivity] gets the
 * answer); the tokens stay in their own preferences file, left out of every backup.
 */
class MangaBaka(private val app: Context, private val engine: WebEngine) {
    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val tokenLock = Mutex()

    /** The MangaBaka account's name while connected, else null. */
    var account by mutableStateOf(prefs.getString(K_NAME, null)?.takeIf { prefs.contains(K_REFRESH) || prefs.contains(K_ACCESS) }); private set
    var autoSync by mutableStateOf(prefs.getBoolean(K_AUTO, true)); private set
    var privateEntries by mutableStateOf(prefs.getBoolean(K_PRIVATE, true)); private set
    /** How the last sync went ("12 titles up to date · 2 not on MangaBaka"), and when. */
    var status by mutableStateOf(prefs.getString(K_STATUS, "").orEmpty()); private set
    var running by mutableStateOf(false); private set
    var connecting by mutableStateOf(false); private set

    /** Spice entries sync by themselves: what spice mode shows (its tag, More) while on. */
    val syncActive: Boolean get() = account != null && autoSync

    /** For More's Sync row: who's signed in and how the last sync went, or what it would do. */
    fun summary(): String = account?.let { a -> "Signed in as $a" + (status.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "") }
        ?: "Sync what spice mode reads to your MangaBaka library"

    fun updateAutoSync(on: Boolean) { autoSync = on; prefs.edit { putBoolean(K_AUTO, on) } }
    fun updatePrivate(on: Boolean) { privateEntries = on; prefs.edit { putBoolean(K_PRIVATE, on) } }

    // --- Signing in ------------------------------------------------------------------------------

    /** Opens MangaBaka's sign-in in a browser tab; the answer comes back to [onRedirect]. */
    fun signIn(context: Context) {
        val random = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val verifier = MangaBakaPlan.verifier(random)
        val state = MangaBakaPlan.verifier(ByteArray(16).also { SecureRandom().nextBytes(it) })
        prefs.edit(commit = true) { putString(K_VERIFIER, verifier); putString(K_STATE, state) }
        val url = MangaBakaPlan.authorizeUrl(state, MangaBakaPlan.challenge(verifier))
        runCatching { CustomTabsIntent.Builder().build().launchUrl(context, Uri.parse(url)) }
            .onFailure { note("Couldn't open a browser for MangaBaka's sign-in") }
    }

    /** MangaBaka's sign-in sent the user back ([uri] is the registered redirect with code and state). */
    fun onRedirect(uri: Uri) {
        if (uri.scheme != MangaBakaPlan.REDIRECT_SCHEME || uri.path != MangaBakaPlan.REDIRECT_PATH) return
        val expected = prefs.getString(K_STATE, null)
        val verifier = prefs.getString(K_VERIFIER, null)
        prefs.edit { remove(K_STATE); remove(K_VERIFIER) }
        val error = uri.getQueryParameter("error")
        val code = uri.getQueryParameter("code")
        if (error != null) { note(if (error == "access_denied") "Sign-in cancelled" else "MangaBaka refused the sign-in ($error)"); return }
        // Not the sign-in this app started: ignored.
        if (code == null || verifier == null || expected == null || uri.getQueryParameter("state") != expected) return
        connecting = true
        scope.launch {
            val tokens = withContext(Dispatchers.IO) {
                post(MangaBakaPlan.TOKEN, MangaBakaPlan.codeRequest(code, verifier))?.let { MangaBakaPlan.tokens(it, System.currentTimeMillis()) }
            }
            if (tokens == null) { connecting = false; note("Couldn't sign in to MangaBaka. Try again."); return@launch }
            keep(tokens)
            val name = withContext(Dispatchers.IO) { get("/v1/my/profile", tokens.access)?.let(MangaBakaPlan::profileName) } ?: "your account"
            prefs.edit { putString(K_NAME, name) }
            account = name
            connecting = false
            sync()
        }
    }

    /** Stops syncing and lets go of the sign-in (MangaBaka is told to forget it). */
    fun signOut() {
        val refresh = prefs.getString(K_REFRESH, null)
        prefs.edit { listOf(K_ACCESS, K_REFRESH, K_EXPIRES, K_NAME, K_SENT, K_NO_MATCH, K_STATUS, K_LIST, K_LISTED).forEach(::remove) }
        account = null
        status = ""
        if (refresh != null) scope.launch(Dispatchers.IO) { post(MangaBakaPlan.REVOKE, MangaBakaPlan.revokeRequest(refresh)) }
    }

    private fun keep(t: MangaBakaPlan.Tokens) {
        // A refresh token is good once: the new one is kept at once (MangaBaka's guide).
        prefs.edit(commit = true) {
            putString(K_ACCESS, t.access)
            putLong(K_EXPIRES, t.expiresAt)
            t.refresh?.let { putString(K_REFRESH, it) }
        }
    }

    /** A usable access token, refreshed when it's within a day of expiring; null if signed out. */
    private suspend fun accessToken(): String? = tokenLock.withLock {
        val access = prefs.getString(K_ACCESS, null)
        if (access != null && prefs.getLong(K_EXPIRES, 0) - System.currentTimeMillis() > DAY) return@withLock access
        val refresh = prefs.getString(K_REFRESH, null) ?: return@withLock access
        val answer = withContext(Dispatchers.IO) { post(MangaBakaPlan.TOKEN, MangaBakaPlan.refreshRequest(refresh), keepError = true) }
        val tokens = answer?.let { MangaBakaPlan.tokens(it, System.currentTimeMillis()) }
        if (tokens != null) { keep(tokens); return@withLock tokens.access }
        // invalid_grant: the sign-in is gone (revoked, or expired); anything else: try again later.
        if (answer != null && answer.contains("invalid_grant")) {
            withContext(Dispatchers.Main) { signOut(); note("MangaBaka signed out: connect again to keep syncing") }
            return@withLock null
        }
        access
    }

    // --- Syncing -------------------------------------------------------------------------------

    private var pending: Job? = null

    /** Spice mode's reading changed: synced a minute later (once, however many changes come). */
    fun onSpiceChanged() {
        if (account == null || !autoSync) return
        pending?.cancel()
        pending = scope.launch {
            delay(SYNC_DELAY_MS)
            if (engine.connectivity.online) sync()
        }
    }

    /** Sends what changed since the last sync. Main thread. */
    fun sync(): Job = scope.launch {
        if (running || account == null) return@launch
        if (!engine.connectivity.online) { note("Offline: syncs when there's a connection"); return@launch }
        running = true
        try {
            note(syncNow())
        } catch (e: Exception) {
            note("Sync failed: " + (e.message ?: e.javaClass.simpleName))
        } finally {
            running = false
        }
    }

    private suspend fun syncNow(): String {
        val token = accessToken() ?: return "Not connected"
        val data = SpiceData.fromJson(engine.spice.exportJson()) ?: SpiceData()
        val entries = TrackerExport.spiceEntries(data, "https://${engine.domain}") { engine.spiceTitleIds.get(it) }
        val noMatch = prefs.getStringSet(K_NO_MATCH, emptySet()).orEmpty().toMutableSet()
        var unmatched = 0
        val locals = ArrayList<MangaBakaPlan.Local>()
        for (e in entries) {
            val hid = e.url.substringAfter("/title/").substringBefore('-')
            val series = withContext(Dispatchers.IO) { seriesFor(hid, e.ids, token, noMatch) }
            if (series == null) { unmatched++; continue }
            locals += MangaBakaPlan.Local(series, if (e.status == "Reading") "reading" else "plan_to_read", e.progress, day(e.lastReadAt))
        }
        prefs.edit { putStringSet(K_NO_MATCH, noMatch) }
        val sent = sentStamps()
        val unique = locals.distinctBy { it.series }
        val todo = MangaBakaPlan.changed(unique, sent)
        // The "Comixium: Spice" list, found or made (null if that failed: the entries still sync).
        val list = withContext(Dispatchers.IO) { spiceList(token) }
        val listed = prefs.getStringSet(K_LISTED, emptySet()).orEmpty().toMutableSet()
        var written = 0
        for (chunk in todo.chunked(MangaBakaPlan.BATCH)) {
            val query = chunk.joinToString("&") { "series_id=${it.series}" }
            val remote = withContext(Dispatchers.IO) { get("/v1/my/library/batch?$query", token) }
                ?.let(MangaBakaPlan::remote) ?: return "Couldn't read your MangaBaka library. Will try again."
            val writes = MangaBakaPlan.plan(chunk, remote, privateEntries)
            if (writes.isNotEmpty()) {
                withContext(Dispatchers.IO) { post("$API_BATCH", MangaBakaPlan.batchBody(writes, list), bearer = token, json = true) }
                    ?: return "Couldn't update your MangaBaka library. Will try again."
                written += writes.size
                if (list != null) writes.filter { it.isCreate }.forEach { listed += it.series.toString() }
            }
            chunk.forEach { sent[it.series] = MangaBakaPlan.stamp(it) }
            saveSent(sent)
        }
        // Entries that were already on MangaBaka (or synced before the list) go on it too.
        if (list != null) {
            var failures = 0
            for (l in unique) {
                if (l.series.toString() in listed) continue
                val ok = withContext(Dispatchers.IO) { request("PUT", "${MangaBakaPlan.API}/v2/my/library/${l.series}/lists/$list", "", token, json = true, keepError = false) } != null
                if (ok) { listed += l.series.toString(); failures = 0 } else if (++failures >= 3) {
                    // Most likely the list was deleted on MangaBaka: found or made again next time.
                    prefs.edit { remove(K_LIST) }
                    break
                }
                delay(LIST_GAP_MS)
            }
            prefs.edit { putStringSet(K_LISTED, listed) }
        }
        val parts = listOf(
            if (written > 0) "$written updated" else "up to date",
            if (unmatched > 0) "$unmatched not on MangaBaka" else null,
        ).filterNotNull()
        return "${locals.size} title${if (locals.size == 1) "" else "s"} · " + parts.joinToString(" · ")
    }

    /**
     * The MangaBaka series for a title: comix's own link to it, else looked up from its MyAnimeList
     * or AniList id (and remembered). Null if MangaBaka doesn't have it.
     */
    private fun seriesFor(hid: String, ids: TrackerExport.Ids, token: String, noMatch: MutableSet<String>): Int? {
        ids.mangabaka.toIntOrNull()?.let { return it }
        val keys = listOfNotNull(ids.mal.takeIf { it.isNotEmpty() }?.let { "my-anime-list/$it" }, ids.anilist.takeIf { it.isNotEmpty() }?.let { "anilist/$it" })
        for (k in keys) {
            if (k in noMatch) continue
            val found = get("/v1/source/$k", token)?.let(MangaBakaPlan::seriesFromSource)
            if (found != null) {
                // Remembered with the title's other ids.
                engine.spiceTitleIds.put(hid, ids.copy(mangabaka = found.toString()))
                return found
            }
            noMatch += k
        }
        return null
    }

    /** The id of the "Comixium: Spice" list: remembered, else found by name, else made (private if entries are). */
    private fun spiceList(token: String): Int? {
        prefs.getInt(K_LIST, 0).takeIf { it > 0 }?.let { return it }
        val q = java.net.URLEncoder.encode(MangaBakaPlan.SPICE_LIST, "UTF-8").replace("+", "%20")
        val id = get("/v2/my/library/lists?q=$q&limit=100", token)?.let { MangaBakaPlan.listId(it) }
            ?: post("${MangaBakaPlan.API}/v2/my/library/lists", MangaBakaPlan.newListBody(privateEntries), bearer = token, json = true)?.let(MangaBakaPlan::createdListId)
        if (id != null) prefs.edit { putInt(K_LIST, id) }
        return id
    }

    private fun sentStamps(): MutableMap<Int, String> = runCatching {
        val o = JSONObject(prefs.getString(K_SENT, "{}")!!)
        o.keys().asSequence().mapNotNull { k -> k.toIntOrNull()?.let { it to o.optString(k) } }.toMap().toMutableMap()
    }.getOrDefault(mutableMapOf())

    private fun saveSent(m: Map<Int, String>) = prefs.edit { putString(K_SENT, JSONObject(m.mapKeys { it.key.toString() }).toString()) }

    private fun note(s: String) {
        val text = if (s.isEmpty()) "" else s + " · " + SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date())
        status = text
        prefs.edit { putString(K_STATUS, text) }
    }

    private fun day(at: Long): String? = if (at <= 0) null else SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(at))

    // --- HTTP ----------------------------------------------------------------------------------

    private val agent = "Comixium/${BuildConfig.VERSION_NAME} (Android)"

    private fun get(path: String, token: String): String? = request("GET", MangaBakaPlan.API + path, null, token, json = false, keepError = false)

    private fun post(url: String, body: String, bearer: String? = null, json: Boolean = false, keepError: Boolean = false): String? =
        request("POST", url, body, bearer, json, keepError)

    /** One request (one retry after a 429); the answer, or null on failure ([keepError]: an error's body too). */
    internal fun request(method: String, url: String, body: String?, bearer: String?, json: Boolean, keepError: Boolean): String? {
        repeat(2) { attempt ->
            val c = runCatching { URL(url).openConnection() as HttpURLConnection }.getOrNull() ?: return null
            try {
                c.requestMethod = method
                c.connectTimeout = 15_000
                c.readTimeout = 30_000
                c.setRequestProperty("User-Agent", agent)
                c.setRequestProperty("Accept", "application/json")
                bearer?.let { c.setRequestProperty("Authorization", "Bearer $it") }
                if (body != null) {
                    c.doOutput = true
                    c.setRequestProperty("Content-Type", if (json) "application/json" else "application/x-www-form-urlencoded")
                    c.outputStream.use { it.write(body.toByteArray()) }
                }
                val code = c.responseCode
                if (code == 429 && attempt == 0) {
                    Thread.sleep((c.getHeaderField("Retry-After")?.toLongOrNull() ?: 10L).coerceIn(1, 60) * 1000)
                    return@repeat
                }
                val stream = if (code in 200..299) c.inputStream else c.errorStream
                val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) }
                return if (code in 200..299 || keepError) text else null
            } catch (e: Exception) {
                return null
            } finally {
                c.disconnect()
            }
        }
        return null
    }

    companion object {
        /** Its own file: Android's backup and the app's backups leave it out (it holds the sign-in). */
        const val PREFS = "mangabaka"
        private const val K_ACCESS = "access"
        private const val K_REFRESH = "refresh"
        private const val K_EXPIRES = "expires_at"
        private const val K_NAME = "name"
        private const val K_VERIFIER = "pkce_verifier"
        private const val K_STATE = "pkce_state"
        private const val K_AUTO = "auto_sync"
        private const val K_PRIVATE = "private_entries"
        private const val K_STATUS = "status"
        private const val K_SENT = "sent"
        private const val K_NO_MATCH = "no_match"
        private const val K_LIST = "spice_list"
        private const val K_LISTED = "spice_listed"
        private const val LIST_GAP_MS = 350L
        private const val DAY = 24 * 60 * 60 * 1000L
        private const val SYNC_DELAY_MS = 60_000L
        private val API_BATCH = MangaBakaPlan.API + "/v1/my/library/batch"
    }
}
