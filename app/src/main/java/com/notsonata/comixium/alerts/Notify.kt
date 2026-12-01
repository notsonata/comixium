package com.notsonata.comixium.alerts

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.notsonata.comixium.MainActivity
import com.notsonata.comixium.R
import com.notsonata.comixium.update.Releases
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/** Phone notifications: new chapters of followed series, and app updates. */
object Notify {
    const val CHANNEL_CHAPTERS = "chapters"
    const val CHANNEL_UPDATES = "updates"
    private const val GROUP_CHAPTERS = "com.notsonata.comixium.CHAPTERS"
    private const val ID_UPDATE = 1
    private const val ID_SUMMARY = 2
    /** Extra on the activity intent: show the update dialog. */
    const val EXTRA_SHOW_UPDATE = "com.notsonata.comixium.SHOW_UPDATE"

    fun channels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_CHAPTERS, "New chapters", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "New chapters of the series you follow on comix"
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_UPDATES, "App updates", NotificationManager.IMPORTANCE_LOW).apply {
                description = "A new version of Comixium is out"
            },
        )
    }

    fun allowed(context: Context): Boolean =
        (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()

    @Suppress("MissingPermission") // checked by allowed()
    suspend fun chapters(context: Context, items: List<ChapterAlerts.Item>) {
        if (items.isEmpty() || !allowed(context)) return
        channels(context)
        val nm = NotificationManagerCompat.from(context)
        items.forEach { item ->
            val poster = withContext(Dispatchers.IO) { bitmap(item.poster) }
            // The site's wording starts with the series name, which is the title already.
            val body = item.text.takeIf { item.title.isNotBlank() && it.startsWith(item.title) }
                ?.removePrefix(item.title)?.trim()?.ifBlank { null } ?: item.text
            val n = NotificationCompat.Builder(context, CHANNEL_CHAPTERS)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(item.title.ifBlank { "New chapter" })
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setLargeIcon(poster)
                .setSubText(item.time.ifBlank { null })
                .setContentIntent(open(context, item.url, item.key.hashCode()))
                .setAutoCancel(true)
                .setGroup(GROUP_CHAPTERS)
                .setCategory(NotificationCompat.CATEGORY_SOCIAL)
                .build()
            nm.notify(item.key, 0, n)
        }
        val shown = context.getSystemService(NotificationManager::class.java)?.activeNotifications
            ?.count { it.notification.group == GROUP_CHAPTERS && it.id == 0 } ?: 0
        if (shown > 1) {
            nm.notify(
                ID_SUMMARY,
                NotificationCompat.Builder(context, CHANNEL_CHAPTERS)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle("New chapters")
                    .setContentText("$shown series you follow have new chapters")
                    .setGroup(GROUP_CHAPTERS)
                    .setGroupSummary(true)
                    .setAutoCancel(true)
                    .setContentIntent(open(context, "", ID_SUMMARY))
                    .build(),
            )
        }
    }

    @Suppress("MissingPermission")
    fun update(context: Context, r: Releases.Release) {
        if (!allowed(context)) return
        channels(context)
        val intent = Intent(context, MainActivity::class.java).putExtra(EXTRA_SHOW_UPDATE, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val n = NotificationCompat.Builder(context, CHANNEL_UPDATES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Comixium ${r.version} is out" + if (r.prerelease) " (pre-release)" else "")
            .setContentText("Tap to see what's new and update")
            .setContentIntent(PendingIntent.getActivity(context, ID_UPDATE, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(ID_UPDATE, n)
    }

    /** Opens [url] (a comix address) in the app, or just the app. */
    private fun open(context: Context, url: String, code: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (url.isNotBlank()) intent.setAction(Intent.ACTION_VIEW).setData(Uri.parse(url))
        return PendingIntent.getActivity(context, code, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /** A cover, small, or null (the notification goes without it). */
    private fun bitmap(url: String): Bitmap? = runCatching {
        if (!url.startsWith("https://")) return null
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000
            readTimeout = 8_000
        }
        try {
            if (c.responseCode != 200) return null
            val bytes = c.inputStream.use { it.readBytes() }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= 192) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        } finally { c.disconnect() }
    }.getOrNull()
}
