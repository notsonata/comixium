package com.notsonata.comixium.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notsonata.comixium.ui.theme.LocalComixColors
import com.notsonata.comixium.ui.theme.Poppins
import com.notsonata.comixium.alerts.ChapterAlerts
import com.notsonata.comixium.alerts.Notify
import com.notsonata.comixium.ui.icons.Lucide
import com.notsonata.comixium.update.Updater
import kotlinx.coroutines.launch

/** Settings → Notifications: new chapters of followed series. [onChanged] reschedules the background check. */
@Composable
fun NotificationSettings(alerts: ChapterAlerts, onChanged: () -> Unit) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(Notify.allowed(context)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        allowed = Notify.allowed(context)
        // Asked before and refused: Android won't ask again, so open Comixium's notification settings.
        if (!ok) openNotificationSettings(context)
    }
    fun allow() {
        if (Build.VERSION.SDK_INT >= 33 && !Notify.allowed(context)) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        else openNotificationSettings(context)
    }
    // Turning New chapters on explains what the notifications are for before Android asks.
    var explain by remember { mutableStateOf(false) }
    if (explain) {
        NotificationExplainer(alerts.intervalHours, onAllow = { explain = false; allow() }, onNotNow = { explain = false })
    }
    Section("NOTIFICATIONS") {
        ToggleRow(
            Lucide.Bell, "New chapters",
            subtitle = "New chapters of the series you follow on comix (signed in)",
            checked = alerts.enabled,
            onChange = {
                alerts.updateEnabled(it)
                onChanged()
                if (it && !Notify.allowed(context)) explain = true
            },
        )
        Choice(
            "Check every", "Each check opens one small page of the site, without images",
            ChapterAlerts.INTERVALS.map { it.toString() to "$it h" }, alerts.intervalHours.toString(), enabled = alerts.enabled,
        ) { alerts.updateInterval(it.toInt()); onChanged() }
        // How the last check went (a status line, not part of the switch).
        alerts.lastChecked.takeIf { alerts.enabled && it > 0 }?.let {
            Text(
                "Last check " + DateUtils.getRelativeTimeSpanString(it, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS) + ": " + alerts.lastResult.lowercase(),
                style = TextStyle(fontFamily = Poppins, fontSize = 12.sp), color = LocalComixColors.current.text3,
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
            )
        }
        if (alerts.enabled && !allowed) {
            LinkRow(Lucide.Bell, "Allow notifications", subtitle = "Android has Comixium's notifications turned off", accent = true, chevron = false) { allow() }
        }
    }
}

/** Settings → Updates. */
@Composable
fun UpdateSettings(updater: Updater, onChanged: () -> Unit) {
    if (!updater.supported) return
    val scope = rememberCoroutineScope()
    Section("UPDATES") {
        ToggleRow(
            Lucide.Refresh, "Check for updates", subtitle = "From Comixium's GitHub releases, on launch and in the background",
            checked = updater.checkEnabled, onChange = { updater.updateCheckEnabled(it); onChanged() },
        )
        ToggleRow(
            Lucide.Upload, "Pre-releases",
            subtitle = "Also offer betas: builds not tested on a phone yet",
            checked = updater.includePre, onChange = updater::updateIncludePre,
        )
        val r = updater.available
        val status = when (updater.state) {
            Updater.State.Checking -> "Checking…"
            is Updater.State.Failed -> (updater.state as Updater.State.Failed).why
            else -> "You have ${updater.installed.version}" + (updater.lastChecked.takeIf { it > 0 }?.let {
                ", checked " + DateUtils.getRelativeTimeSpanString(it, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
            } ?: "")
        }
        if (r != null) {
            LinkRow(Lucide.Download, "Update to ${r.version}" + if (r.version == updater.installed.version) " (new build)" else "", subtitle = status, accent = true) {
                updater.prompt = true
            }
        } else {
            LinkRow(Lucide.Download, "Check now", subtitle = status, chevron = false) {
                scope.launch {
                    updater.clearProblem()
                    updater.check(force = true)
                    updater.prompt = updater.available != null
                }
            }
        }
    }
}

private fun openNotificationSettings(context: android.content.Context) {
    val i = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(i) }
}
