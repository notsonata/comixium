package com.notsonata.comixium.update

import org.json.JSONArray
import java.time.Instant

/**
 * Comixium's GitHub releases, and which one (if any) to offer as an update. Pure Kotlin, unit-tested.
 * Versions are "1.10.0", or "1.10.0-beta.2" for builds being tested (pre-releases).
 *
 * A version that hasn't been tested on a phone goes out as a pre-release, and fixes to it rebuild
 * the same version on a newer commit. So a build is newer if its version is higher, or if it's the
 * same version built from another commit after this one was made.
 */
object Releases {
    data class Release(
        val version: String,
        val prerelease: Boolean,
        val apkUrl: String,
        val apkBytes: Long,
        /** The changelog part of the release notes. */
        val notes: String,
        val commit: String,
        /** When the APK was uploaded (epoch seconds). */
        val builtAt: Long,
        val page: String,
    )

    /** The build that's running. */
    data class Installed(val version: String, val commit: String, val commitTime: Long)

    fun parse(json: String): List<Release> = runCatching {
        val arr = JSONArray(json)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            if (o.optBoolean("draft")) return@mapNotNull null
            val version = o.optString("tag_name").removePrefix("v")
            if (versionOf(version) == null) return@mapNotNull null
            val assets = o.optJSONArray("assets")
            val apk = (0 until (assets?.length() ?: 0)).mapNotNull { assets?.optJSONObject(it) }
                .firstOrNull { it.optString("name").endsWith(".apk") } ?: return@mapNotNull null
            val url = apk.optString("browser_download_url")
            if (!url.startsWith("https://github.com/")) return@mapNotNull null
            Release(
                version = version,
                prerelease = o.optBoolean("prerelease"),
                apkUrl = url,
                apkBytes = apk.optLong("size"),
                notes = o.optString("body").substringBefore("\n---").trim(),
                commit = o.optString("target_commitish"),
                builtAt = epoch(apk.optString("updated_at")),
                page = o.optString("html_url"),
            )
        }
    }.getOrDefault(emptyList())

    /**
     * The update to offer, or null. Only [includePre] (the Pre-releases setting) lets pre-releases
     * in, and new builds of the installed version (fixes to a test version) too: with it off, only
     * a higher, tested version is offered, whatever build is running.
     */
    fun pick(releases: List<Release>, installed: Installed, includePre: Boolean): Release? {
        val best = releases.filter { includePre || !it.prerelease }
            .maxWithOrNull(compareBy<Release> { versionOf(it.version)!! }.thenBy { it.builtAt }) ?: return null
        val order = versionOf(best.version)!!.compareTo(versionOf(installed.version) ?: return null)
        return when {
            order > 0 -> best
            order == 0 && includePre && best.commit.isNotBlank() && installed.commit.isNotBlank() &&
                !best.commit.startsWith(installed.commit) && best.builtAt > installed.commitTime -> best
            else -> null
        }
    }

    /** One release as JSON, to keep the update found between launches. */
    fun encode(r: Release): String = org.json.JSONObject()
        .put("version", r.version).put("prerelease", r.prerelease).put("apk", r.apkUrl).put("bytes", r.apkBytes)
        .put("notes", r.notes).put("commit", r.commit).put("builtAt", r.builtAt).put("page", r.page).toString()

    fun decode(json: String?): Release? = runCatching {
        val o = org.json.JSONObject(json ?: return null)
        Release(
            o.getString("version"), o.optBoolean("prerelease"), o.getString("apk"), o.optLong("bytes"),
            o.optString("notes"), o.optString("commit"), o.optLong("builtAt"), o.optString("page"),
        ).takeIf { versionOf(it.version) != null && it.apkUrl.startsWith("https://github.com/") }
    }.getOrNull()

    /** "1.10.0-beta.2": numbers, then the beta number (null for a release, which comes after its betas). */
    data class Version(val parts: List<Int>, val beta: Int?) : Comparable<Version> {
        override fun compareTo(other: Version): Int {
            for (i in 0 until maxOf(parts.size, other.parts.size)) {
                val d = (parts.getOrNull(i) ?: 0) - (other.parts.getOrNull(i) ?: 0)
                if (d != 0) return d
            }
            return (beta ?: Int.MAX_VALUE).compareTo(other.beta ?: Int.MAX_VALUE)
        }
    }

    private val VERSION = Regex("^(\\d+(?:\\.\\d+){1,3})(?:-beta\\.(\\d+))?$")

    /** The version in a release tag or versionName (a debug build's "-debug" ignored), or null. */
    fun versionOf(v: String): Version? {
        val m = VERSION.matchEntire(v.removeSuffix("-debug")) ?: return null
        return Version(m.groupValues[1].split('.').map { it.toInt() }, m.groupValues[2].toIntOrNull())
    }

    private fun epoch(iso: String): Long = runCatching { Instant.parse(iso).epochSecond }.getOrDefault(0L)
}
