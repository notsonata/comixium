package com.notsonata.comixium.ui

import android.app.Activity
import android.net.Uri
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notsonata.comixium.backup.BackupFormat
import com.notsonata.comixium.backup.BackupFormat.Kind
import com.notsonata.comixium.backup.Backups
import com.notsonata.comixium.ui.icons.Lucide
import com.notsonata.comixium.ui.theme.LocalComixColors
import com.notsonata.comixium.ui.theme.Poppins
import com.notsonata.comixium.web.Downloads
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What More → Backup shows, and what its rows do (a plain holder, so it can be drawn without the app). */
class BackupUi(
    val auto: Boolean,
    /** The folder's name, or null if none is chosen. */
    val folder: String?,
    val intervalHours: Int,
    val keep: Int,
    val status: String,
    val running: Boolean,
    /** The kept comix follow list ("120 titles, exported 2 hours ago (name)"), or null. */
    val follows: String?,
    val onAuto: (Boolean) -> Unit = {},
    val onFolder: () -> Unit = {},
    val onInterval: (Int) -> Unit = {},
    val onKeep: (Int) -> Unit = {},
    val onBackUpNow: () -> Unit = {},
    val onRestore: () -> Unit = {},
    val onSaveFollows: () -> Unit = {},
    val dialogs: @Composable () -> Unit = {},
)

/**
 * More → Backup: automatic backups to a folder on the phone, backing up and restoring by hand, and
 * the comix follow list kept from comix's own export. Spice mode's backups are in Spice settings.
 */
@Composable
fun BackupScreen(backups: Backups) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var turnOnAfterPick by remember { mutableStateOf(false) }
    val restore = rememberRestore(backups, only = null)
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            backups.updateFolder(uri)
            if (turnOnAfterPick) backups.updateAuto(true)
        }
        turnOnAfterPick = false
    }
    val kept = remember(backups.appStatus) { backups.follows.saved(null) }
    BackupContent(
        BackupUi(
            auto = backups.auto && backups.folder != null,
            folder = backups.label(backups.folder),
            intervalHours = backups.intervalHours,
            keep = backups.keep,
            status = statusLine(backups.appStatus),
            running = backups.running == Kind.APP,
            follows = kept?.let { "${it.titles} titles, exported ${backupAgo(it.at)}" + (if (it.account.isNotEmpty()) " (${it.account})" else "") },
            onAuto = { on -> if (on && backups.folder == null) { turnOnAfterPick = true; pickFolder.launch(null) } else backups.updateAuto(on) },
            onFolder = { pickFolder.launch(null) },
            onInterval = backups::updateInterval,
            onKeep = backups::updateKeep,
            onBackUpNow = {
                if (backups.running == null) {
                    if (backups.folder == null) pickFolder.launch(null)
                    else scope.launch {
                        val s = backups.backUp(Kind.APP)
                        if (!s.ok) Toast.makeText(context, s.text, Toast.LENGTH_LONG).show()
                    }
                }
            },
            onRestore = { restore.pick() },
            onSaveFollows = {
                if (kept == null) Toast.makeText(context, "Sign in to comix, then back up", Toast.LENGTH_SHORT).show()
                else scope.launch { saveFollowList(context, kept.listFiles, kept.at) }
            },
            dialogs = { restore.Dialogs() },
        ),
    )
}

