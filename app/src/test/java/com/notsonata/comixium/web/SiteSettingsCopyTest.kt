package com.notsonata.comixium.web

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SiteSettingsCopyTest {
    private lateinit var copy: SiteSettingsCopy
    private val settings = """{"state":{"contentRatings":["safe","erotica"],"theme":"main"},"version":4}"""

    @Before fun setUp() {
        val prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("site-copy-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        copy = SiteSettingsCopy(prefs)
    }

    @Test fun nothingKeptYet() {
        assertEquals("null", copy.forPage(spice = false))
        assertEquals("null", copy.forPage(spice = true))
    }

    @Test fun aChangeIsHandedBackPerMode() {
        val marks = JSONObject().put("comixium.spiceRatings", "[\"erotica\"]").put("other", "x").put("comixium.spiceTheme", JSONObject.NULL)
        assertTrue(copy.save(spice = true, settings, 200, marks))
        val back = JSONObject(copy.forPage(spice = true))
        assertEquals(settings, back.getString("value"))
        assertEquals(200, back.getLong("rev"))
        // Only spice mode's own notes are kept, and only as text.
        assertEquals(setOf("comixium.spiceRatings"), back.getJSONObject("marks").keys().asSequence().toSet())
        assertEquals("null", copy.forPage(spice = false))
    }

    @Test fun onlyNewerChangesReplaceTheCopy() {
        assertTrue(copy.save(spice = false, settings, 200, null))
        assertFalse(copy.save(spice = false, settings.replace("safe", "suggestive"), 150, null))
        assertFalse(copy.save(spice = false, settings.replace("safe", "suggestive"), 200, null))
        assertTrue(copy.save(spice = false, settings.replace("safe", "suggestive"), 201, null))
        assertTrue(JSONObject(copy.forPage(spice = false)).getString("value").contains("suggestive"))
    }

    @Test fun onlyTheSitesSettingsAreKept() {
        assertFalse(copy.save(spice = false, "not json", 1, null))
        assertFalse(copy.save(spice = false, """{"version":4}""", 1, null))
        assertFalse(copy.save(spice = false, """{"state":{}}""", 1, null))
        assertFalse(copy.save(spice = false, settings, 0, null))
        assertFalse(copy.save(spice = false, """{"state":{"x":"${"a".repeat(300_000)}"}}""", 1, null))
        assertEquals("null", copy.forPage(spice = false))
    }

    @Test fun clearingSpiceDataDropsOnlyItsCopy() {
        copy.save(spice = false, settings, 5, null)
        copy.save(spice = true, settings, 5, null)
        copy.clear(spice = true)
        assertEquals("null", copy.forPage(spice = true))
        assertTrue(copy.forPage(spice = false) != "null")
    }
}
