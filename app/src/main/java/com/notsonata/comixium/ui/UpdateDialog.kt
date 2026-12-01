package com.notsonata.comixium.ui

import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notsonata.comixium.ui.theme.LocalComixColors
import com.notsonata.comixium.ui.theme.Poppins
import com.notsonata.comixium.update.Updater

/** A new version: what's new, and Update (download, check, install). */
@Composable
fun UpdateDialog(updater: Updater, onDismiss: () -> Unit) {
    val c = LocalComixColors.current
    val context = LocalContext.current
    val r = updater.available
    val state = updater.state
    val busy = state is Updater.State.Downloading || state is Updater.State.Installing
    AlertDialog(
        // Closing it counts as Later: the same update isn't offered again on the next launch.
        onDismissRequest = {
            if (!busy) {
                r?.let(updater::dismiss)
                updater.clearProblem()
                onDismiss()
            }
        },
        title = {
            Text(
                when {
                    r == null -> "Comixium is up to date"
                    r.version == updater.installed.version -> "A new build of ${r.version}"
                    else -> "Comixium ${r.version}" + if (r.prerelease) " (pre-release)" else ""
                },
            )
        },
        text = {
            Column {
                when (state) {
                    is Updater.State.Downloading -> {
                        val total = state.total.takeIf { it > 0 } ?: r?.apkBytes ?: 0
                        Text("Downloading " + Formatter.formatShortFileSize(context, state.done) + (if (total > 0) " of " + Formatter.formatShortFileSize(context, total) else ""))
                        Spacer(Modifier.height(10.dp))
                        if (total > 0) {
                            LinearProgressIndicator(progress = { (state.done.toFloat() / total).coerceIn(0f, 1f) }, Modifier.fillMaxWidth(), color = c.accent, trackColor = c.surface3)
                        } else {
                            LinearProgressIndicator(Modifier.fillMaxWidth(), color = c.accent, trackColor = c.surface3)
                        }
                    }
                    is Updater.State.Installing ->
                        Text("Installing. Comixium closes when it's done: open it again to use the new version.")
                    is Updater.State.NeedsPermission ->
                        Text("Android asks once: turn on \"Allow from this source\" for Comixium, then come back and tap Update.")
                    is Updater.State.Failed -> Text(state.why, color = c.danger)
                    else -> when {
                        r == null -> Text("You have the newest version, ${updater.installed.version}.")
                        else -> {
                            if (r.prerelease) {
                                Text("Not tested on a phone yet.", color = c.text3, style = TextStyle(fontFamily = Poppins, fontSize = 13.sp))
                                Spacer(Modifier.height(8.dp))
                            }
                            Text(
                                r.notes.ifBlank { "No notes for this version." },
                                Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                                style = TextStyle(fontFamily = Poppins, fontSize = 14.sp, lineHeight = 20.sp),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row {
                when {
                    r == null -> TextButton(onClick = onDismiss) { Text("OK", color = c.accent) }
                    state is Updater.State.NeedsPermission ->
                        TextButton(onClick = { updater.openInstallSetting(context) }) { Text("Open setting", color = c.accent) }
                    state is Updater.State.Failed -> {
                        TextButton(onClick = {
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(r.page.ifBlank { Updater.RELEASES_PAGE }))) }
                        }) { Text("Release page", color = c.text2) }
                        TextButton(onClick = { updater.clearProblem(); updater.install(r) }) { Text("Retry", color = c.accent) }
                    }
                    busy -> {}
                    else -> TextButton(onClick = { updater.install(r) }) { Text("Update", color = c.accent) }
                }
            }
        },
        dismissButton = {
            if (r != null && !busy) {
                TextButton(onClick = {
                    updater.dismiss(r)
                    updater.clearProblem()
                    onDismiss()
                }) { Text("Later", color = c.text2) }
            }
        },
        containerColor = c.surface,
        titleContentColor = c.textEmphasis,
        textContentColor = c.text2,
    )
}
