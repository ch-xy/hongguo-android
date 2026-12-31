package com.hongguo.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ForkUpdateManifestTest {
    private val repository = "aston314/hongguo-tv-releases"
    private val hash = "aB".repeat(32)

    private fun manifest(vararg changes: Pair<String, Any?>) = com.hongguo.api.util.Json.stringify(linkedMapOf<String, Any?>(
        "schema" to 1,
        "variant" to "standard",
        "package_name" to "rocks.aston.hongguotv",
        "version_code" to 213,
        "version_name" to "0.2.214",
        "min_sdk" to 23,
        "size" to 31_786_680,
        "sha256" to hash,
        "download_url" to "https://github.com/$repository/releases/download/v0.2.214/hongguo-tv-0.2.214.apk",
        "release_notes" to "# 红果短剧 v0.2.214",
        "published_at" to "2026-12-31T01:29:25.143090+00:00",
    ).apply { changes.forEach { (key, value) -> put(key, value) } })

    private fun reject(json: String) {
        try { UpdateManifestCodec.parse(json, repository); fail("Invalid manifest must fail") }
        catch (error: IllegalArgumentException) { assertTrue(error.message.orEmpty().startsWith("UPDATE_")) }
    }

    @Test fun parsesHongguoTvReleaseManifest() {
        val update = UpdateManifestCodec.parse(manifest(), repository)
        assertEquals(213L, update.versionCode)
        assertEquals("0.2.214", update.versionName)
        assertEquals("rocks.aston.hongguotv", update.packageName)
        assertTrue(update.isExternalPackage)
        assertEquals(23, update.minSdk)
        assertEquals(31_786_680L, update.sizeBytes)
        assertEquals(hash.lowercase(), update.sha256)
        assertEquals("# 红果短剧 v0.2.214", update.notes)
        assertTrue(update.apkUrl.endsWith("/v0.2.214/hongguo-tv-0.2.214.apk"))
        assertTrue(update.isNewerThan(71))
    }

    @Test fun legacyManifestStillTargetsThisApplication() {
        val legacy = com.hongguo.api.util.Json.stringify(linkedMapOf<String, Any?>(
            "schemaVersion" to 1, "applicationId" to "com.hongguo.android", "versionCode" to 3,
            "versionName" to "0.3.0", "apkUrl" to "https://github.com/$repository/releases/download/v0.3.0/hongguo.apk",
            "sha256" to hash, "sizeBytes" to 15_000_000, "minSdk" to 26, "notes" to "notes",
            "publishedAt" to "2026-10-23T08:00:00Z",
        ))
        val update = UpdateManifestCodec.parse(legacy, repository)
        assertEquals("com.hongguo.android", update.packageName)
        assertFalse(update.isExternalPackage)
    }

    @Test fun rejectsMalformedForkManifest() {
        reject(manifest("schema" to 2))
        reject(manifest("schema" to 0))
        reject(manifest("package_name" to ""))
        reject(manifest("package_name" to "Not A Package"))
        reject(manifest("version_code" to 0))
        reject(manifest("version_code" to "213"))
        reject(manifest("version_name" to ""))
        reject(manifest("min_sdk" to 0))
        reject(manifest("size" to 0))
        reject(manifest("sha256" to "xyz"))
        reject(manifest("download_url" to "https://github.com/other/repo/releases/download/v0.2.214/x.apk"))
        reject(manifest("download_url" to "https://github.com/$repository/releases/download/v0.2.214/x.zip"))
        reject(manifest("download_url" to "https://github.com/$repository/releases/latest/download/update.json"))
    }
}
