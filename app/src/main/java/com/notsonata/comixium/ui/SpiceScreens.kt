package com.notsonata.comixium.ui

import android.os.Build
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notsonata.comixium.spice.SpiceData
import com.notsonata.comixium.spice.SpiceMode
import com.notsonata.comixium.ui.icons.Lucide
import com.notsonata.comixium.ui.theme.LocalComixColors
import com.notsonata.comixium.ui.theme.Poppins
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

private val Body = TextStyle(fontFamily = Poppins, fontSize = 12.sp)
internal val Small = TextStyle(fontFamily = Poppins, fontSize = 12.sp)
private val RowTitle = TextStyle(fontFamily = Poppins, fontSize = 14.sp, fontWeight = FontWeight.Medium)

/** "Spice" beside the title while spice mode is on; a switch for it when the top bar button is on. */
@Composable
fun SpiceTag(onClick: (() -> Unit)?) {
    val c = LocalComixColors.current
    Row(
        Modifier
            .padding(horizontal = 2.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(c.accent.copy(alpha = 0.16f))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .semantics { contentDescription = if (onClick != null) "Spice mode on. Turn off" else "Spice mode on" }
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Lucide.Flame, null, tint = c.accent, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(4.dp))
        Text("Spice", style = TextStyle(fontFamily = Poppins, fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = c.accent)
    }
}

/** More's spice mode rows: the switch and its settings (or why it isn't available). */
@Composable
internal fun SpiceMoreSection(spice: SpiceMode, onToggle: (Boolean) -> Unit, onSettings: () -> Unit) {
    Section("SPICE MODE") {
        if (!spice.supported) {
            LinkRow(
                Lucide.Flame, "Spice mode",
                subtitle = "Needs a newer Android System WebView (version 123 or later). Update it from the Play Store.",
                chevron = false,
            ) {}
            return@Section
        }
        ToggleRow(
            Lucide.Flame, "Spice mode",
            subtitle = "A private session for adult titles",
            checked = spice.on, onChange = onToggle,
        )
        LinkRow(Lucide.Sliders, "Spice settings", subtitle = "Account, look, privacy, backup", onClick = onSettings)
    }
}

/** More's Account section while spice mode is on and private: no comix account, only this phone. */
@Composable
internal fun SpicePrivateAccount(onSettings: () -> Unit) {
    Section("ACCOUNT") {
        LinkRow(
            Lucide.Shield, "Private reading",
            subtitle = "Signed out of comix. Saved titles and history stay on this phone.",
            onClick = onSettings,
        )
    }
}

/**
 * Spice settings: switching, content filter, look, account, privacy, and the private data's backup.
 * Changes to what spice pages load with (filter, look, account) reload them.
 */
@Composable
fun SpiceSettingsScreen(spice: SpiceMode, canLock: Boolean, backup: SpiceBackupUi? = null, mangabaka: MangaBakaUi? = null, onCleared: () -> Unit = {}) {
    val c = LocalComixColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf<Confirm?>(null) }
    var folderChoice by remember { mutableStateOf(false) }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val json = spice.exportJson()
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(json.toByteArray()) } }.isSuccess
            }
            Toast.makeText(context, if (ok) "Spice data exported" else "Couldn't save the file", Toast.LENGTH_SHORT).show()
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            // A spice backup (a zip) rather than an exported file: restored like one.
            val zip = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)!!.use { s -> s.readNBytesCompat(2) } }.getOrNull()
            }?.let { it.size == 2 && it[0] == 'P'.code.toByte() && it[1] == 'K'.code.toByte() } == true
            if (zip && backup != null) { backup.onRestore(uri); return@launch }
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)!!.use { s ->
                        val bytes = s.readNBytesCompat(MAX_IMPORT + 1)
                        if (bytes.size > MAX_IMPORT) null else String(bytes)
                    }
                }.getOrNull()
            }
            val ok = text != null && spice.importJson(text)
            Toast.makeText(context, if (ok) "Spice data imported" else "That isn't a Comixium spice file", Toast.LENGTH_SHORT).show()
        }
    }

    Column(Modifier.fillMaxSize().background(c.bg).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Section("SWITCHING") {
            ToggleRow(
                Lucide.Clock, "Remember spice mode", subtitle = "Stay in spice mode when the app is closed and opened again",
                checked = spice.remember, onChange = spice::updateRemember,
            )
            ToggleRow(
                Lucide.Flame, "Top bar button", subtitle = "Turn spice mode on and off from the top bar",
                checked = spice.topBarIcon, onChange = spice::updateTopBarIcon,
            )
        }
        Section("CONTENT") {
            Choice(
                "Content filter", "What spice pages show. The site's Theme & content filter can change it too, until this changes.",
                listOf("adult" to "Adult only", "all" to "All ratings"),
                if (spice.adultOnly) "adult" else "all",
            ) { spice.updateAdultOnly(it == "adult") }
            Text(
                "Adult only: erotica and pornographic. All ratings: everything the site has.",
                style = Small, color = c.text3, modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
            )
        }
        Section("LOOK") {
            ToggleRow(
                Lucide.Palette, "Spice theme", subtitle = "The site's dark colours with a rosy accent",
                checked = spice.theme, onChange = spice::updateTheme,
            )
            if (spice.theme) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 56.dp, end = 12.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SpiceMode.ACCENTS.forEach { (name, hex) ->
                        val on = hex.equals(spice.accent, ignoreCase = true)
                        val color = Color(android.graphics.Color.parseColor(hex))
                        Box(
                            Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(color)
                                .border(2.dp, if (on) c.textEmphasis else Color.Transparent, CircleShape)
                                .clickable(enabled = !on) { spice.updateAccent(hex) }
                                .semantics { contentDescription = name; selected = on; role = Role.RadioButton },
                        )
                    }
                }
            }
        }
        Section("ACCOUNT") {
            AccountChoice(
                on = spice.account == SpiceMode.Account.PRIVATE,
                title = "Private",
                subtitle = "Signed out of comix. Saved titles, history and reading progress stay on this phone; comments and reviews are read-only.",
            ) { pickAccount(spice, SpiceMode.Account.PRIVATE) { confirm = it } }
            AccountChoice(
                on = spice.account == SpiceMode.Account.MAIN,
                title = "Your comix account",
                subtitle = "Spice pages use the app's comix login. What you read and follow goes to that account, on every device.",
            ) { pickAccount(spice, SpiceMode.Account.MAIN) { confirm = it } }
            AccountChoice(
                on = spice.account == SpiceMode.Account.SEPARATE,
                title = "A separate account",
                subtitle = "Log in to (or create) another comix account, used in spice mode only.",
            ) { pickAccount(spice, SpiceMode.Account.SEPARATE) { confirm = it } }
            Spacer(Modifier.height(6.dp))
        }
        Section("PRIVACY") {
            ToggleRow(
                Lucide.Lock, "Screen lock",
                subtitle = "Ask for your fingerprint, PIN or pattern before spice mode turns on",
                checked = spice.lock && canLock,
                onChange = { v ->
                    if (!canLock) Toast.makeText(context, "Set a screen lock in the phone's settings first", Toast.LENGTH_SHORT).show()
                    else spice.updateLock(v)
                },
            )
            ToggleRow(
                Lucide.Camera, "Allow screenshots",
                subtitle = "In spice mode. While they're blocked, the app is also hidden in recent apps",
                checked = spice.allowScreenshots, onChange = spice::updateAllowScreenshots,
            )
            // Blocking screenshots blanks the app in recent apps too; with them allowed, only
            // Android 13 and later can still hide it there.
            val recentsOwn = Build.VERSION.SDK_INT >= 33
            ToggleRow(
                Lucide.EyeOff, "Hide from recent apps",
                subtitle = if (recentsOwn) "A blank preview in recent apps while spice mode is on"
                else "Needs Android 13 or newer when screenshots are allowed",
                checked = !spice.allowScreenshots || (recentsOwn && spice.hideRecents),
                enabled = spice.allowScreenshots && recentsOwn,
                onChange = spice::updateHideRecents,
            )
        }
        // Private only: with a comix account, spice reading goes there, and comix's own sync applies.
        if (mangabaka != null && spice.account == SpiceMode.Account.PRIVATE) {
            Section("MANGABAKA") {
                val mb = mangabaka
                if (mb.account == null) {
                    LinkRow(
                        Lucide.Link, if (mb.connecting) "Connecting…" else "Connect MangaBaka",
                        subtitle = mb.status.ifBlank { "Sync what spice mode reads to your MangaBaka library" },
                        onClick = mb.onConnect,
                    )
                } else {
                    ToggleRow(Lucide.Refresh, "Sync automatically", subtitle = "A minute after reading, when online", checked = mb.autoSync, onChange = mb.onAuto)
                    ToggleRow(
                        Lucide.EyeOff, "Add titles as private",
                        subtitle = "New entries on MangaBaka are private; ones already there keep their setting",
                        checked = mb.privateEntries, onChange = mb.onPrivate,
                    )
                    LinkRow(Lucide.Upload, if (mb.running) "Syncing…" else "Sync now", subtitle = mb.status.ifBlank { "Not synced yet" }, chevron = false, onClick = mb.onSyncNow)
                    LinkRow(Lucide.LogOut, "Disconnect MangaBaka", subtitle = "Signed in as ${mb.account}", danger = true, chevron = false) {
                        confirm = Confirm("Disconnect MangaBaka?", "Spice reading stops going to MangaBaka. What's already there stays.", "Disconnect") { mb.onDisconnect() }
                    }
                }
            }
            Text(
                "Only spice mode syncs from here: its reading never reaches comix. Chapters read only ever go up on MangaBaka, and nothing is removed there. " +
                    "Titles comix doesn't link to MangaBaka, AniList or MyAnimeList can't be matched.",
                style = Small, color = c.text3, modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp),
            )
        }
        Section("YOUR SPICE DATA") {
            if (backup != null) {
                ToggleRow(
                    Lucide.Refresh, "Back up automatically",
                    subtitle = if (backup.folder == null) "Choose a folder for the backups first" else "${backup.interval} (More → Backup), with covers and settings",
                    checked = backup.auto, onChange = backup.onAuto,
                )
                LinkRow(
                    Lucide.Folder, "Backup folder",
                    subtitle = when {
                        backup.ownFolder -> "Its own: ${backup.folder}"
                        backup.folder != null -> "With the app's backups: ${backup.folder}"
                        else -> "Not chosen"
                    },
                ) { folderChoice = true }
                LinkRow(Lucide.Archive, if (backup.running) "Backing up…" else "Back up now", subtitle = backup.status, chevron = false, onClick = backup.onBackUpNow)
            }
            LinkRow(Lucide.Download, "Export", subtitle = "Saved titles, history and reading progress, to a file", chevron = false) {
                exporter.launch("comixium-spice-${LocalDate.now()}.json")
            }
            LinkRow(Lucide.Upload, "Import", subtitle = "Add a file exported before, or restore a spice backup (merged with what's here)", chevron = false) {
                importer.launch(arrayOf("application/json", "text/plain", "application/zip", "application/x-zip-compressed", "application/octet-stream"))
            }
            LinkRow(Lucide.Trash, "Clear spice data", subtitle = "Saved titles, history, progress, and spice mode's login and site data", danger = true, chevron = false) {
                confirm = Confirm(
                    "Clear spice data?",
                    "Saved titles, history and reading progress are deleted from this phone, and spice mode is signed out of comix. " +
                        "Spice downloads stay (Library → Downloaded, in spice mode). This can't be undone" +
                        (if (backup?.folder != null) "; a spice backup can bring them back." else "."),
                    "Clear",
                    slide = "Slide to clear",
                ) { spice.clearAll(); onCleared() }
            }
        }
        Text(
            "Spice mode keeps its own pages, login, site settings and downloads, apart from the app's. Nothing about it shows outside spice mode, and it sends no notifications.",
            style = Small, color = c.text3, modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 14.dp),
        )
        Spacer(Modifier.height(24.dp))
    }

    backup?.dialogs?.invoke()
    if (folderChoice && backup != null) {
        AlertDialog(
            onDismissRequest = { folderChoice = false },
            containerColor = c.surface,
            title = { Text("Where should spice backups go?", style = TextStyle(fontFamily = Poppins, fontSize = 17.sp, fontWeight = FontWeight.SemiBold), color = c.textEmphasis) },
            text = {
                Column {
                    TextButton(onClick = { folderChoice = false; backup.onAppFolder() }) { Text("With the app's backups", color = c.accent) }
                    TextButton(onClick = { folderChoice = false; backup.onOwnFolder() }) { Text("In a folder of their own…", color = c.accent) }
                    Text("A folder of their own keeps them apart, e.g. one only you look in.", style = Small, color = c.text3, modifier = Modifier.padding(start = 12.dp))
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { folderChoice = false }) { Text("Cancel", color = c.text2) } },
        )
    }

    confirm?.takeIf { it.slide != null }?.let { cf ->
        EraseDialog(cf.title, cf.text, cf.slide!!, onConfirm = cf.action, onDismiss = { confirm = null })
    }
    confirm?.takeIf { it.slide == null }?.let { cf ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            containerColor = c.surface,
            title = { Text(cf.title, style = TextStyle(fontFamily = Poppins, fontSize = 17.sp, fontWeight = FontWeight.SemiBold), color = c.textEmphasis) },
            text = { Text(cf.text, style = TextStyle(fontFamily = Poppins, fontSize = 13.sp), color = c.text2) },
            confirmButton = { TextButton(onClick = { confirm = null; cf.action() }) { Text(cf.button, color = c.accent) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel", color = c.text2) } },
        )
    }
}

