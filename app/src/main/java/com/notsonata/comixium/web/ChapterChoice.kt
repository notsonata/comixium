package com.notsonata.comixium.web

import kotlin.math.floor

/**
 * "Prefer scanlator": which version Prev and Next open, given every version of the chapters
 * around the current one (the series page's chapter search for the numbers just below, at and
 * above it, with each version's likes).
 *
 * Next is the next chapter number of any group. The preferred group's version wins; when it has
 * none, the most liked version does. Groups that split a chapter in parts (189, 189.2) are read
 * through: their parts aren't chapters of their own, so another group's 189 isn't followed by the
 * second half of a split 189, and a split 189 goes on to its own 189.2. A decimal from a group
 * without the whole number (an extra, 50.5) is a chapter of its own.
 *
 * Pure Kotlin, unit-tested.
 */
object ChapterChoice {
    /** One version, as listed on the series page. */
    data class Row(val path: String, val number: String, val group: String, val likes: Int)

    /** Where Prev or Next goes; [how] is "preferred", "liked" (most liked) or "part" (the next part of a split chapter). */
    data class Pick(val path: String, val number: String, val group: String, val how: String)

    data class Picks(val prev: Pick?, val next: Pick?, val current: String, val groups: List<String>)

    /** The numbers to search for a chapter numbered [number]: its own, the next and the previous whole number. */
    fun searches(number: String): List<String> {
        val n = number.toDoubleOrNull() ?: return emptyList()
        val b = floor(n).toLong()
        return listOfNotNull(b.toString(), (b + 1).toString(), (b - 1).takeIf { it >= 0 }?.toString())
    }

    fun pick(rows: List<Row>, currentPath: String, preferred: String): Picks {
        val all = rows.filter { it.number.toDoubleOrNull() != null }.distinctBy { it.path }
        val currentId = idOf(currentPath)
        val cur = all.firstOrNull { idOf(it.path) == currentId }
        val c = cur?.number?.toDoubleOrNull() ?: numberOf(currentPath) ?: return Picks(null, null, "", groupsOf(all))
        val x = cur?.group.orEmpty()

        fun num(r: Row) = r.number.toDouble()
        fun hasWhole(group: String, band: Double) = all.any { same(it.group, group) && num(it) == band }
        fun isPart(r: Row): Boolean {
            val b = floor(num(r))
            return num(r) != b && hasWhole(r.group, b)
        }
        val band = floor(c)
        val curIsPart = cur != null && c != band && hasWhole(x, band)
        // Chapters of their own: whole numbers, and decimals from groups without the whole number.
        // Only the numbers searched count (a gap past them could hide a chapter): beyond, the site decides.
        val slots = all.filter { !isPart(it) }

        fun best(versions: List<Row>): Pick? {
            if (versions.isEmpty()) return null
            val mine = versions.filter { preferred.isNotBlank() && same(it.group, preferred) }
            val (r, how) = if (mine.isNotEmpty()) mine.maxBy { it.likes } to "preferred" else versions.maxBy { it.likes } to "liked"
            return Pick(r.path, r.number, r.group, how)
        }
        fun part(r: Row) = Pick(r.path, r.number, r.group, "part")

        // The current group's split chapter goes on to its next part, and back to its previous one.
        val ownParts = if (cur != null && hasWhole(x, band)) all.filter { same(it.group, x) && floor(num(it)) == band } else emptyList()
        val next = ownParts.filter { num(it) > c && isPart(it) }.minByOrNull(::num)?.let(::part)
            ?: slots.map(::num).filter { it > c && floor(it) <= band + 1 }.minOrNull()?.let { n -> best(slots.filter { num(it) == n }) }
        val prev = (if (curIsPart) ownParts.filter { num(it) < c }.maxByOrNull(::num)?.let(::part) else null)
            ?: slots.map(::num).filter { it < c && floor(it) >= band - 1 }.maxOrNull()?.let { n -> best(slots.filter { num(it) == n }) }
        return Picks(prev, next, x, groupsOf(all, first = x))
    }

    /** Groups found, the current one first, then by likes. */
    private fun groupsOf(rows: List<Row>, first: String = ""): List<String> {
        val likes = linkedMapOf<String, Int>()
        rows.filter { it.group.isNotBlank() }.forEach { likes[it.group] = (likes[it.group] ?: 0) + it.likes }
        return likes.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { same(it.key, first) }.thenByDescending { it.value })
            .map { it.key }
    }

    private fun same(a: String, b: String) = a.trim().equals(b.trim(), ignoreCase = true)

    private val CHAPTER = Regex("/(\\d+)-chapter-([^/?#]+)")
    private fun idOf(path: String) = CHAPTER.find(path)?.groupValues?.get(1)
    private fun numberOf(path: String) = CHAPTER.find(path)?.groupValues?.get(2)?.toDoubleOrNull()
}
