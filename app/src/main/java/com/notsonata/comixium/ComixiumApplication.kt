package com.notsonata.comixium

import android.app.Application
import android.content.Context
import com.notsonata.comixium.alerts.BackgroundCheck
import com.notsonata.comixium.alerts.ChapterAlerts
import com.notsonata.comixium.alerts.Notify
import com.notsonata.comixium.backup.Backups
import com.notsonata.comixium.mangabaka.MangaBaka
import com.notsonata.comixium.update.Updater
import com.notsonata.comixium.web.WebEngine

class ComixiumApplication : Application() {
    lateinit var engine: WebEngine
        private set
    lateinit var updater: Updater
        private set
    lateinit var alerts: ChapterAlerts
        private set
    lateinit var backups: Backups
        private set
    lateinit var mangabaka: MangaBaka
        private set

    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        engine = WebEngine(this)
        val prefs = getSharedPreferences("comixium", Context.MODE_PRIVATE)
        updater = Updater(this, prefs)
        alerts = ChapterAlerts(this, prefs, engine.adBlocker)
        backups = Backups(this, prefs, engine)
        mangabaka = MangaBaka(this, engine)
        engine.onSpiceData = { mangabaka.onSpiceChanged() }
        Notify.channels(this)
        syncBackground()
        backups.sync()
    }

    /** (Re)schedules the background check after its settings change. */
    fun syncBackground() =
        BackgroundCheck.sync(this, alerts.enabled, alerts.intervalHours, updater.checkEnabled && updater.supported)
}
