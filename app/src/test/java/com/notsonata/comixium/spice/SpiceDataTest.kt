package com.notsonata.comixium.spice

import com.notsonata.comixium.spice.SpiceData.Read
import com.notsonata.comixium.spice.SpiceData.Saved
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SpiceDataTest {
    @get:Rule val tmp = TemporaryFolder()

    private val slug = "9nej6-return-of-the-blossoming-blade"
    private fun read(ch: Int, page: Int, at: Long, s: String = slug) =
        Read(s, "Blade", "https://static.comix.to/c.webp", "/title/$s/${1000 + ch}-chapter-$ch", "Ch.$ch", page, 40, at)

    @Test fun savingIsPerSeriesAndSurvivesARenamedSlug() {
        var d = SpiceData().save(Saved(slug, "Blade", "", 1))
        assertTrue(d.isSaved("9nej6-renamed"))
        d = d.save(Saved("9nej6-renamed", "Blade (new name)", "", 2))
        assertEquals(1, d.library.size)
        assertEquals("Blade (new name)", d.library.single().title)
        assertFalse(d.unsave(slug).isSaved(slug))
    }

    @Test fun historyKeepsTheLatestChapterPerTitleNewestFirst() {
        val d = SpiceData().record(read(1, 10, 1)).record(read(2, 5, 2)).record(read(3, 1, 3, "abcde-other"))
        assertEquals(listOf("abcde", "9nej6"), d.history.map { it.key })
        assertEquals("Ch.2", d.lastRead(slug)!!.label)
        assertEquals("/title/$slug/1002-chapter-2#page=5", d.lastRead(slug)!!.resumePath)
        assertEquals("/title/abcde-other/1003-chapter-3", d.lastRead("abcde-other")!!.resumePath)
    }

    @Test fun aReadWithoutTitleOrCoverKeepsTheOnesKnown() {
        val d = SpiceData().record(read(1, 10, 1)).record(read(2, 3, 2).copy(title = "", cover = ""))
        assertEquals("Blade", d.lastRead(slug)!!.title)
        assertEquals("https://static.comix.to/c.webp", d.lastRead(slug)!!.cover)
    }

    @Test fun readMarksAddUpAndForgetClearsThem() {
        val d = SpiceData().markRead(slug, "1001").markRead(slug, "1002").record(read(2, 40, 2))
        assertEquals(setOf("1001", "1002"), d.readIn("9nej6-x"))
        val f = d.forget(slug)
        assertTrue(f.readIn(slug).isEmpty())
        assertNull(f.lastRead(slug))
    }

    @Test fun exportAndImportMergeTheNewerEntries() {
        val phone = SpiceData().save(Saved(slug, "Blade", "", 5)).record(read(3, 7, 30)).markRead(slug, "1001")
        val backup = SpiceData().save(Saved("abcde-other", "Other", "", 9)).record(read(2, 2, 10)).markRead(slug, "1002")
        val merged = phone.merge(SpiceData.fromJson(backup.toJson())!!)
        assertEquals(listOf("abcde", "9nej6"), merged.library.map { it.key })
        assertEquals("Ch.3", merged.lastRead(slug)!!.label) // newer than the backup's Ch.2
        assertEquals(setOf("1001", "1002"), merged.readIn(slug))
    }

    @Test fun onlySpiceFilesAreRead() {
        assertNull(SpiceData.fromJson("""{"kind":"other"}"""))
        assertNull(SpiceData.fromJson("not json"))
        // Bad entries are skipped, the rest kept.
        val d = SpiceData.fromJson(
            """{"kind":"spice","library":[{"slug":"../etc","title":"x"},{"slug":"abcde-ok","title":"ok","cover":"javascript:x"}],
               "history":[{"slug":"abcde-ok","chapter":"https://evil/x"},{"slug":"abcde-ok","chapter":"/title/abcde-ok/5-chapter-1","page":0}],
               "read":{"abcde":["12","x1"]}}""",
        )!!
        assertEquals(listOf("abcde-ok"), d.library.map { it.slug })
        assertEquals("", d.library.single().cover)
        assertEquals(1, d.history.single().page)
        assertEquals(setOf("12"), d.readIn("abcde-ok"))
    }

    @Test fun theStoreRoundTrips() {
        val store = SpiceStore(tmp.root)
        assertEquals(SpiceData(), store.load())
        val d = SpiceData().save(Saved(slug, "Blade", "https://static.comix.to/c.webp", 1)).record(read(1, 2, 3)).markRead(slug, "1001")
        store.write(d)
        assertEquals(d, SpiceStore(tmp.root).load())
        store.clear()
        assertEquals(SpiceData(), store.load())
    }
}
