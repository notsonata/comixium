package com.notsonata.comixium.web

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.webkit.WebSettings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * comix's domains. comix moves on when a domain is taken down and lists the ones it uses at
 * mycomix.info, so the app reads that page now and then and keeps the list. A domain that drops
 * off the list, or sends its pages to comix's "we're moving" page, is left (see WebEngine).
 */
class Domains(private val app: Context, private val prefs: SharedPreferences) {

    /** What a domain answered when it was last tried. */
    sealed interface Reach {
        data object Checking : Reach
        data class Ok(val ms: Long) : Reach
        /** It sends its pages to comix's "we're moving" page. */
        data object Moving : Reach
        data object Down : Reach
    }

    /** The domains comix uses now, in its order. */
    var active by mutableStateOf(read(KEY_ACTIVE).takeIf { it.isNotEmpty() } ?: Site.BUILT_IN)
        private set

    /** When mycomix.info was last read (0: never; the built-in list is in use). */
    var checkedAt by mutableLongStateOf(prefs.getLong(KEY_CHECKED, 0L))
        private set

    var checking by mutableStateOf(false)
        private set

    var reach by mutableStateOf<Map<String, Reach>>(emptyMap())
        private set

    /** Domains comix has left, still recognised as the site. */
    private var left: Set<String> = read(KEY_LEFT).toSet()

    /** Domains seen sending pages to the "we're moving" page: not used again even if still listed. */
    private var moving: Set<String> = read(KEY_MOVING).toSet()

    /** The list changed (the engine moves on if its domain is no longer on it). */
    var onChange: (() -> Unit)? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val userAgent by lazy { runCatching { WebSettings.getDefaultUserAgent(app) }.getOrDefault("Mozilla/5.0 (Linux; Android)") }

    init {
        active = active.filter { it !in moving }.ifEmpty { active }
        publish()
    }

    private fun publish() = Site.learn(active, left + moving + Site.RETIRED)

    /** Reads mycomix.info again if the list is older than [maxAgeMs]. */
    fun refresh(maxAgeMs: Long = REFRESH_MS) {
        if (checking || System.currentTimeMillis() - checkedAt < maxAgeMs) return
        checking = true
        scope.launch {
            val found = withContext(Dispatchers.IO) { fetch() }
            checking = false
            // Unreachable or unreadable: keep the list, and try again next time.
            if (found.isNullOrEmpty()) return@launch
            checkedAt = System.currentTimeMillis()
            prefs.edit { putLong(KEY_CHECKED, checkedAt) }
            take(found)
        }
    }

    private fun take(found: List<String>) {
        val now = found.filter { it !in moving }.ifEmpty { return }
        left = left + (active - now.toSet()) - now.toSet()
        val changed = now != active
        active = now
        save()
        if (changed) {
            reach = reach.filterKeys { it in now }
            onChange?.invoke()
        }
    }

    /** [domain] sent a page to comix's "we're moving" page: comix is leaving it. */
    fun leaving(domain: String) {
        if (domain in moving) return
        moving = moving + domain
        if (domain in active && active.size > 1) {
            active = active - domain
            left = left + domain
        }
        save()
        reach = reach + (domain to Reach.Moving)
        onChange?.invoke()
        // comix may have added a domain to replace it.
        refresh(maxAgeMs = 0)
    }

    private var probedAt = 0L

    /** Tries every domain on the list, for the picker, unless that was done less than [maxAgeMs] ago. */
    fun probe(maxAgeMs: Long = 0L) {
        val now = System.currentTimeMillis()
        if (maxAgeMs > 0 && now - probedAt < maxAgeMs && reach.keys == active.toSet()) return
        probedAt = now
        val list = active
        reach = list.associateWith { Reach.Checking }
        list.forEach { d ->
            scope.launch {
                val r = withContext(Dispatchers.IO) { ping(d) }
                reach = reach + (d to r)
                if (r == Reach.Moving) leaving(d)
            }
        }
    }

    private fun save() {
        publish()
        prefs.edit {
            putString(KEY_ACTIVE, active.joinToString(","))
            putString(KEY_LEFT, left.joinToString(","))
            putString(KEY_MOVING, moving.joinToString(","))
        }
    }

    private fun read(key: String): List<String> =
        prefs.getString(key, null).orEmpty().split(',').map { it.trim() }.filter { DomainList.plausible(it) }

    private fun fetch(): List<String>? = runCatching {
        val c = (URL(DomainList.HUB).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("User-Agent", userAgent)
            setRequestProperty("Accept", "text/html")
        }
        try {
            if (c.responseCode != 200) return null
            val html = c.inputStream.bufferedReader().use { r ->
                val buf = CharArray(MAX_PAGE)
                var n = 0
                while (n < MAX_PAGE) { val got = r.read(buf, n, MAX_PAGE - n); if (got < 0) break; n += got }
                String(buf, 0, n)
            }
            DomainList.parse(html)
        } finally { c.disconnect() }
    }.getOrNull()

    private fun ping(domain: String): Reach = runCatching {
        val start = SystemClock.elapsedRealtime()
        val c = (URL("https://$domain/").openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 8_000
            readTimeout = 8_000
            setRequestProperty("User-Agent", userAgent)
            setRequestProperty("Accept", "text/html")
        }
        try {
            val code = c.responseCode
            val ms = SystemClock.elapsedRealtime() - start
            when {
                code in 300..399 && c.getHeaderField("Location").orEmpty().contains(Site.MOVE_PATH) -> Reach.Moving
                // Cloudflare's own pages when the site behind it is down.
                code == 502 || code == 504 || code in 520..526 -> Reach.Down
                else -> Reach.Ok(ms)
            }
        } finally { c.disconnect() }
    }.getOrDefault(Reach.Down)

    companion object {
        private const val KEY_ACTIVE = "domains_active"
        private const val KEY_LEFT = "domains_left"
        private const val KEY_MOVING = "domains_moving"
        private const val KEY_CHECKED = "domains_checked_at"
        /** How old the list may get before the app reads mycomix.info again. */
        const val REFRESH_MS = 12L * 60 * 60 * 1000
        private const val MAX_PAGE = 512 * 1024
    }
}
