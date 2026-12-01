package com.notsonata.comixium.update

import com.notsonata.comixium.update.Releases.Installed
import com.notsonata.comixium.update.Releases.Release
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReleasesTest {
    private fun rel(v: String, pre: Boolean = false, commit: String = "c$v", at: Long = 1000) =
        Release(v, pre, "https://github.com/notsonata/comixium/releases/download/v$v/comixium-$v.apk", 1, "", commit, at, "")

    private val list = listOf(rel("1.10.0", pre = true, commit = "aaaa1111", at = 5000), rel("1.9.0", commit = "bbbb2222", at = 3000), rel("1.8.0"))

    @Test fun aNewerReleaseIsOffered() {
        assertEquals("1.9.0", Releases.pick(list, Installed("1.8.0", "x", 0), includePre = false)?.version)
    }

    @Test fun preReleasesOnlyWithTheSetting() {
        assertEquals("1.10.0", Releases.pick(list, Installed("1.8.0", "x", 0), includePre = true)?.version)
        assertNull(Releases.pick(list, Installed("1.9.0", "bbbb2222", 2000), includePre = false))
        // Running a pre-release (or a test build that was never released) doesn't let them in.
        assertNull(Releases.pick(list + rel("1.9.1", pre = true), Installed("1.9.1", "c1.9.1", 900), includePre = false))
        assertNull(Releases.pick(list, Installed("1.9.5", "zzz", 0), includePre = false))
        assertEquals("1.10.0", Releases.pick(list + rel("1.9.1", pre = true), Installed("1.9.1", "c1.9.1", 900), includePre = true)?.version)
        // A newer tested version is offered with the setting off, also from a pre-release.
        assertEquals("1.11.0", Releases.pick(list + rel("1.11.0", at = 9000), Installed("1.10.0", "aaaa1111", 4000), includePre = false)?.version)
    }

    @Test fun aRebuildOfTheSameVersionIsOfferedWhenItsNewer() {
        // 1.10.0 rebuilt on a later commit (fixes go into the untested version), with Pre-releases on.
        assertEquals("1.10.0", Releases.pick(list, Installed("1.10.0", "older00", 4000), includePre = true)?.version)
        // Not with it off, even when the rebuild is a tested release (a promotion rebuild has the same code).
        assertNull(Releases.pick(list, Installed("1.10.0", "older00", 4000), includePre = false))
        assertNull(Releases.pick(listOf(rel("1.9.0", commit = "promoted", at = 5000)), Installed("1.9.0", "older00", 4000), includePre = false))
        // The same build, or a local build made after the release, isn't.
        assertNull(Releases.pick(list, Installed("1.10.0", "aaaa1111", 4000), includePre = true))
        assertNull(Releases.pick(list, Installed("1.10.0", "aaaa111", 4000), includePre = true))
        assertNull(Releases.pick(list, Installed("1.10.0", "newer00", 6000), includePre = true))
    }

    @Test fun parsesGitHubsAnswer() {
        val json = """[{"tag_name":"v1.9.0","prerelease":false,"draft":false,"target_commitish":"5ebbc87971a6",
            "html_url":"https://github.com/notsonata/comixium/releases/tag/v1.9.0",
            "body":"Reader:\n\n- One\n- Two\n\n---\n- Install `comixium-1.9.0.apk`",
            "assets":[{"name":"comixium-1.9.0.apk","size":2683882,"updated_at":"2026-12-01T11:29:20Z",
            "browser_download_url":"https://github.com/notsonata/comixium/releases/download/v1.9.0/comixium-1.9.0.apk"}]},
            {"tag_name":"v2.0.0","draft":true,"assets":[]},
            {"tag_name":"latest","assets":[]}]"""
        val r = Releases.parse(json)
        assertEquals(1, r.size)
        assertEquals("1.9.0", r[0].version)
        assertEquals("Reader:\n\n- One\n- Two", r[0].notes)
        assertEquals(1796124560L, r[0].builtAt)
        assertEquals(2683882L, r[0].apkBytes)
    }

    @Test fun onlyGitHubDownloadsAreTrusted() {
        val json = """[{"tag_name":"v9.0.0","assets":[{"name":"x.apk","browser_download_url":"https://example.com/x.apk"}]}]"""
        assertEquals(0, Releases.parse(json).size)
    }

    @Test fun aFoundUpdateSurvivesARestartButNotItsInstall() {
        val r = rel("1.10.0", pre = true, commit = "aaaa1111", at = 5000)
        val back = Releases.decode(Releases.encode(r))
        assertEquals(r, back)
        assertNull(Releases.pick(listOf(back!!), Installed("1.10.0", "aaaa1111", 4000), includePre = true))
        // A pre-release kept from before isn't offered once Pre-releases is off.
        assertNull(Releases.pick(listOf(back), Installed("1.9.0", "bbbb2222", 2000), includePre = false))
        assertNull(Releases.decode("{\"version\":\"1.0.0\",\"apk\":\"https://example.com/x.apk\"}"))
    }

    @Test fun betasComeBeforeTheirRelease() {
        val v = { x: String -> Releases.versionOf(x)!! }
        assert(v("1.10.0-beta.1") < v("1.10.0-beta.2"))
        assert(v("1.10.0-beta.2") < v("1.10.0"))
        assert(v("1.9.0") < v("1.10.0-beta.1"))
        assert(v("1.10.0-beta.9") < v("1.10.0-beta.10"))
        assertEquals(v("1.10.0-beta.1"), v("1.10.0-beta.1-debug"))
        assertNull(Releases.versionOf("1.10.0.beta.1"))
        assertNull(Releases.versionOf("latest"))
    }

    @Test fun aNewerBetaWithPreReleasesOnAndTheReleaseEitherWay() {
        val beta2 = rel("1.10.0-beta.2", pre = true, at = 6000)
        val installed = Installed("1.10.0-beta.1", "b1", 5000)
        assertEquals("1.10.0-beta.2", Releases.pick(listOf(rel("1.9.0"), beta2), installed, includePre = true)?.version)
        assertNull(Releases.pick(listOf(rel("1.9.0"), beta2), installed, includePre = false))
        // The release of the version being tested is offered with the setting off too.
        assertEquals("1.10.0", Releases.pick(listOf(rel("1.10.0", at = 7000), beta2), installed, includePre = false)?.version)
        val r = Releases.parse("""[{"tag_name":"v1.10.0-beta.3","prerelease":true,"assets":[{"name":"comixium-1.10.0-beta.3.apk",
            "browser_download_url":"https://github.com/notsonata/comixium/releases/download/v1.10.0-beta.3/comixium-1.10.0-beta.3.apk"}]}]""")
        assertEquals("1.10.0-beta.3", r.single().version)
    }
}
