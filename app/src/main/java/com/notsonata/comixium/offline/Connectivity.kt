package com.notsonata.comixium.offline

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Whether the phone is online (a validated connection) and whether that connection is metered.
 * Android's own answer can lag when the connection drops while the app is open (a Wi-Fi with no
 * internet stays "validated" until Android checks again), so a site request that fails for lack of
 * a connection ([noteUnreachable]) also counts as offline for a little while, and asks Android to
 * check again.
 */
class Connectivity(context: Context) {

    /** [siteDown]: the phone is online but comix answers that it's down, which counts as offline too. */
    data class Net(val online: Boolean, val unmetered: Boolean, val siteDown: Boolean = false)

    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val reach = Reachability()
    private val state: MutableStateFlow<Net>
    val net: StateFlow<Net> get() = state

    /** Read on WebView threads for every request, so it's a plain volatile copy. */
    @Volatile var online: Boolean = false
        private set

    /** Called on the main thread whenever [online] changes. */
    var onChange: ((Net) -> Unit)? = null

    /** The network Android's callbacks last spoke about (callback thread only). */
    private var current: Network? = null
    private var lastReport = 0L

    init {
        reach.system = read()
        state = MutableStateFlow(reach.state(SystemClock.elapsedRealtime()))
        online = state.value.online
        // The callbacks carry the state: asking ConnectivityManager again from inside one can give the
        // network that is just going away.
        runCatching {
            cm?.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    val changed = network != current
                    current = network
                    system(from(caps), newNetwork = changed)
                }

                override fun onLost(network: Network) {
                    if (current != null && network != current) return
                    current = null
                    system(Net(online = false, unmetered = false), newNetwork = true)
                }
            })
        }
    }

    /** A site request failed for lack of a connection (any thread). */
    fun noteUnreachable() {
        main.post {
            val now = SystemClock.elapsedRealtime()
            reach.suspect(now)
            publish()
            main.postDelayed(::publish, Reachability.SUSPECT_MS + 50)
            // Ask Android to check the connection again (at most every half minute).
            if (reach.system.online && now - lastReport > REPORT_EVERY_MS) {
                lastReport = now
                runCatching { cm?.activeNetwork?.let { cm.reportNetworkConnectivity(it, false) } }
            }
        }
    }

    /**
     * comix answered, but that it's down (its server unreachable behind Cloudflare, or maintenance):
     * offline for longer than a dropped connection, since that rarely clears in seconds. The phone's
     * connection is fine, so Android isn't asked to check it.
     */
    fun noteSiteDown() {
        main.post {
            reach.siteDown(SystemClock.elapsedRealtime())
            publish()
            main.postDelayed(::publish, Reachability.SITE_DOWN_MS + 50)
        }
    }

    private fun system(n: Net, newNetwork: Boolean) {
        main.post {
            reach.onSystem(n, newNetwork)
            publish()
        }
    }

    private fun publish() {
        val n = reach.state(SystemClock.elapsedRealtime())
        online = n.online
        if (state.value != n) {
            state.value = n
            onChange?.invoke(n)
        }
    }

    private fun read(): Net {
        val caps = runCatching { cm?.getNetworkCapabilities(cm.activeNetwork) }.getOrNull() ?: return Net(online = cm == null, unmetered = cm == null)
        return from(caps)
    }

    private fun from(caps: NetworkCapabilities) = Net(
        online = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
        unmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
    )

    private companion object {
        const val REPORT_EVERY_MS = 30_000L
    }
}

/**
 * What the app goes by: Android's state, except offline for [SUSPECT_MS] after the site couldn't be
 * reached, or [SITE_DOWN_MS] after it said it's down. A new connection (or the old one coming back)
 * is tried straight away. Plain Kotlin, for tests.
 */
internal class Reachability {
    var system = Connectivity.Net(online = false, unmetered = false)
    private var suspectUntil = 0L
    private var downUntil = 0L

    fun suspect(now: Long) {
        suspectUntil = maxOf(suspectUntil, now + SUSPECT_MS)
    }

    fun siteDown(now: Long) {
        downUntil = now + SITE_DOWN_MS
    }

    fun onSystem(n: Connectivity.Net, newNetwork: Boolean) {
        if (newNetwork || (n.online && !system.online)) {
            suspectUntil = 0
            downUntil = 0
        }
        system = n
    }

    fun state(now: Long): Connectivity.Net = when {
        !system.online -> system
        now < downUntil -> system.copy(online = false, siteDown = true)
        now < suspectUntil -> system.copy(online = false)
        else -> system
    }

    companion object {
        const val SUSPECT_MS = 20_000L
        const val SITE_DOWN_MS = 60_000L
    }
}