@Composable
fun BackupContent(ui: BackupUi) {
    val c = LocalComixColors.current
    Column(Modifier.fillMaxSize().background(c.bg).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Section("AUTOMATIC") {
            ToggleRow(
                Lucide.Refresh, "Back up automatically",
                subtitle = if (ui.folder == null) "Choose a folder for the backups first" else "${Backups.intervalLabel(ui.intervalHours)}, when the battery isn't low",
                checked = ui.auto, onChange = ui.onAuto,
            )
            LinkRow(Lucide.Folder, "Folder", subtitle = ui.folder ?: "Not chosen. Backups in a folder of your own outlive the app (Documents works)", onClick = ui.onFolder)
            Choice(
                "How often", null,
                Backups.INTERVALS.map { it.toString() to shortInterval(it) }, ui.intervalHours.toString(),
                enabled = ui.auto, onSelect = { ui.onInterval(it.toInt()) },
            )
            Choice(
                "Keep", "The newest backups stay; older ones are deleted (nothing else in the folder is touched)",
                Backups.KEEPS.map { it.toString() to "$it" }, ui.keep.toString(),
                onSelect = { ui.onKeep(it.toInt()) },
            )
        }
        Section("NOW") {
            LinkRow(Lucide.Archive, if (ui.running) "Backing up…" else "Back up now", subtitle = ui.status, chevron = false, onClick = ui.onBackUpNow)
            LinkRow(Lucide.Undo, "Restore from a backup", subtitle = "Settings and comix's data on this phone, from a backup file", chevron = false, onClick = ui.onRestore)
        }
        Section("COMIX FOLLOW LIST") {
            LinkRow(
                Lucide.ListBullets, "Save it to Downloads",
                subtitle = ui.follows ?: "Not exported yet: backups ask comix for it while you're signed in",
                chevron = false, onClick = ui.onSaveFollows,
            )
        }
        Text(
            "A backup has the app's settings, what comix keeps on this phone (its settings, search history, recently viewed, reader choices) " +
                "and, signed in, your comix follow list as comix exports it (CSV, links, and MyAnimeList XML for comix's Import and other trackers). " +
                "comix keeps the follow list on its servers: each backup asks for it, and keeps the last one it got for when comix is down. " +
                "No login, password or downloaded chapters are in it. Spice mode's backups are in Spice settings.",
            style = Small, color = c.text3, modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 14.dp),
        )
        Spacer(Modifier.height(24.dp))
    }
    ui.dialogs()
}

private fun shortInterval(h: Int) = when (h) {
    12 -> "12 h"
    24 -> "Daily"
    72 -> "3 days"
    168 -> "Weekly"
    else -> "$h h"
}

internal fun statusLine(st: Backups.Status): String = when {
    st.tried == 0L -> "Nothing backed up yet"
    st.ok -> "Last ${backupAgo(st.okAt)}: ${st.text}"
    st.okAt > 0 -> "${st.text}. Last good one ${backupAgo(st.okAt)}"
    else -> st.text
}

private fun backupDate(at: Long): String = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(Date(at))

internal fun backupAgo(at: Long): String = DateUtils.getRelativeTimeSpanString(at, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString().lowercase()

/** Saves comix's export files to Downloads, for comix's Import or another tracker. */
internal suspend fun saveFollowList(context: android.content.Context, files: Map<String, ByteArray>, at: Long) {
    val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(at))
    withContext(Dispatchers.IO) {
        files.forEach { (name, bytes) ->
            val ext = name.substringAfterLast('.')
            val mime = when (ext) { "csv" -> "text/csv"; "xml" -> "text/xml"; else -> "text/plain" }
            Downloads.saveBytes(context, "comix-follow-list-$day.$ext", mime, bytes)
        }
    }
}

