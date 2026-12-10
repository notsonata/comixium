package com.notsonata.comixium.mangabaka

import com.notsonata.comixium.mangabaka.MangaBakaPlan.Local
import com.notsonata.comixium.mangabaka.MangaBakaPlan.Remote
import com.notsonata.comixium.mangabaka.MangaBakaPlan.Write
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MangaBakaPlanTest {
    @Test fun pkceChallengeIsS256() {
        // Computed independently: base64url(sha256(verifier)), no padding.
        assertEquals("iJR3mwkqtCq6-KOfBz5YMASSpWIt-LloPSowjNENk1o", MangaBakaPlan.challenge("dBjftJeZ4CVP-mJ92K9qGXl5lBqF1w1y7XBQs0bm6l7Q"))
        val v = MangaBakaPlan.verifier(ByteArray(32) { it.toByte() })
        assertEquals(43, v.length)
        assertTrue(v.all { it.isLetterOrDigit() || it == '-' || it == '_' })
    }

    @Test fun signInAddressAsRegistered() {
        val u = MangaBakaPlan.authorizeUrl("st", "ch")
        assertTrue(u.startsWith("https://mangabaka.org/auth/oauth2/authorize?response_type=code&client_id=XdjdBhxgrQPzzanWugXmwSzMfDkAuojS&"))
        assertTrue(u.contains("redirect_uri=com.notsonata.comixium%3A%2Foauth%2Fmangabaka"))
        assertTrue(u.contains("scope=openid%20profile%20library.read%20library.write%20offline_access"))
        assertTrue(u.contains("code_challenge=ch&code_challenge_method=S256"))
        assertTrue(MangaBakaPlan.codeRequest("c", "v").contains("code_verifier=v"))
    }

    @Test fun tokensAndProfile() {
        val t = MangaBakaPlan.tokens("""{"access_token":"A","token_type":"Bearer","expires_in":604800,"refresh_token":"R","scope":"openid"}""", 1000)!!
        assertEquals("A", t.access)
        assertEquals("R", t.refresh)
        assertEquals(1000 + 604800_000L, t.expiresAt)
        assertNull(MangaBakaPlan.tokens("""{"error":"invalid_grant","error_description":"invalid code"}""", 0))
        assertEquals("reader", MangaBakaPlan.profileName("""{"status":200,"data":{"id":"x","nickname":null,"preferred_username":"reader"}}"""))
    }

    @Test fun matchingFollowsMerges() {
        assertEquals(1746, MangaBakaPlan.seriesFromSource("""{"status":200,"data":{"series":[{"id":1746,"state":"active","merged_with":null}]}}"""))
        assertEquals(99, MangaBakaPlan.seriesFromSource("""{"status":200,"data":{"series":[{"id":5,"state":"merged","merged_with":99}]}}"""))
        assertNull(MangaBakaPlan.seriesFromSource("""{"status":200,"data":{"series":[]}}"""))
        assertNull(MangaBakaPlan.seriesFromSource("""{"status":404,"message":"Not Found"}"""))
    }

    @Test fun newTitlesAreAddedPrivateAndProgressOnlyGoesUp() {
        val remote = MangaBakaPlan.remote("""{"status":200,"data":[
            {"series_id":1,"state":"reading","progress_chapter":50},
            {"series_id":2,"state":"plan_to_read","progress_chapter":null},
            {"series_id":3,"state":"completed","progress_chapter":200}]}""")
        val writes = MangaBakaPlan.plan(listOf(
            Local(1, "reading", 60), // read further here
            Local(2, "reading", 3), // started
            Local(3, "reading", 120), // MangaBaka is ahead: left alone
            Local(4, "reading", 10, "2026-12-01"), // new
            Local(5, "plan_to_read", 0), // new, saved only
        ), remote, private = true)
        assertEquals(listOf(
            Write(1, null, 60),
            Write(2, "reading", 3),
            Write(4, "reading", 10, true, "2026-12-01"),
            Write(5, "plan_to_read", null, true, null),
        ), writes)
        val body = JSONArray(MangaBakaPlan.batchBody(writes))
        // An update only names what changes; a new entry is private.
        assertEquals(setOf("series_id", "progress_chapter"), body.getJSONObject(0).keys().asSequence().toSet())
        assertEquals(true, body.getJSONObject(2).getBoolean("is_private"))
    }

    @Test fun theSpiceListIsFoundOrMadeAndNewEntriesGoOnIt() {
        val lists = """{"status":200,"pagination":{"count":2},"data":[{"id":7,"name":"Favourites","is_private":false},{"id":12,"name":" comixium: spice ","is_private":true}]}"""
        assertEquals(12, MangaBakaPlan.listId(lists))
        assertNull(MangaBakaPlan.listId("""{"status":200,"data":[{"id":7,"name":"Comixium"}]}"""))
        assertEquals(31, MangaBakaPlan.createdListId("""{"status":200,"data":{"id":31,"name":"Comixium: Spice","is_private":true}}"""))
        val made = org.json.JSONObject(MangaBakaPlan.newListBody(true))
        assertEquals("Comixium: Spice", made.getString("name"))
        assertEquals(true, made.getBoolean("is_private"))
        // Only new entries name the list: on an existing one, `lists` would replace its lists.
        val body = JSONArray(MangaBakaPlan.batchBody(listOf(Write(1, null, 60), Write(4, "reading", 10, true)), list = 12))
        assertEquals(false, body.getJSONObject(0).has("lists"))
        assertEquals(12, body.getJSONObject(1).getJSONArray("lists").getInt(0))
    }

    @Test fun onlyTitlesChangedSinceLastTimeAreLookedAt() {
        val a = Local(1, "reading", 5)
        val b = Local(2, "reading", 7)
        assertEquals(listOf(b), MangaBakaPlan.changed(listOf(a, b), mapOf(1 to MangaBakaPlan.stamp(a), 2 to "reading|6")))
    }
}