/** A question before an action; with [slide], erasing: confirmed with a slider ([EraseDialog]). */
private class Confirm(val title: String, val text: String, val button: String, val slide: String? = null, val action: () -> Unit)

/** Changing who spice mode is on comix, after saying what that means. */
private fun pickAccount(spice: SpiceMode, a: SpiceMode.Account, ask: (Confirm) -> Unit) {
    if (a == spice.account) return
    val leaving = when (spice.account) {
        SpiceMode.Account.SEPARATE -> " Spice mode is signed out of its account."
        else -> ""
    }
    when (a) {
        SpiceMode.Account.PRIVATE -> ask(Confirm(
            "Read privately?",
            "Spice pages are signed out of comix. What you read and save from now on stays on this phone.$leaving",
            "Read privately",
        ) { spice.updateAccount(a) })
        SpiceMode.Account.MAIN -> ask(Confirm(
            "Use your comix account?",
            "Everything you read and follow in spice mode goes to your comix account: it shows in your library and history on every device, and in the app outside spice mode. That takes away most of spice mode's privacy. Saved titles and history kept on this phone stay here.$leaving",
            "Use my account",
        ) { spice.updateAccount(a) })
        SpiceMode.Account.SEPARATE -> ask(Confirm(
            "Use a separate account?",
            "Spice mode signs out, and you can log in to (or create) another comix account in spice mode. What you read goes to that account. Saved titles and history kept on this phone stay here.",
            "Continue",
        ) { spice.updateAccount(a) })
    }
}

