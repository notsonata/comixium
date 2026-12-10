package com.notsonata.comixium.ui

import com.notsonata.comixium.BuildConfig
import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.notsonata.comixium.R
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.notsonata.comixium.ui.theme.ComixColors
import com.notsonata.comixium.ui.theme.ComixiumTheme
import com.notsonata.comixium.ui.theme.withSiteTheme
import com.notsonata.comixium.web.AuthState
import com.notsonata.comixium.web.AppPrefs
import com.notsonata.comixium.web.Domains
import com.notsonata.comixium.web.ReaderPrefs
import com.notsonata.comixium.web.RecentSearches
import com.notsonata.comixium.web.WebError
import com.notsonata.comixium.spice.SpiceData
import com.notsonata.comixium.spice.SpiceMode
import com.notsonata.comixium.spice.SpiceStore
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Renders the native chrome on the JVM so it can be reviewed without a device. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xhdpi")
class ChromeScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private val light = ComixColors().withSiteTheme(
        mapOf("bg" to "#f8f8f7", "bg2" to "#f2f2f1", "surface" to "#ebebeb", "surface2" to "#e0e1e2", "surface3" to "#d3d6d7",
            "textEmphasis" to "#2b383c", "text" to "#4f656d", "text2" to "#5f747c", "text3" to "#74868d", "text4" to "#a3afb4",
            "accent" to "#1c6fb0", "accent2" to "#045798", "accentInk" to "#ffffff"),
        isLight = true,
    )

    private val DOMAINS = DomainChoices(
        "comix.ws", listOf("comix.li", "comix.st", "comix.ws"),
        mapOf("comix.li" to Domains.Reach.Ok(212), "comix.st" to Domains.Reach.Down, "comix.ws" to Domains.Reach.Ok(148)),
        System.currentTimeMillis() - 2 * 3600_000L,
    )

    private fun readerPrefs() = ReaderPrefs(
        ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("reader", Context.MODE_PRIVATE),
    )

    private fun appPrefs() = AppPrefs(
        ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("app", Context.MODE_PRIVATE),
    )

    private fun shot(name: String, colors: ComixColors = ComixColors(), content: @Composable () -> Unit) {
        compose.setContent { ComixiumTheme(colors) { content() } }
        compose.onRoot().captureRoboImage("screenshots/$name.png")
    }

    @Composable
    private fun Frame(colors: ComixColors, top: @Composable () -> Unit, tab: AppTab, body: @Composable () -> Unit) {
        Column(Modifier.fillMaxSize().background(colors.bg)) {
            top()
            Box(Modifier.fillMaxWidth().weight(1f)) { body() }
            ComixBottomBar(tab) {}
        }
    }

    @Test fun homeLoggedOut() = shot("home_logged_out") {
        Frame(ComixColors(), {
            ComixTopBar("", showBack = false, showBrand = true, auth = AuthState.LOGGED_OUT, {}, {}, {}, {})
        }, AppTab.HOME) {}
    }

    @Test fun homeLightTheme() = shot("home_light", light) {
        Frame(light, {
            ComixTopBar("", showBack = false, showBrand = true, auth = AuthState.LOGGED_IN, {}, {}, {}, {})
        }, AppTab.HOME) {}
    }

    @Test fun launcherIcon() = shot("launcher_icon") {
        Row(Modifier.background(Color.White).padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            // Launchers show the middle 72dp of the 108dp adaptive-icon canvas through their mask.
            Box(Modifier.size(72.dp).clip(CircleShape).background(Color(0xFF22282A)), contentAlignment = Alignment.Center) {
                Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.requiredSize(108.dp))
            }
            Box(Modifier.size(72.dp).clip(RoundedCornerShape(18.dp)).background(Color(0xFF22282A)), contentAlignment = Alignment.Center) {
                Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.requiredSize(108.dp))
            }
            // Android 13+ themed icon.
            Box(Modifier.size(72.dp).clip(CircleShape).background(Color(0xFFD7E3F8)), contentAlignment = Alignment.Center) {
                Image(
                    painterResource(R.drawable.ic_launcher_monochrome), null, Modifier.requiredSize(108.dp),
                    colorFilter = ColorFilter.tint(Color(0xFF1B3A5C)),
                )
            }
        }
    }

    @Test fun titlePageLoggedIn() = shot("title_logged_in") {
        Frame(ComixColors(), {
            ComixTopBar("Return of the Blossoming Blade", showBack = true, showBrand = false, auth = AuthState.LOGGED_IN, {}, {}, {}, {}, onShare = {})
        }, AppTab.BROWSE) {}
    }

    @Test @Config(qualifiers = "w412dp-h1500dp-xhdpi")
    fun moreLoggedOut() = shot("more_logged_out") {
        Frame(ComixColors(), {
            ComixTopBar("More", showBack = false, showBrand = false, auth = AuthState.LOGGED_OUT, {}, {}, {}, {})
        }, AppTab.MORE) {
            MoreScreen(AuthState.LOGGED_OUT, {}, {}, {}, {}, {}, {}, version = BuildConfig.VERSION_NAME.removeSuffix("-debug"), domains = DOMAINS,
                backup = "Daily, to Documents/Comixium · last 2 hours ago")
        }
    }

    @Test fun moreLoggedInLightTheme() = shot("more_logged_in_light", light) {
        Frame(light, {
            ComixTopBar("More", showBack = false, showBrand = false, auth = AuthState.LOGGED_IN, {}, {}, {}, {})
        }, AppTab.MORE) {
            MoreScreen(AuthState.LOGGED_IN, {}, {}, {}, {}, {}, {}, version = BuildConfig.VERSION_NAME.removeSuffix("-debug"))
        }
    }

    @Test @Config(qualifiers = "w412dp-h3300dp-xhdpi")
    fun settings() = shot("settings") {
        Frame(ComixColors(), {
            ComixTopBar("Settings", showBack = true, showBrand = false, auth = AuthState.LOGGED_IN, {}, {}, {}, {})
        }, AppTab.MORE) {
            SettingsScreen(readerPrefs(), appPrefs(), true, "48 MB", false, {}, {}, {}, {})
        }
    }

    @Test @Config(qualifiers = "w412dp-h1400dp-xhdpi")
    fun backup() = shot("backup") {
        Frame(ComixColors(), {
            ComixTopBar("Backup", showBack = true, showBrand = false, auth = AuthState.LOGGED_IN, {}, {}, {}, {})
        }, AppTab.MORE) {
            BackupContent(
                BackupUi(
                    auto = true, folder = "Documents/Comixium", intervalHours = 24, keep = 7,
                    status = "Last 2 hours ago: settings, site data and your comix follow list (214 titles)",
                    running = false, follows = "214 titles, exported 2 hours ago (reader)",
                ),
            )
        }
    }

    /** Erasing asks first, then wants the slider dragged across (here half way). */
    @Test fun eraseDialog() = shot("erase_dialog") {
        Box(Modifier.fillMaxSize().background(Color(0x99000000)), contentAlignment = Alignment.Center) {
            Column(Modifier.padding(24.dp).clip(RoundedCornerShape(28.dp)).background(ComixColors().surface).padding(24.dp)) {
                androidx.compose.material3.Text("Clear spice data?", color = ComixColors().textEmphasis)
                androidx.compose.foundation.layout.Spacer(Modifier.size(12.dp))
                EraseBody(
                    "Saved titles, history and reading progress are deleted from this phone, and spice mode is signed out of comix. " +
                        "Spice downloads stay (Library → Downloaded, in spice mode). This can't be undone.",
                    "Slide to clear",
                ) {}
            }
        }
    }

    /** More → Sync in private spice mode: MangaBaka, connected. */
    @Test fun syncScreen() = shot("sync_mangabaka", spiceColors) {
        Frame(spiceColors, {
            ComixTopBar("Sync", showBack = true, showBrand = false, auth = AuthState.LOGGED_OUT, {}, {}, {}, {}, spiceOn = true, spiceSync = true, accountControls = false)
        }, AppTab.MORE) {
            SyncScreen(
                MangaBakaUi(
                    account = "reader", connecting = false, autoSync = true, privateEntries = true,
                    status = "42 titles · 3 updated · 2 not on MangaBaka · 9 Dec, 16:40", running = false,
                ),
            )
        }
    }

    @Test fun libraryLoggedOut() = shot("library_login_prompt") {
        Frame(ComixColors(), {
            ComixTopBar("Library", showBack = false, showBrand = false, auth = AuthState.LOGGED_OUT, {}, {}, {}, {})
        }, AppTab.LIBRARY) { LoginPrompt(AppTab.LIBRARY, {}, {}) }
    }

    @Test fun readerControlsSettings() = shot("reader_controls_settings") {
        val prefs = readerPrefs().apply { updateControlsLayout("bar"); updateControlsY("bottom"); updateControlsSize("large") }
        Box(Modifier.fillMaxSize().background(ComixColors().bg2).padding(top = 24.dp)) {
            ReaderControlsSettings(prefs, onChanged = {})
        }
    }

    @Test fun search() {
        val prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("t", Context.MODE_PRIVATE)
        val recent = RecentSearches(prefs).apply { add("solo leveling"); add("return of the blossoming blade"); add("villainess") }
        shot("search") { SearchOverlay(recent, {}, {}) }
    }

    @Test fun offline() = shot("error_offline") {
        ErrorPane(WebError("https://comix.ws/", -2, "net::ERR_NAME_NOT_RESOLVED"), online = false, onRetry = {}, otherDomain = "comix.li", onTryDomain = {}, onDownloads = {})
    }

    @Test fun siteDown() = shot("error_site_down") {
        ErrorPane(WebError("https://comix.ws/", 522, "Origin timed out", isHttp = true), online = true, onRetry = {}, otherDomain = "comix.li", onTryDomain = {}, onDownloads = {})
    }

    // --- Spice mode -------------------------------------------------------------------------------
    private val spiceColors = ComixColors().withSiteTheme(mapOf("accent" to "#f2627b", "accentInk" to "#240f12"), isLight = false)

    /** Spice mode with some private reading kept (written to its store before it loads). */
    private fun spiceMode(withData: Boolean = false): SpiceMode {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val store = SpiceStore(java.io.File(ctx.filesDir, "spice"))
        store.clear()
        if (withData) {
            val slug = "9nej6-return-of-the-blossoming-blade"
            val now = System.currentTimeMillis()
            store.write(
                SpiceData()
                    .save(SpiceData.Saved("abcde-the-other-title", "The Other Title", "", now - 3 * 86_400_000L))
                    .save(SpiceData.Saved(slug, "Return of the Blossoming Blade", "", now - 86_400_000L))
                    .record(SpiceData.Read(slug, "Return of the Blossoming Blade", "", "/title/$slug/11578620-chapter-185", "Ch.185", 5, 40, System.currentTimeMillis() - 3_600_000))
                    .record(SpiceData.Read("fghij-a-third-one", "A Third One With a Rather Long Title That Wraps", "", "/title/fghij-a-third-one/123-chapter-12", "Ch.12", 1, 0, System.currentTimeMillis() - 86_400_000)),
            )
        }
        val sm = SpiceMode(ctx, ctx.getSharedPreferences("spice-test", Context.MODE_PRIVATE))
        compose.waitForIdle()
        return sm
    }

    @Test @Config(qualifiers = "w412dp-h2400dp-xhdpi")
    fun spiceSettings() {
        val sm = spiceMode()
        shot("spice_settings", spiceColors) {
            Column(Modifier.fillMaxSize().background(spiceColors.bg)) {
                ComixTopBar("Spice settings", showBack = true, showBrand = false, auth = AuthState.LOGGED_OUT, {}, {}, {}, {}, spiceOn = true, accountControls = false)
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    SpiceSettingsScreen(
                        sm, canLock = true,
                        backup = SpiceBackupUi(
                            auto = true, folder = "Private/Spice", ownFolder = true, interval = "Daily",
                            status = "Last 3 hours ago: library, history and progress", running = false,
                        ),
                    )
                }
            }
        }
    }

    @Test fun spiceLibrary() {
        val sm = spiceMode(withData = true)
        shot("spice_library", spiceColors) {
            Frame(spiceColors, {
                ComixTopBar("Library", showBack = false, showBrand = false, auth = AuthState.LOGGED_OUT, {}, {}, {}, {},
                    sections = listOf("Library", "Downloaded"), spiceOn = true, onSpiceToggle = {}, accountControls = false)
            }, AppTab.LIBRARY) { SpiceLibraryScreen(sm) {} }
        }
    }

    @Test fun spiceHistory() {
        val sm = spiceMode(withData = true)
        shot("spice_history", spiceColors) {
            Frame(spiceColors, {
                ComixTopBar("History", showBack = false, showBrand = false, auth = AuthState.LOGGED_OUT, {}, {}, {}, {},
                    spiceOn = true, accountControls = false)
            }, AppTab.HISTORY) { SpiceHistoryScreen(sm) {} }
        }
    }

    @Test fun moreWithSpice() {
        val sm = spiceMode()
        shot("more_spice_off") {
            Frame(ComixColors(), {
                ComixTopBar("More", showBack = false, showBrand = false, auth = AuthState.LOGGED_IN, {}, {}, {}, {}, onSpiceToggle = {})
            }, AppTab.MORE) {
                MoreScreen(AuthState.LOGGED_IN, {}, {}, {}, {}, {}, {}, version = BuildConfig.VERSION_NAME.removeSuffix("-debug"), spice = sm)
            }
        }
    }

    @Test fun homeSpiceButton() = shot("home_spice_button") {
        Frame(ComixColors(), {
            ComixTopBar("", showBack = false, showBrand = true, auth = AuthState.LOGGED_IN, {}, {}, {}, {}, onSpiceToggle = {})
        }, AppTab.HOME) {}
    }
}
