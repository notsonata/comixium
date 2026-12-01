package com.notsonata.comixium.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.notsonata.comixium.ui.theme.LocalComixColors

/**
 * What notifications are for, before Android's permission prompt. [onAllow] goes on to Android's
 * prompt; [onNotNow] (or closing the dialog) doesn't ask Android at all.
 */
@Composable
fun NotificationExplainer(intervalHours: Int, onAllow: () -> Unit, onNotNow: () -> Unit) {
    val c = LocalComixColors.current
    AlertDialog(
        onDismissRequest = onNotNow,
        title = { Text("Get notified about new chapters?") },
        text = {
            Text(
                "When a series you follow on comix gets a new chapter, Comixium can send a notification. " +
                    "It also tells you when a new version of the app is out.\n\n" +
                    "It checks every $intervalHours hours in the background, only on a connection and when the battery " +
                    "isn't low, and marks nothing as read on comix. Change or turn it off in Settings → Notifications.\n\n" +
                    "If you allow it, Android asks for permission next.",
            )
        },
        confirmButton = { TextButton(onClick = onAllow) { Text("Allow", color = c.accent) } },
        dismissButton = { TextButton(onClick = onNotNow) { Text("Not now", color = c.text2) } },
        containerColor = c.surface,
        titleContentColor = c.textEmphasis,
        textContentColor = c.text2,
    )
}