@Composable
private fun AccountChoice(on: Boolean, title: String, subtitle: String, onClick: () -> Unit) {
    val c = LocalComixColors.current
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).semantics { role = Role.RadioButton; selected = on }
            .heightIn(min = 52.dp).padding(start = 4.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = on, onClick = onClick, colors = RadioButtonDefaults.colors(selectedColor = c.accent, unselectedColor = c.text3))
        Column(Modifier.weight(1f)) {
            Text(title, style = RowTitle, color = c.textEmphasis)
            Text(subtitle, style = Small, color = c.text3)
        }
    }
}

/** Spice Library: titles saved in spice mode (only on this phone). */
@Composable
fun SpiceLibraryScreen(spice: SpiceMode, onOpen: (String) -> Unit) {
    val list = spice.data.library
    var remove by remember { mutableStateOf<SpiceData.Saved?>(null) }
    if (list.isEmpty()) {
        SpiceEmpty(Lucide.Bookmark, "Nothing saved yet", "Save titles with the Save button on a series page. They're kept here, only on this phone.")
    } else {
        SpiceList {
            items(list, key = { "s" + it.key }) { s ->
                val last = spice.data.lastRead(s.slug)
                SpiceRow(
                    spice, s.slug, s.title.ifBlank { s.slug },
                    detail = last?.let { "Continue ${it.label.ifBlank { "reading" }}${if (it.page > 1) " · p. ${it.page}" else ""}" }
                        ?: "Saved ${ago(s.savedAt)}",
                    onClick = { onOpen("/title/${s.slug}") },
                    onRemove = { remove = s },
                    removeLabel = "Remove from library",
                )
            }
        }
    }
    remove?.let { s ->
        RemoveDialog("Remove ${s.title.ifBlank { "this title" }} from the spice library?", "Remove", onDismiss = { remove = null }) { spice.unsave(s.slug) }
    }
}

