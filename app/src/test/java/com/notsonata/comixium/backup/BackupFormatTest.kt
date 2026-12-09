package com.notsonata.comixium.backup

import com.notsonata.comixium.backup.BackupFormat.Kind
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BackupFormatTest {
    private val utc = TimeZone.getTimeZone("UTC")

    @Test fun namesSortByTimeAndKindsStayApart() {
        val a = BackupFormat.fileName(Kind.APP, 1_765_290_605_000L, utc)
        assertEquals("comixium-backup-2025-12-09_14-30-05.zip", a)
        val s = BackupFormat.fileName(Kind.SPICE, 1_765_290_605_000L, utc)
        assertEquals("comixium-spice-backup-2025-12-09_14-30-05.zip", s)
        assertTrue(BackupFormat.isBackup(a, Kind.APP))
        assertFalse(BackupFormat.isBackup(s, Kind.APP))
        assertTrue(BackupFormat.isBackup(s, Kind.SPICE))
        assertFalse(BackupFormat.isBackup(a, Kind.SPICE))
        assertFalse(BackupFormat.isBackup("comixium-backup-notes.zip", Kind.APP))
        assertFalse(BackupFormat.isBackup("comixium-backup-2025-12-09_14-30-05 (1).zip", Kind.APP))
    }

    @Test fun keepsTheNewestAndLeavesOtherFilesAlone() {
        val names = listOf(
            "comixium-backup-2025-12-01_10-00-00.zip",
            "comixium-backup-2025-12-03_10-00-00.zip",
            "comixium-backup-2025-12-02_10-00-00.zip",
            "comixium-spice-backup-2025-11-01_10-00-00.zip",
            "holiday.jpg",
        )
        assertEquals(listOf("comixium-backup-2025-12-01_10-00-00.zip"), BackupFormat.toDelete(names, Kind.APP, 2))
        assertEquals(emptyList<String>(), BackupFormat.toDelete(names, Kind.SPICE, 1))
        // At least one always stays.
        assertEquals(2, BackupFormat.toDelete(names, Kind.APP, 0).size)
    }

    @Test fun settingsCarryOnlyTheirKindAndComeBackTyped() {
        val all = mapOf(
            "reader_immersive" to false, "home_columns" to 3, "recent_searches" to "[\"solo\"]",
            "alerts_last" to 123L, "signed_in" to true, "update_found_json" to "{}", "domains_active" to "comix.ws",
            "spice_accent" to "#f2627b", "spice_was_on" to true, "backup_folder" to "content://x",
        )
        val app = BackupFormat.settingsFrom(BackupFormat.settingsJson(all, Kind.APP), Kind.APP)
        assertEquals(mapOf("home_columns" to 3, "reader_immersive" to false, "recent_searches" to "[\"solo\"]"), app)
        val spice = BackupFormat.settingsFrom(BackupFormat.settingsJson(all, Kind.SPICE), Kind.SPICE)
        assertEquals(mapOf("spice_accent" to "#f2627b"), spice)
        // A spice file can't set the app's settings, and the reverse.
        assertEquals(emptyMap<String, Any>(), BackupFormat.settingsFrom(BackupFormat.settingsJson(all, Kind.SPICE), Kind.APP))
    }

    @Test fun siteDataNeverCarriesTheLogin() {
        val storage = JSONObject().put("auth", "{\"token\":\"x\"}").put("settings_v2", "{}").put("recentlyViewed", "[]")
            .put("anilistToken", "y").put("big", "x".repeat(600 * 1024))
        val o = JSONObject(BackupFormat.siteDataJson(storage))
        assertEquals(setOf("settings_v2", "recentlyViewed"), o.keys().asSequence().toSet())
        assertEquals(setOf("settings_v2"), BackupFormat.siteDataFrom("{\"auth\":\"x\",\"settings_v2\":\"{}\"}")!!.keys().asSequence().toSet())
    }

    @Test fun writesAndReadsBack() {
        val m = BackupFormat.Manifest(Kind.APP, BackupFormat.FORMAT, 5L, "2.0.1", followsAt = 4L, account = "me", titles = 2)
        val out = ByteArrayOutputStream()
        BackupFormat.write(
            out, m,
            mapOf(
                BackupFormat.SETTINGS to "{}".toByteArray(),
                "comix/manga-list.txt" to "https://comix.ws/title/a\n".toByteArray(),
                "covers/abc.img" to byteArrayOf(1, 2, 3),
                "comix/history.json" to "[]".toByteArray(),
                "trackers/myanimelist.xml" to "<x/>".toByteArray(),
                "trackers/other.exe" to byteArrayOf(9),
                "../evil" to byteArrayOf(9),
            ),
        )
        val c = BackupFormat.read(ByteArrayInputStream(out.toByteArray()))
        assertNotNull(c)
        assertEquals(m, c!!.manifest)
        assertEquals(setOf(BackupFormat.SETTINGS, "comix/manga-list.txt", "covers/abc.img", "comix/history.json", "trackers/myanimelist.xml"), c.parts.keys)
        assertEquals(listOf("abc.img"), c.covers.keys.toList())
        // Only comix's own export counts as the follow list (what its Import takes).
        assertEquals(listOf("manga-list.txt"), c.follows.keys.toList())
        val names = zipNames(out.toByteArray())
        assertEquals(listOf(BackupFormat.MANIFEST, BackupFormat.README), names.take(2))
        assertTrue(String(zipEntry(out.toByteArray(), BackupFormat.README)!!).contains("manga-list.xml"))
    }

    @Test fun notABackup() {
        assertNull(BackupFormat.read(ByteArrayInputStream("hello".toByteArray())))
        // A zip with no manifest, or from a newer format.
        assertNull(BackupFormat.read(ByteArrayInputStream(zip(mapOf("settings.json" to "{}")))))
        val newer = BackupFormat.Manifest(Kind.SPICE, BackupFormat.FORMAT + 1, 1L, "9").toJson()
        assertNull(BackupFormat.read(ByteArrayInputStream(zip(mapOf(BackupFormat.MANIFEST to newer)))))
    }

    private fun zip(entries: Map<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> entries.forEach { (k, v) -> z.putNextEntry(ZipEntry(k)); z.write(v.toByteArray()); z.closeEntry() } }
        return out.toByteArray()
    }

    private fun zipNames(bytes: ByteArray): List<String> {
        val names = ArrayList<String>()
        java.util.zip.ZipInputStream(ByteArrayInputStream(bytes)).use { z -> while (true) names += (z.nextEntry ?: break).name }
        return names
    }

    private fun zipEntry(bytes: ByteArray, name: String): ByteArray? {
        java.util.zip.ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) { val e = z.nextEntry ?: return null; if (e.name == name) return z.readBytes() }
        }
    }
}
