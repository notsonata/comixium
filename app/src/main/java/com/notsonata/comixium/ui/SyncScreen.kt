package com.notsonata.comixium.ui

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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notsonata.comixium.ui.icons.Lucide
import com.notsonata.comixium.ui.theme.LocalComixColors
import com.notsonata.comixium.ui.theme.Poppins

/** MangaBaka sync as the Sync screen shows it (a plain holder, so it can be drawn without the app). */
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

/**
 * More → Sync, in private spice mode: spice reading to the user's MangaBaka library. (Outside spice
 * mode More's Sync row opens comix's own sync instead; nothing of spice mode shows there.)
 */
@Composable
fun SyncScreen(mb: MangaBakaUi) {
    val c = LocalComixColors.current
    var disconnect by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(c.bg).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Section("MANGABAKA") {
            if (mb.account == null) {
                LinkRow(
                    Lucide.Link, if (mb.connecting) "Connecting…" else "Connect MangaBaka",
                    subtitle = mb.status.ifBlank { "Sign in with MangaBaka, and what spice mode reads goes to your library there" },
                    onClick = mb.onConnect,
                )
            } else {
                ToggleRow(
                    Lucide.Refresh, "Sync spice entries automatically",
                    subtitle = "A minute after reading, onto a \"Comixium: Spice\" list made for you",
                    checked = mb.autoSync, onChange = mb.onAuto,
                )
                ToggleRow(
                    Lucide.EyeOff, "Add titles as private",
                    subtitle = "New entries on MangaBaka are private; ones already there keep their setting",
                    checked = mb.privateEntries, onChange = mb.onPrivate,
                )
                LinkRow(Lucide.Upload, if (mb.running) "Syncing…" else "Sync now", subtitle = mb.status.ifBlank { "Not synced yet" }, chevron = false, onClick = mb.onSyncNow)
                LinkRow(Lucide.LogOut, "Disconnect MangaBaka", subtitle = "Signed in as ${mb.account}", danger = true, chevron = false) { disconnect = true }
            }
        }
        Text(
            "Every title spice mode reads or saves goes to your MangaBaka library, with the chapters read, and onto a \"Comixium: Spice\" list. Chapters read only ever go up there, " +
                "and nothing is removed. Titles comix doesn't link to MangaBaka, AniList or MyAnimeList can't be matched. " +
                "Spice mode with a comix account has comix's own sync instead (More → Sync, outside spice mode).",
            style = Small, color = c.text3, modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 10.dp),
        )
        Spacer(Modifier.height(24.dp))
    }
    if (disconnect) {
        AlertDialog(
            onDismissRequest = { disconnect = false },
            containerColor = c.surface,
            title = { Text("Disconnect MangaBaka?", style = TextStyle(fontFamily = Poppins, fontSize = 17.sp, fontWeight = FontWeight.SemiBold), color = c.textEmphasis) },
            text = { Text("Spice reading stops going to MangaBaka. What's already there stays.", style = TextStyle(fontFamily = Poppins, fontSize = 13.sp), color = c.text2) },
            confirmButton = { TextButton(onClick = { disconnect = false; mb.onDisconnect() }) { Text("Disconnect", color = c.danger) } },
            dismissButton = { TextButton(onClick = { disconnect = false }) { Text("Cancel", color = c.text2) } },
        )
    }
}
