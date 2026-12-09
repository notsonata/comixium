package com.notsonata.comixium.web

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteDownTest {
    private val page = "https://comix.ws/title/9nej6-x/11578620-chapter-185"
    private val state = "https://comix.ws/api/v1/user/chapters/11578620/state"
    private val data = "https://comix.ws/api/v1/chapters/11578620"
    private val comments = "https://comix.ws/api/v1/threads/lookup?page_url=https%3A%2F%2Fcomix.ws%2Ftitle%2F9nej6-x%2F11578620-chapter-185"
    private val anilist = "https://comix.ws/api/v1/user/anilist/status"
    private val none = emptyMap<String, String>()

    @Test fun cloudflareCantReachTheSiteFromAnything() {
        for (code in listOf(520, 521, 522, 523, 524, 525, 526, 530)) {
            assertTrue(SiteDown.says(anilist, code, none, mainFrame = false))
            assertTrue(SiteDown.says(page, code, none, mainFrame = true))
        }
    }

    @Test fun gatewayErrorsAndMaintenanceOnlyFromThePageOrTheChapter() {
        for (code in listOf(502, 503, 504)) {
            assertTrue(SiteDown.says(page, code, none, mainFrame = true))
            assertTrue(SiteDown.says(state, code, none, mainFrame = false))
            assertTrue(SiteDown.says(data, code, none, mainFrame = false))
            assertTrue(SiteDown.says(comments, code, none, mainFrame = false))
            assertFalse(SiteDown.says(anilist, code, none, mainFrame = false))
            // Once the site is known to be down, any of its answers keeps it so.
            assertTrue(SiteDown.says(anilist, code, none, mainFrame = false, knownDown = true))
        }
    }

    @Test fun notDown() {
        // Cloudflare checking the browser.
        assertFalse(SiteDown.says(page, 503, mapOf("Cf-Mitigated" to "challenge"), mainFrame = true))
        assertFalse(SiteDown.says(page, 403, none, mainFrame = true))
        // One failing request.
        for (code in listOf(400, 401, 404, 429, 500)) assertFalse(SiteDown.says(state, code, none, mainFrame = false, knownDown = true))
        // Another site, or a site file that isn't the API.
        assertFalse(SiteDown.says("https://example.com/", 522, none, mainFrame = true))
        assertFalse(SiteDown.says("https://comix.ws/assets/app.js", 503, none, mainFrame = false, knownDown = true))
    }
}
