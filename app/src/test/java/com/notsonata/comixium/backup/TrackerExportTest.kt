package com.notsonata.comixium.backup

import com.notsonata.comixium.backup.TrackerExport.Ids
import com.notsonata.comixium.spice.SpiceData
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackerExportTest {
    private val base = "https://comix.ws"

    @Test fun idsFromComixLinks() {
        // As a comix series page lists them.
        val links = JSONObject()
            .put("al", "https://anilist.co/manga/132144").put("mal", "https://myanimelist.net/manga/146878")
            .put("mu", "https://www.mangaupdates.com/series/cmx86o6").put("md", "https://mangadex.org/title/f0f62b75-5989-4f32-9b59-ab56abe35fc1")
            .put("mb", "https://mangabaka.org/1746")
        assertEquals(Ids("132144", "146878", "cmx86o6", "f0f62b75-5989-4f32-9b59-ab56abe35fc1", "1746"), Ids.fromLinks(links))
        assertEquals("1746", Ids.fromLinks(JSONObject().put("mb", "https://mangabaka.org/manhwa/1746/Return")).mangabaka)
        assertTrue(Ids.fromLinks(null).isEmpty)
        // Round trip, and nothing odd gets in.
        assertEquals(Ids.fromLinks(links), Ids.fromJson(Ids.fromLinks(links).toJson()))
        assertEquals("12", Ids.fromJson(JSONObject().put("mal", "12\"><x")).mal)
    }

    @Test fun progressCountsTheLastChapterFinished() {
        fun read(ch: String, page: Int, pages: Int) = SpiceData.Read("9nej6-x", "X", "", "/title/9nej6-x/1-chapter-$ch", "Ch.$ch", page, pages, 1)
        assertEquals(185, TrackerExport.progressOf(read("185", 40, 40)))
        assertEquals(184, TrackerExport.progressOf(read("185", 3, 40)))
        // Page count unknown: counted as read.
        assertEquals(185, TrackerExport.progressOf(read("185", 1, 0)))
        assertEquals(12, TrackerExport.progressOf(read("12-5", 20, 20)))
        assertEquals(0, TrackerExport.progressOf(read("1", 1, 30)))
    }

    private fun data(): SpiceData {
        val d = SpiceData()
            .save(SpiceData.Saved("abcde-plan", "Planned", "", 100))
            .record(SpiceData.Read("9nej6-blade", "Blade, \"the\" one", "", "/title/9nej6-blade/11-chapter-185", "Ch.185", 40, 40, 300))
            .save(SpiceData.Saved("9nej6-blade", "Blade", "", 200))
        return d.markRead("9nej6-blade", "11").markRead("9nej6-blade", "10")
    }

    @Test fun spiceLibraryHasEveryTitleWithStatusProgressAndIds() {
        val e = TrackerExport.spiceEntries(data(), base) { k -> if (k == "9nej6") Ids(mal = "146878", mangabaka = "1746") else Ids() }
        assertEquals(listOf("9nej6", "abcde"), e.map { it.url.substringAfter("/title/").substringBefore('-') })
        val blade = e[0]
        assertEquals("Reading", blade.status)
        assertEquals(185, blade.progress)
        assertEquals(2, blade.chaptersFinished)
        assertEquals("$base/title/9nej6-blade/11-chapter-185", blade.lastChapterUrl)
        assertEquals("Plan to Read", e[1].status)
        assertEquals(0, e[1].progress)

        val csv = TrackerExport.libraryCsv(e)
        assertTrue(csv.startsWith("title,url,status,chapters_read,"))
        assertTrue(csv.contains("\"Blade, \"\"the\"\" one\""))
        assertTrue(csv.contains(",146878,,,1746\r\n"))
        val json = JSONArray(TrackerExport.libraryJson(e))
        assertEquals("1746", json.getJSONObject(0).getJSONObject("ids").getString("mangabaka"))
    }

    @Test fun malXmlHasOnlyTitlesItCanMatch() {
        val e = TrackerExport.spiceEntries(data(), base) { k -> if (k == "9nej6") Ids(mal = "146878") else Ids() }
        val xml = TrackerExport.malXml(e)
        assertTrue(xml.contains("<manga_mangadb_id>146878</manga_mangadb_id>"))
        assertTrue(xml.contains("<my_read_chapters>185</my_read_chapters>"))
        assertTrue(xml.contains("<my_status>Reading</my_status>"))
        assertTrue(xml.contains("<user_total_manga>1</user_total_manga>"))
        assertFalse(xml.contains("Planned"))
        // A title can't end the CDATA early.
        assertTrue(TrackerExport.malXml(listOf(e[0].copy(title = "a]]>b"))).contains("<![CDATA[a]]]]><![CDATA[>b]]>"))
    }

    @Test fun historyListsEveryTitleRead() {
        val csv = TrackerExport.historyCsv(data(), base)
        assertEquals(2, csv.trim().lines().size)
        assertTrue(csv.contains("Ch.185"))
        assertEquals(JSONArray(listOf("10", "11")).toString(), JSONArray(TrackerExport.historyJson(data(), base)).getJSONObject(0).getJSONArray("chapters_finished").toString())
    }

    @Test fun idsFromASeriesPage() {
        // The shape of a comix series page's data: the series under queries, recommendations beside it.
        val data = JSONObject().put("page", "manga").put("queries", JSONObject()
            .put("[\"manga\",\"detail\",\"9nej6\"]", JSONObject().put("hid", "9nej6").put("title", "Blade")
                .put("links", JSONObject().put("mal", "https://myanimelist.net/manga/146878").put("mb", "https://mangabaka.org/1746")))
            .put("[\"manga\",\"recommended\"]", JSONObject().put("items", JSONArray().put(JSONObject().put("hid", "8wgym").put("links", JSONArray())))))
        val html = "<html><script id=\"initial-data\" type=\"application/json\">$data</script></html>"
        assertEquals(Ids(mal = "146878", mangabaka = "1746"), TrackerExport.idsInPage(html, "9nej6"))
        // Listed without any links: known to have none.
        assertEquals(Ids(), TrackerExport.idsInPage(html, "8wgym"))
        // Not on this page, or not a series page at all (Cloudflare's check).
        assertEquals(null, TrackerExport.idsInPage(html, "zzzzz"))
        assertEquals(null, TrackerExport.idsInPage("<html>Just a moment...</html>", "9nej6"))
    }

    @Test fun anyListOfObjectsFlattensToATable() {
        val items = JSONArray()
            .put(JSONObject().put("id", 1).put("manga", JSONObject().put("hid", "9nej6").put("title", "A")).put("tags", JSONArray(listOf("x", "y"))))
            .put(JSONObject().put("id", 2).put("readAt", "2026-01-01").put("manga", JSONObject().put("title", "=cmd")))
        val csv = TrackerExport.flatten(items).trim().lines()
        // (Key order depends on the JSON library; Android keeps it.)
        val header = csv[0].split(',')
        assertEquals(setOf("id", "manga.hid", "manga.title", "tags", "readAt"), header.toSet())
        fun row(i: Int) = header.zip(csv[i].split(',')).toMap()
        assertEquals(mapOf("id" to "1", "manga.hid" to "9nej6", "manga.title" to "A", "tags" to "x; y", "readAt" to ""), row(1))
        // Formulas don't run in a spreadsheet.
        assertEquals(mapOf("id" to "2", "manga.hid" to "", "manga.title" to "'=cmd", "tags" to "", "readAt" to "2026-01-01"), row(2))
    }
}
