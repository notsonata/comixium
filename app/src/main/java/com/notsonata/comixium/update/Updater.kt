package com.notsonata.comixium.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import com.notsonata.comixium.BuildConfig
import com.notsonata.comixium.ComixiumApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Updates from Comixium's GitHub releases: a check (on launch at most every few hours, and from the
 * background check), then, when asked, the APK is downloaded, checked against the running app's
 * signing key, and handed to Android's package installer. On Android 12 and later, once installs
 * from Comixium are allowed, the update goes in without another prompt.
 */
class Updater(private val app: Context, private val prefs: SharedPreferences) {

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data class Downloading(val release: Releases.Release, val done: Long, val total: Long) : State
        data class Installing(val release: Releases.Release) : State
        /** Installs from Comixium aren't allowed yet: Android's setting for that has to be opened. */
        data class NeedsPermission(val release: Releases.Release) : State
        data class Failed(val why: String) : State
    }

    var state by mutableStateOf<State>(State.Idle)
        private set

    /** The update found by the last check, or null when this build is the newest. */
    var available by mutableStateOf<Releases.Release?>(null)
        private set

    /** When the last check finished (epoch ms), 0 if never. */
    var lastChecked by mutableStateOf(prefs.getLong(KEY_LAST, 0L))
        private set

    var checkEnabled by mutableStateOf(prefs.getBoolean(KEY_ENABLED, true))
        private set
    var includePre by mutableStateOf(prefs.getBoolean(KEY_PRE, false))
        private set

    /** Show the update dialog (an update was found on launch, or its notification was tapped). */
    var prompt by mutableStateOf(false)

    /** The update the user said "Later" to: no dialog for it again (More still shows it). */
    var dismissed by mutableStateOf(prefs.getString(KEY_DISMISSED, "").orEmpty())
        private set

    val installed = Releases.Installed(BuildConfig.VERSION_NAME, BuildConfig.COMMIT, BuildConfig.COMMIT_TIME)

    /** Debug builds are a different app (".debug"): updates are for the release build. */
    val supported: Boolean get() = !BuildConfig.DEBUG

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var download: Job? = null

    init {
        // The update found before (the dialog and More can show it without waiting for the network),
        // unless it's what's running now.
        available = Releases.decode(prefs.getString(KEY_FOUND, null))?.let { Releases.pick(listOf(it), installed, includePre = true) }
    }

    fun updateCheckEnabled(on: Boolean) { checkEnabled = on; prefs.edit { putBoolean(KEY_ENABLED, on) } }
    fun updateIncludePre(on: Boolean) {
        includePre = on
        prefs.edit { putBoolean(KEY_PRE, on) }
        scope.launch { check(force = true) }
    }

    /** True the first time [r] is passed: the background check notifies about each build once. */
    fun markNotified(r: Releases.Release): Boolean {
        if (prefs.getString(KEY_NOTIFIED, null) == key(r)) return false
        prefs.edit { putString(KEY_NOTIFIED, key(r)) }
        return true
    }

    fun dismiss(r: Releases.Release) { dismissed = key(r); prefs.edit { putString(KEY_DISMISSED, dismissed) } }
    fun isDismissed(r: Releases.Release) = dismissed == key(r)
    private fun key(r: Releases.Release) = r.version + "@" + r.commit

    /** Checks GitHub unless a check ran in the last few hours ([force]: now). Returns the update, if any. */
    suspend fun check(force: Boolean = false): Releases.Release? {
        if (!supported || (!force && !checkEnabled)) return available
        if (!force && System.currentTimeMillis() - lastChecked < MIN_INTERVAL_MS) return available
        if (state == State.Checking) return available
        val before = state
        if (force && before !is State.Downloading && before !is State.Installing) state = State.Checking
        val json = withContext(Dispatchers.IO) { runCatching { fetch(RELEASES_URL) }.getOrNull() }
        if (state == State.Checking) state = State.Idle
        if (json == null) {
            if (force) state = State.Failed("Couldn't reach GitHub")
            return available
        }
        available = Releases.pick(Releases.parse(json), installed, includePre)
        lastChecked = System.currentTimeMillis()
        prefs.edit {
            putLong(KEY_LAST, lastChecked)
            putString(KEY_FOUND, available?.let(Releases::encode))
        }
        return available
    }

    /** Downloads [r] and installs it. */
    fun install(r: Releases.Release) {
        if (download?.isActive == true) return
        if (!app.packageManager.canRequestPackageInstalls()) {
            state = State.NeedsPermission(r)
            return
        }
        download = scope.launch {
            state = State.Downloading(r, 0, r.apkBytes)
            val file = File(app.cacheDir, "updates/comixium-${r.version}.apk")
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    file.parentFile?.listFiles()?.forEach { it.delete() }
                    file.parentFile?.mkdirs()
                    get(r.apkUrl, file) { done, total -> scope.launch { state = State.Downloading(r, done, total) } }
                    true
                }.getOrDefault(false)
            }
            if (!ok) { state = State.Failed("The download didn't finish"); return@launch }
            val problem = withContext(Dispatchers.IO) { verify(file) }
            if (problem != null) { file.delete(); state = State.Failed(problem); return@launch }
            state = State.Installing(r)
            val started = withContext(Dispatchers.IO) { runCatching { commit(file) }.exceptionOrNull() }
            if (started != null) state = State.Failed("Android didn't take the update: ${started.message ?: "unknown error"}")
        }
    }

    /** Opens Android's "Install unknown apps" setting for Comixium. */
    fun openInstallSetting(context: Context) {
        val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(i) }
        state = State.Idle
    }

    fun clearProblem() { if (state is State.Failed || state is State.NeedsPermission) state = State.Idle }

    internal fun onInstallResult(status: Int, message: String?, confirm: Intent?) {
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> confirm?.let {
                runCatching { app.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { state = State.Failed("Couldn't show Android's install prompt") }
            }
            PackageInstaller.STATUS_SUCCESS -> state = State.Idle
            PackageInstaller.STATUS_FAILURE_ABORTED -> state = State.Idle
            else -> state = State.Failed(message?.takeIf { it.isNotBlank() } ?: "The update didn't install")
        }
    }

    private fun fetch(url: String): String {
        val c = open(url)
        c.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            if (c.responseCode != 200) error("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }

    private suspend fun get(url: String, to: File, progress: (Long, Long) -> Unit) {
        val c = open(url)
        try {
            if (c.responseCode != 200) error("HTTP ${c.responseCode}")
            val total = c.contentLengthLong
            var done = 0L
            var shown = 0L
            c.inputStream.use { input ->
                to.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        kotlin.coroutines.coroutineContext.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (done - shown > 128 * 1024) { shown = done; progress(done, total) }
                    }
                }
            }
            if (total > 0 && done != total) error("short download")
        } finally { c.disconnect() }
    }

    private fun open(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        instanceFollowRedirects = true
        // A plain client name: GitHub's API wants one, and nothing about the user is sent.
        setRequestProperty("User-Agent", "Comixium-updater")
    }

    /** Null if [file] is a Comixium build signed with the same key as this one; otherwise why not. */
    private fun verify(file: File): String? {
        val pm = app.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        val apk = pm.getPackageArchiveInfo(file.path, flags) ?: return "The download isn't a valid app"
        if (apk.packageName != app.packageName) return "The download is a different app"
        val mine = runCatching { pm.getPackageInfo(app.packageName, flags) }.getOrNull() ?: return "Couldn't read Comixium's own signature"
        val theirs = certs(apk)
        if (theirs.isEmpty() || theirs != certs(mine)) return "The download isn't signed with Comixium's key"
        return null
    }

    private fun certs(p: PackageInfo): Set<String> {
        val sigs = if (Build.VERSION.SDK_INT >= 28) {
            p.signingInfo?.let { if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory }
        } else {
            @Suppress("DEPRECATION") p.signatures
        } ?: return emptySet()
        val sha = MessageDigest.getInstance("SHA-256")
        return sigs.map { s -> sha.digest(s.toByteArray()).joinToString("") { "%02x".format(it) } }.toSet()
    }

    private fun commit(file: File) {
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            setSize(file.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("comixium.apk", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val result = Intent(app, InstallResult::class.java).setPackage(app.packageName)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            session.commit(PendingIntent.getBroadcast(app, id, result, flags).intentSender)
        }
    }

    /** Android's answer about an install: asks the user to confirm, or reports how it went. */
    class InstallResult : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val app = context.applicationContext as? ComixiumApplication ?: return
            val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
            app.updater.onInstallResult(
                intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE),
                intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE),
                confirm,
            )
        }
    }

    companion object {
        const val RELEASES_URL = "https://api.github.com/repos/notsonata/comixium/releases?per_page=15"
        const val RELEASES_PAGE = "https://github.com/notsonata/comixium/releases"
        private const val MIN_INTERVAL_MS = 6 * 60 * 60 * 1000L
        private const val KEY_LAST = "update_last_check"
        private const val KEY_FOUND = "update_found_json"
        private const val KEY_ENABLED = "update_check"
        private const val KEY_PRE = "update_prerelease"
        private const val KEY_DISMISSED = "update_dismissed"
        private const val KEY_NOTIFIED = "update_notified"
    }
}