/** Picking a backup file, checking it, putting it back, and restarting; [only] limits it to one kind. */
internal class RestoreFlow(
    private val backups: Backups,
    private val only: Kind?,
    private val context: android.content.Context,
    private val scope: kotlinx.coroutines.CoroutineScope,
    private val launch: (Array<String>) -> Unit,
) {
    var asking by mutableStateOf<BackupFormat.Contents?>(null)
    var done by mutableStateOf<Backups.Restore.Done?>(null)
    var working by mutableStateOf(false)
    var restarting by mutableStateOf(false)

    fun pick() = launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))

    fun picked(uri: Uri?) {
        if (uri == null) return
        scope.launch {
            val contents = backups.inspect(uri)
            when {
                contents == null -> toast("That isn't a Comixium backup")
                only != null && contents.manifest.kind != only ->
                    toast(if (only == Kind.SPICE) "That's the app's backup: restore it in More → Backup" else "That's a spice mode backup")
                else -> asking = contents
            }
        }
    }

    private fun toast(s: String) = Toast.makeText(context, s, Toast.LENGTH_LONG).show()

    @Composable
    fun Dialogs() {
        val c = LocalComixColors.current
        val title = TextStyle(fontFamily = Poppins, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        val body = TextStyle(fontFamily = Poppins, fontSize = 13.sp)
        asking?.let { contents ->
            val m = contents.manifest
            val date = backupDate(m.createdAt)
            AlertDialog(
                onDismissRequest = { if (!working) asking = null },
                containerColor = c.surface,
                title = { Text(if (m.kind == Kind.SPICE) "Restore spice data?" else "Restore this backup?", style = title, color = c.textEmphasis) },
                text = {
                    Text(
                        "From $date. " + if (m.kind == Kind.SPICE) {
                            "Its saved titles, history and progress are added to what spice mode has; its spice settings and site data replace the current ones. Comixium restarts afterwards."
                        } else {
                            "Its settings and comix's data on this phone replace the current ones (your login stays). Comixium restarts afterwards."
                        },
                        style = body, color = c.text2,
                    )
                },
                confirmButton = {
                    TextButton(enabled = !working, onClick = {
                        working = true
                        scope.launch {
                            when (val r = backups.restore(contents)) {
                                is Backups.Restore.Done -> done = r
                                is Backups.Restore.Failed -> toast(r.why)
                            }
                            working = false
                            asking = null
                        }
                    }) { Text(if (working) "Restoring…" else "Restore", color = c.accent) }
                },
                dismissButton = { TextButton(enabled = !working, onClick = { asking = null }) { Text("Cancel", color = c.text2) } },
            )
        }
        done?.let { r ->
            AlertDialog(
                onDismissRequest = {},
                containerColor = c.surface,
                title = { Text("Restored", style = title, color = c.textEmphasis) },
                text = {
                    Column {
                        Text(
                            if (restarting) "Restarting…" else "Comixium restarts to finish." + if (r.follows.isNotEmpty()) {
                                " The backup also has your comix follow list (${r.manifest.titles} titles). comix keeps it on your account; " +
                                    "if it's missing there, save it and add it with comix's Import (account page → Import / Export / Sync)."
                            } else "",
                            style = body, color = c.text2,
                        )
                        if (r.follows.isNotEmpty() && !restarting) {
                            TextButton(onClick = { scope.launch { saveFollowList(context, r.follows, r.manifest.followsAt) } }) {
                                Text("Save follow list to Downloads", color = c.accent)
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(enabled = !restarting, onClick = {
                        restarting = true
                        val activity = context as? Activity
                        scope.launch { if (activity != null) backups.restart(activity) }
                    }) { Text("Restart now", color = c.accent) }
                },
            )
        }
    }
}

@Composable
internal fun rememberRestore(backups: Backups, only: Kind?): RestoreFlow {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val holder = remember { arrayOfNulls<RestoreFlow>(1) }
    val opener = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> holder[0]?.picked(uri) }
    val flow = remember(backups, only) { RestoreFlow(backups, only, context, scope) { types -> opener.launch(types) } }
    holder[0] = flow
    return flow
}

/** Spice mode's backup settings as Spice settings shows them (a plain holder, so it can be drawn without the app). */
class SpiceBackupUi(
    val auto: Boolean,
    /** The folder's name, or null if none is chosen (its own or the app's). */
    val folder: String?,
    /** Whether spice backups have a folder of their own. */
    val ownFolder: Boolean,
    val interval: String,
    val status: String,
    val running: Boolean,
    val onAuto: (Boolean) -> Unit = {},
    val onOwnFolder: () -> Unit = {},
    val onAppFolder: () -> Unit = {},
    val onBackUpNow: () -> Unit = {},
    /** A spice backup zip picked in Import. */
    val onRestore: (Uri) -> Unit = {},
    val dialogs: @Composable () -> Unit = {},
)

@Composable
fun rememberSpiceBackup(backups: Backups): SpiceBackupUi {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var turnOnAfterPick by remember { mutableStateOf(false) }
    val restore = rememberRestore(backups, only = Kind.SPICE)
    val pickOwn = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            backups.updateSpiceFolder(uri)
            if (turnOnAfterPick) backups.updateSpiceAuto(true)
        }
        turnOnAfterPick = false
    }
    val folder = backups.folderFor(Kind.SPICE)
    return SpiceBackupUi(
        auto = backups.spiceAuto && folder != null,
        folder = backups.label(folder),
        ownFolder = backups.spiceFolder != null,
        interval = Backups.intervalLabel(backups.intervalHours),
        status = statusLine(backups.spiceStatus),
        running = backups.running == Kind.SPICE,
        onAuto = { on -> if (on && folder == null) { turnOnAfterPick = true; pickOwn.launch(null) } else backups.updateSpiceAuto(on) },
        onOwnFolder = { pickOwn.launch(null) },
        onAppFolder = { backups.updateSpiceFolder(null) },
        onBackUpNow = {
            if (backups.running == null) {
                if (folder == null) pickOwn.launch(null)
                else scope.launch {
                    val s = backups.backUp(Kind.SPICE)
                    if (!s.ok) Toast.makeText(context, s.text, Toast.LENGTH_LONG).show()
                }
            }
        },
        onRestore = { restore.picked(it) },
        dialogs = { restore.Dialogs() },
    )
}