/** Spice History: the last chapter read of each title, and where (only on this phone). */
@Composable
fun SpiceHistoryScreen(spice: SpiceMode, onOpen: (String) -> Unit) {
    val list = spice.data.history
    var remove by remember { mutableStateOf<SpiceData.Read?>(null) }
    if (list.isEmpty()) {
        SpiceEmpty(Lucide.History, "Nothing read yet", "Chapters read in spice mode show up here, only on this phone.")
    } else {
        SpiceList {
            items(list, key = { "h" + it.key }) { r ->
                val page = when {
                    r.pages > 0 -> " · p. ${r.page}/${r.pages}"
                    r.page > 1 -> " · p. ${r.page}"
                    else -> ""
                }
                SpiceRow(
                    spice, r.slug, r.title.ifBlank { r.slug },
                    detail = "${r.label.ifBlank { "Chapter" }}$page · ${ago(r.at)}",
                    onClick = { onOpen(r.resumePath) },
                    onRemove = { remove = r },
                    removeLabel = "Remove from history",
                )
            }
        }
    }
    remove?.let { r ->
        RemoveDialog(
            "Remove ${r.title.ifBlank { "this title" }} from spice history?",
            "Remove", text = "Its reading progress and read chapters go too.", onDismiss = { remove = null },
        ) { spice.forget(r.slug) }
    }
}

