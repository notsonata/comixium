package com.notsonata.comixium.backup

import org.json.JSONObject
import java.io.File

/**
 * Each title's ids on AniList, MyAnimeList, MangaUpdates, MangaDex and MangaBaka, as comix's own
 * pages list them (`links`), kept per profile (spice mode's apart) for backups' tracker files and
 * for syncing. The page script sends them as series and chapter pages open; backups look up the
 * ones still missing. The newest [MAX] titles are kept.
 */
class TitleIds(private val file: File) {
    private var map: LinkedHashMap<String, TrackerExport.Ids>? = null
    private var dirty = false

    @Synchronized
    private fun loaded(): LinkedHashMap<String, TrackerExport.Ids> = map ?: LinkedHashMap<String, TrackerExport.Ids>().also { m ->
        runCatching {
            val o = JSONObject(file.readText())
            o.keys().forEach { k -> m[k] = TrackerExport.Ids.fromJson(o.optJSONObject(k)) }
        }
        map = m
    }

    @Synchronized
    fun get(hid: String): TrackerExport.Ids = loaded()[hid] ?: TrackerExport.Ids()

    @Synchronized
    fun has(hid: String): Boolean = loaded().containsKey(hid)

    /** Keeps [ids] for series [hid] (even none: then it isn't looked up again). */
    @Synchronized
    fun put(hid: String, ids: TrackerExport.Ids) {
        if (!HID.matches(hid)) return
        val m = loaded()
        if (m[hid] == ids) return
        m.remove(hid)
        m[hid] = ids
        while (m.size > MAX) m.remove(m.keys.first())
        dirty = true
    }

    /** Writes changes to disk (IO thread). */
    @Synchronized
    fun save() {
        if (!dirty) return
        val o = JSONObject()
        loaded().forEach { (k, v) -> o.put(k, v.toJson()) }
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeText(o.toString())
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
            dirty = false
        }
    }

    @Synchronized
    fun clear() {
        map = LinkedHashMap()
        dirty = false
        file.delete()
    }

    companion object {
        const val MAX = 5000
        val HID = Regex("^[A-Za-z0-9]{1,16}$")
    }
}
