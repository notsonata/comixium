package com.notsonata.comixium.update

import org.json.JSONArray
import java.time.Instant

/**
 * Comixium's GitHub releases, and which one (if any) to offer as an update. Pure Kotlin, unit-tested.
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
            if (parts(version) == null) return@mapNotNull null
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
     * The update to offer, or null. Pre-releases count when [includePre] is on, or when this build is
     * one itself (its version is a pre-release, or not released at all: a test build).
     */
    fun pick(releases: List<Release>, installed: Installed, includePre: Boolean): Release? {
        val own = releases.firstOrNull { it.version == installed.version }
        val pre = includePre || own == null || own.prerelease
        val best = releases.filter { pre || !it.prerelease }
            .maxWithOrNull(compareBy<Release, List<Int>>(::compareVersions) { parts(it.version)!! }.thenBy { it.builtAt }) ?: return null
        val order = compareVersions(parts(best.version)!!, parts(installed.version) ?: return null)
        return when {
            order > 0 -> best
            order == 0 && best.commit.isNotBlank() && installed.commit.isNotBlank() &&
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
        ).takeIf { parts(it.version) != null && it.apkUrl.startsWith("https://github.com/") }
    }.getOrNull()

    fun parts(v: String): List<Int>? = v.split('.').map { it.toIntOrNull() ?: return null }.takeIf { it.size in 2..4 }

    private fun compareVersions(a: List<Int>, b: List<Int>): Int {
        for (i in 0 until maxOf(a.size, b.size)) {
            val d = (a.getOrNull(i) ?: 0) - (b.getOrNull(i) ?: 0)
            if (d != 0) return d
        }
        return 0
    }

    private fun epoch(iso: String): Long = runCatching { Instant.parse(iso).epochSecond }.getOrDefault(0L)
}
