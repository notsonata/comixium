package com.notsonata.comixium

import android.graphics.Color
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.notsonata.comixium.ui.ImageSheet
import com.notsonata.comixium.web.ActivityServices
import com.notsonata.comixium.web.Site
import android.view.KeyEvent
import android.webkit.CookieManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.notsonata.comixium.ui.ComixiumApp
import com.notsonata.comixium.ui.CrashReportDialog
import com.notsonata.comixium.ui.theme.ComixiumTheme
import com.notsonata.comixium.ui.UpdateDialog
import com.notsonata.comixium.ui.NotificationExplainer
import androidx.compose.runtime.remember
import com.notsonata.comixium.alerts.Notify
import com.notsonata.comixium.web.AuthState
import android.Manifest
import android.os.Build
import androidx.core.content.edit
import android.app.KeyguardManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.view.WindowManager
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import com.notsonata.comixium.ui.ImageView
import com.notsonata.comixium.ui.ImageViewer
import com.notsonata.comixium.web.cookieManagerFor

class MainActivity : ComponentActivity(), ActivityServices {

    private val engine get() = (application as ComixiumApplication).engine
    private val updater get() = (application as ComixiumApplication).updater
    private val alerts get() = (application as ComixiumApplication).alerts
    private val notifyPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private var imageMenu by mutableStateOf<Pair<String, String>?>(null)
    /** A series cover shown full size (see [onImageView]). */
    private var imageView by mutableStateOf<ImageView?>(null)
    /** The last crash's report, offered once on the next launch (see [CrashLog]). */
    private var crashReport by mutableStateOf<String?>(null)
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private val fileLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        fileCallback?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res.resultCode, res.data))
        fileCallback = null
    }

    override fun chooseFiles(callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean {
        fileCallback?.onReceiveValue(null)
        fileCallback = callback
        return try {
            fileLauncher.launch(params.createIntent())
            true
        } catch (_: ActivityNotFoundException) {
            fileCallback = null
            false
        }
    }

    override fun onImageLongPress(imageUrl: String, pageTitle: String) {
        imageMenu = imageUrl to pageTitle
    }

    override fun onImageView(imageUrl: String, title: String, caption: String, profile: String?) {
        // The page's own cookies (spice mode's in a spice page), read here on the main thread.
        val cookies = runCatching { cookieManagerFor(profile).getCookie(imageUrl) }.getOrNull()
        imageView = ImageView(imageUrl, title, caption, cookies)
    }

    override val canUnlock: Boolean
        get() = getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    private var unlockCallback: ((Boolean) -> Unit)? = null
    /** Android 8 and 9: the screen lock's own screen (BiometricPrompt can't fall back to the PIN there). */
    private val unlockLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        unlockCallback?.invoke(res.resultCode == RESULT_OK)
        unlockCallback = null
    }

    override fun unlock(reason: String, onResult: (Boolean) -> Unit) {
        if (!canUnlock) { onResult(true); return }
        val title = getString(R.string.app_name)
        if (Build.VERSION.SDK_INT >= 29) {
            val builder = BiometricPrompt.Builder(this).setTitle(title).setSubtitle(reason)
            if (Build.VERSION.SDK_INT >= 30) {
                builder.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            } else {
                @Suppress("DEPRECATION") builder.setDeviceCredentialAllowed(true)
            }
            var answered = false
            val answer = { ok: Boolean -> if (!answered) { answered = true; onResult(ok) } }
            runCatching {
                builder.build().authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = answer(true)
                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = answer(false)
                })
            }.onFailure { answer(false) }
        } else {
            @Suppress("DEPRECATION")
            val intent = getSystemService(KeyguardManager::class.java)?.createConfirmDeviceCredentialIntent(title, reason)
            if (intent == null) { onResult(true); return }
            unlockCallback?.invoke(false)
            unlockCallback = onResult
            runCatching { unlockLauncher.launch(intent) }.onFailure { unlockCallback = null; onResult(false) }
        }
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(Notify.EXTRA_SHOW_UPDATE, false) == true) updater.prompt = true
        val url = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.dataString ?: return
        if (Site.isSiteUrl(url)) engine.deepLinkPath = Site.pathOf(url)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        engine.services = this
        engine.allDownloads.forEach { d -> d.collectors.forEach { it.retarget(this) } }
        // Also after a restore: a crash while another app was in front brings the app back that way.
        crashReport = CrashLog.pending(this)
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            // Spice mode: screenshots blocked unless allowed (FLAG_SECURE, which also blanks the app
            // in recent apps); with them allowed, Android 13+ can still leave it out of recent apps.
            val spiceOn = engine.spice.on
            val secure = spiceOn && !engine.spice.allowScreenshots
            val hideRecents = spiceOn && engine.spice.hideRecents
            DisposableEffect(secure) {
                if (secure) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                onDispose { }
            }
            DisposableEffect(hideRecents) {
                if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!hideRecents)
                onDispose { }
            }
            val colors = engine.colors
            LaunchedEffect(colors.isLight) {
                val style = if (colors.isLight) {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                } else {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            // Updates: a check on launch (at most every few hours); a new one is offered once.
            LaunchedEffect(Unit) {
                updater.check()?.let { if (!updater.isDismissed(it)) updater.prompt = true }
            }
            // New-chapter notifications need Android's permission (13 and later). Once signed in, the
            // app explains what they're for; Android's prompt only follows if the user agrees.
            val auth = engine.mainAuth
            var explainNotifications by remember { mutableStateOf(false) }
            val prefs = remember { getSharedPreferences("comixium", MODE_PRIVATE) }
            LaunchedEffect(auth) {
                if (auth == AuthState.LOGGED_IN && alerts.enabled && Build.VERSION.SDK_INT >= 33 && !Notify.allowed(this@MainActivity) &&
                    !prefs.getBoolean(KEY_NOTIFY_ASKED, false)
                ) {
                    explainNotifications = true
                }
            }
            ComixiumTheme(colors) {
                Box(Modifier.fillMaxSize()) {
                    ComixiumApp(engine)
                    imageView?.let { v ->
                        ImageViewer(v, userAgent = engine.activeTab?.webView?.settings?.userAgentString) { imageView = null }
                    }
                }
                if (updater.prompt) UpdateDialog(updater) { updater.prompt = false }
                if (explainNotifications) {
                    NotificationExplainer(
                        alerts.intervalHours,
                        onAllow = {
                            explainNotifications = false
                            prefs.edit { putBoolean(KEY_NOTIFY_ASKED, true) }
                            notifyPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        },
                        onNotNow = {
                            explainNotifications = false
                            prefs.edit { putBoolean(KEY_NOTIFY_ASKED, true) }
                        },
                    )
                }
                imageMenu?.let { (url, title) ->
                    ImageSheet(url, title, userAgent = engine.activeTab?.webView?.settings?.userAgentString) { imageMenu = null }
                }
                crashReport?.let { report ->
                    CrashReportDialog(report) {
                        crashReport = null
                        CrashLog.clear(this)
                    }
                }
            }
        }
    }

    /** Volume keys step through a chapter (when enabled and a reader page is on screen). */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_VOLUME_UP) {
            val tab = engine.activeTab
            if (engine.reader.volumeKeys && tab != null && tab.isReader) {
                // Consume both down and up so the system volume doesn't change; act on presses
                // and on every few repeats while held.
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount % 3 == 0) {
                    val down = if (engine.reader.invertVolume) -1 else 1
                    val dir = if (code == KeyEvent.KEYCODE_VOLUME_DOWN) down else -down
                    tab.js("window.__comixium && window.__comixium.readerStep($dir)")
                }
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onResume() {
        super.onResume()
        // Spice mode, when it's remembered as on (once per launch of the app; before the first
        // frame, so the app's own pages don't load first, unless the screen lock is asked).
        engine.resumeSpice()
        engine.createdTabs.forEach { it.onResume() }
    }

    override fun onPause() {
        engine.createdTabs.forEach { it.onPause() }
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onStart() {
        super.onStart()
        engine.setForeground(true)
    }

    override fun onStop() {
        engine.setForeground(false)
        super.onStop()
    }

    override fun onDestroy() {
        if (engine.services === this) {
            engine.services = null
            engine.allDownloads.forEach { d -> d.collectors.forEach { it.retarget(null) } }
        }
        fileCallback?.onReceiveValue(null)
        fileCallback = null
        engine.createdTabs.forEach { it.detach(applicationContext) }
        super.onDestroy()
    }

    private companion object {
        const val KEY_NOTIFY_ASKED = "notify_permission_asked"
    }
}