@Composable
private fun SpiceList(content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    val c = LocalComixColors.current
    LazyColumn(Modifier.fillMaxSize().background(c.bg).padding(horizontal = 16.dp)) {
        item { Spacer(Modifier.height(10.dp)) }
        content()
        item {
            Text(
                "Spice mode keeps these on this phone only. Back them up from More → Spice settings.",
                style = Small, color = c.text4, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
            )
        }
    }
}

@Composable
private fun SpiceRow(spice: SpiceMode, slug: String, title: String, detail: String, onClick: () -> Unit, onRemove: () -> Unit, removeLabel: String) {
    val c = LocalComixColors.current
    val cover by produceState<ImageBitmap?>(null, slug, spice.coversVersion) {
        value = withContext(Dispatchers.IO) { spice.cover(slug)?.asImageBitmap() }
    }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(12.dp)).background(c.surface)
            .clickable(onClick = onClick).padding(start = 10.dp, top = 10.dp, bottom = 10.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(44.dp).height(62.dp).clip(RoundedCornerShape(6.dp)).background(c.surface2), contentAlignment = Alignment.Center) {
            val bmp = cover
            if (bmp != null) Image(bmp, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Icon(Lucide.Bookmark, null, tint = c.text4, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = RowTitle, color = c.textEmphasis, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(detail, style = Body, color = c.text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onRemove) {
            Icon(Lucide.X, removeLabel, tint = c.text4, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun SpiceEmpty(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, text: String) {
    val c = LocalComixColors.current
    Column(
        Modifier.fillMaxSize().background(c.bg).padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)).background(c.surface), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = c.accent, modifier = Modifier.size(26.dp))
        }
        Spacer(Modifier.height(16.dp))
        Text(title, style = TextStyle(fontFamily = Poppins, fontSize = 16.sp, fontWeight = FontWeight.SemiBold), color = c.textEmphasis)
        Spacer(Modifier.height(6.dp))
        Text(text, style = TextStyle(fontFamily = Poppins, fontSize = 13.sp), color = c.text2, textAlign = TextAlign.Center)
    }
}

@Composable
private fun RemoveDialog(title: String, button: String, text: String? = null, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val c = LocalComixColors.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        title = { Text(title, style = TextStyle(fontFamily = Poppins, fontSize = 16.sp, fontWeight = FontWeight.SemiBold), color = c.textEmphasis) },
        text = text?.let { { Text(it, style = TextStyle(fontFamily = Poppins, fontSize = 13.sp), color = c.text2) } },
        confirmButton = { TextButton(onClick = { onDismiss(); onConfirm() }) { Text(button, color = c.danger) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = c.text2) } },
    )
}

private fun ago(at: Long): String =
    if (at <= 0) "a while ago" else DateUtils.getRelativeTimeSpanString(at, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()

/** An import file bigger than this isn't one of ours. */
private const val MAX_IMPORT = 8 * 1024 * 1024

private fun java.io.InputStream.readNBytesCompat(n: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(16 * 1024)
    var total = 0
    while (total < n) {
        val r = read(buf, 0, minOf(buf.size, n - total))
        if (r < 0) break
        out.write(buf, 0, r)
        total += r
    }
    return out.toByteArray()
}

/** MangaBaka sync as Spice settings shows it (a plain holder, so it can be drawn without the app). */
class MangaBakaUi(
    /** Signed in as; null when not connected. */
    val account: String?,
    val connecting: Boolean,
    val autoSync: Boolean,
    val privateEntries: Boolean,
    val status: String,
    val running: Boolean,
    val onConnect: () -> Unit = {},
    val onAuto: (Boolean) -> Unit = {},
    val onPrivate: (Boolean) -> Unit = {},
    val onSyncNow: () -> Unit = {},
    val onDisconnect: () -> Unit = {},
)
