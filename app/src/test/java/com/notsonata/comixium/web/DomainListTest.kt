package com.notsonata.comixium.web

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DomainListTest {
    // The shape of mycomix.info (December 2026): the domains, then the hub itself.
    private val page = """
        <section class="hero" aria-labelledby="hero-title"><h1 class="hero__title" id="hero-title">Every official domain</h1>
          <p>Old links to comix.to still work for now.</p></section>
        <section aria-labelledby="domains-title">
          <h2 class="section__title" id="domains-title">Domains</h2>
          <ul class="domain-grid" style="--columns: 3">
            <li class="tile"><div class="tile__body">
              <a class="name stretched" href="https://comix.li" rel="noopener">comix<span>.li</span></a>
              <button type="button" class="copy" data-copy="https://comix.li" aria-label="Copy comix.li"></button>
            </div></li>
            <li class="tile"><div class="tile__body">
              <a class="name stretched" href="https://comix.st" rel="noopener">comix<span>.st</span></a>
              <button type="button" class="copy" data-copy="https://comix.st" aria-label="Copy comix.st"></button>
            </div></li>
            <li class="tile"><div class="tile__body">
              <a class="name stretched" href="https://comix.ws" rel="noopener">comix<span>.ws</span></a>
              <button type="button" class="copy" data-copy="https://comix.ws" aria-label="Copy comix.ws"></button>
            </div></li>
          </ul>
          <p class="note">All domains share the same account, library and reading history.</p>
        </section>
        <section aria-labelledby="hub-domains-title">
          <h2 class="section__title" id="hub-domains-title">Hub domains</h2>
          <ul class="domain-grid" style="--columns: 1">
            <li class="tile"><a class="name stretched" href="https://mycomix.info/">mycomix<span>.info</span></a>
              <button type="button" class="copy" data-copy="https://mycomix.info/"></button></li>
          </ul>
        </section>
        <section aria-labelledby="community-title"><a href="https://discord.gg/x">Discord</a></section>
    """.trimIndent()

    @After fun reset() = Site.learn(Site.BUILT_IN, Site.RETIRED)

    @Test fun readsTheListInItsOrder() {
        assertEquals(listOf("comix.li", "comix.st", "comix.ws"), DomainList.parse(page))
    }

    @Test fun withoutTheSectionOnlyCopyButtonsCount() {
        val changed = page.replace("id=\"domains-title\"", "id=\"main-list\"")
        // The hero's mention of comix.to is ignored; the hub is not a comix domain.
        assertEquals(listOf("comix.li", "comix.st", "comix.ws"), DomainList.parse(changed))
    }

    @Test fun somethingElseGivesNothing() {
        assertEquals(emptyList<String>(), DomainList.parse("<html><body>Maintenance</body></html>"))
        assertEquals(emptyList<String>(), DomainList.parse(""))
        val many = (1..20).joinToString("") { "<button data-copy=\"https://comix$it.to\"></button>" }
        assertEquals(emptyList<String>(), DomainList.parse(many))
    }

    @Test fun plausibleDomains() {
        assertTrue(DomainList.plausible("comix.li"))
        assertTrue(DomainList.plausible("comix2.to"))
        assertFalse(DomainList.plausible("mycomix.info"))
        assertFalse(DomainList.plausible("evil.com"))
        assertFalse(DomainList.plausible("comix"))
        assertFalse(DomainList.plausible("comix.li/path"))
        assertFalse(DomainList.plausible("COMIX.LI"))
    }

    @Test fun pickKeepsTheChoiceWhileListed() {
        val active = listOf("comix.li", "comix.st", "comix.ws")
        assertEquals("comix.st", DomainList.pick("comix.st", active))
        // comix.to was left: back to where the app always started.
        assertEquals("comix.ws", DomainList.pick("comix.to", active))
        assertEquals("comix.ws", DomainList.pick(null, active))
        // comix.ws gone too: comix's first.
        assertEquals("comix.li", DomainList.pick("comix.ws", listOf("comix.li", "comix.st")))
    }

    @Test fun nextGoesRoundTheList() {
        val active = listOf("comix.li", "comix.st", "comix.ws")
        assertEquals("comix.li", DomainList.next("comix.ws", active, emptySet()))
        assertEquals("comix.ws", DomainList.next("comix.st", active, emptySet()))
        assertEquals("comix.st", DomainList.next("comix.ws", active, setOf("comix.ws", "comix.li")))
        assertNull(DomainList.next("comix.ws", active, setOf("comix.li", "comix.st", "comix.ws")))
        assertEquals("comix.li", DomainList.next("comix.to", active, emptySet()))
    }

    @Test fun learnedDomainsAreTheSite() {
        assertFalse(Site.isSiteUrl("https://comix.xyz/title/a"))
        Site.learn(listOf("comix.xyz", "comix.ws"), Site.RETIRED)
        assertTrue(Site.isSiteUrl("https://comix.xyz/title/a"))
        assertEquals("comix.xyz", Site.domainOf("www.comix.xyz"))
        assertTrue("https://*.comix.xyz" in Site.originRules)
        // Built-in and left domains stay recognised (old links, the data kept there).
        assertTrue(Site.isSiteUrl("https://comix.li/"))
        assertTrue(Site.isSiteUrl("https://comix.to/"))
        assertEquals(listOf("comix.xyz", "comix.ws"), Site.active)
        // An empty list is no list.
        Site.learn(emptyList(), emptyList())
        assertEquals(listOf("comix.xyz", "comix.ws"), Site.active)
    }

    @Test fun movePage() {
        assertTrue(Site.isMovePage("https://comix.to/user/domain-move"))
        assertTrue(Site.isMovePage("https://comix.to/user/domain-move/"))
        assertFalse(Site.isMovePage("https://comix.to/user?tab=backup"))
        assertFalse(Site.isMovePage("https://evil.com/user/domain-move"))
    }

    @Test fun siteCookiesLeaveCloudflareBehind() {
        assertEquals(
            listOf("comix_session=abc", "XSRF-TOKEN=x%3D"),
            SiteDataMover.siteCookies("cf_clearance=1; comix_session=abc; __cf_bm=2; _cfuvid=3; XSRF-TOKEN=x%3D; junk"),
        )
        assertEquals(emptyList<String>(), SiteDataMover.siteCookies(null))
        assertEquals(emptyList<String>(), SiteDataMover.siteCookies("cf_clearance=1"))
    }
}
