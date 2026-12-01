package com.notsonata.comixium.web

import com.notsonata.comixium.web.ChapterChoice.Row
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChapterChoiceTest {
    private val s = "/title/9nej6-return-of-the-blossoming-blade"
    private fun row(id: Int, n: String, g: String, likes: Int) = Row("$s/$id-chapter-$n", n, g, likes)

    // Versions as the series page listed them: Lagoon Scans splits 189 and 190 in two parts.
    private val rows = listOf(
        row(1850848, "186", "KaynScan", 1), row(1686169, "186", "Asura Scans", 172), row(1684474, "186", "Lagoon Scans", 300),
        row(1773693, "185", "QI Scans", 1), row(1578620, "185", "Asura Scans", 120), row(1570758, "185", "Lagoon Scans", 256),
        row(1836211, "189.2", "Lagoon Scans", 130), row(1850884, "189", "KaynScan", 2), row(1843560, "189", "Asura Scans", 99),
        row(1835330, "189", "Lagoon Scans", 136),
        row(1934425, "190.2", "Lagoon Scans", 9), row(1934561, "190", "Vortex Scans", 3), row(1934401, "190", "Lagoon Scans", 33),
    )

    @Test fun nextIsThePreferredGroupsVersion() {
        val p = ChapterChoice.pick(rows, "$s/1578620-chapter-185", "Asura Scans")
        assertEquals("$s/1686169-chapter-186", p.next?.path)
        assertEquals("preferred", p.next?.how)
        assertEquals("Asura Scans", p.current)
    }

    @Test fun withoutThePreferredGroupTheMostLikedVersionWins() {
        val p = ChapterChoice.pick(rows, "$s/1843560-chapter-189", "Asura Scans")
        // Asura has no 190: Lagoon's (33 likes) beats Vortex's (3), and Lagoon's 189.2 is skipped (half of a 189 already read).
        assertEquals("$s/1934401-chapter-190", p.next?.path)
        assertEquals("liked", p.next?.how)
    }

    @Test fun aSplitChapterGoesOnToItsOwnNextPart() {
        val p = ChapterChoice.pick(rows, "$s/1835330-chapter-189", "Asura Scans")
        assertEquals("$s/1836211-chapter-189.2", p.next?.path)
        assertEquals("part", p.next?.how)
        val back = ChapterChoice.pick(rows, "$s/1836211-chapter-189.2", "Asura Scans")
        assertEquals("$s/1835330-chapter-189", back.prev?.path)
        // After the last part, the next number (the preferred group's if it has one).
        assertEquals("$s/1934401-chapter-190", back.next?.path)
    }

    @Test fun prevPrefersTheGroupToo() {
        val p = ChapterChoice.pick(rows, "$s/1686169-chapter-186", "Lagoon Scans")
        assertEquals("$s/1570758-chapter-185", p.prev?.path)
        assertEquals("preferred", p.prev?.how)
    }

    @Test fun anExtraFromAGroupWithoutTheWholeNumberIsAChapterOfItsOwn() {
        val extra = rows + row(1999999, "186.5", "QI Scans", 4)
        val p = ChapterChoice.pick(extra, "$s/1686169-chapter-186", "Asura Scans")
        assertEquals("$s/1999999-chapter-186.5", p.next?.path)
        assertEquals("liked", p.next?.how)
    }

    @Test fun aGapOrTheEndLeavesNextToTheSite() {
        assertEquals("part", ChapterChoice.pick(rows, "$s/1934401-chapter-190", "Lagoon Scans").next?.how)
        assertNull(ChapterChoice.pick(rows, "$s/1934425-chapter-190.2", "Lagoon Scans").next)
        assertNull(ChapterChoice.pick(rows, "$s/1686169-chapter-186", "Asura Scans").next)
    }

    @Test fun groupMatchingIgnoresCase() {
        assertEquals("preferred", ChapterChoice.pick(rows, "$s/1578620-chapter-185", " asura scans").next?.how)
    }

    @Test fun groupsListTheCurrentOneFirstThenByLikes() {
        val p = ChapterChoice.pick(rows, "$s/1850884-chapter-189", "")
        assertEquals(listOf("KaynScan", "Lagoon Scans", "Asura Scans", "Vortex Scans", "QI Scans"), p.groups)
    }

    @Test fun searchesCoverTheNumbersAround() {
        assertEquals(listOf("189", "190", "188"), ChapterChoice.searches("189.2"))
        assertEquals(listOf("0", "1"), ChapterChoice.searches("0"))
        assertEquals(emptyList<String>(), ChapterChoice.searches("x"))
    }
}
