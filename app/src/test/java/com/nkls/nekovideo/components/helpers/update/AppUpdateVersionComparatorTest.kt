package com.nkls.nekovideo.components.helpers.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateVersionComparatorTest {

    @Test
    fun isNewerVersion_handlesSemanticAndMultiDigitVersions() {
        assertTrue(AppUpdateVersionComparator.isNewerVersion("v1.12.1", "1.12.0"))
        assertTrue(AppUpdateVersionComparator.isNewerVersion("1.12.10", "1.12.2"))
        assertTrue(AppUpdateVersionComparator.isNewerVersion("2.0.0", "1.12.0"))
        assertTrue(AppUpdateVersionComparator.isNewerVersion("v1.13", "1.12.9"))
    }

    @Test
    fun isNewerVersion_handlesEqualAndOlderVersions() {
        assertFalse(AppUpdateVersionComparator.isNewerVersion("v1.12.0", "1.12.0"))
        assertFalse(AppUpdateVersionComparator.isNewerVersion("1.12", "1.12.0"))
        assertFalse(AppUpdateVersionComparator.isNewerVersion("1.11.9", "1.12.0"))
        assertFalse(AppUpdateVersionComparator.isNewerVersion("v1.12.0", "v1.12.0"))
    }

    @Test
    fun isNewerVersion_stripsLocalDebugSuffixes() {
        assertTrue(AppUpdateVersionComparator.isNewerVersion("v1.12.1", "1.12.0-debug"))
        assertFalse(AppUpdateVersionComparator.isNewerVersion("v1.12.0", "1.12.0-debug"))
        assertTrue(AppUpdateVersionComparator.isNewerVersion("v1.12.1", "1.12.0-recoverylab"))
    }

    @Test
    fun isNewerVersion_handlesForkSuffixesAndPrereleases() {
        assertTrue(AppUpdateVersionComparator.isNewerVersion("v1.12.0-st.1", "1.12.0"))
        assertTrue(AppUpdateVersionComparator.isNewerVersion("v1.12.0-st.2", "1.12.0-st.1"))
        assertFalse(AppUpdateVersionComparator.isNewerVersion("v1.12.0-st.1", "1.12.0-st.2"))
        assertFalse(AppUpdateVersionComparator.isNewerVersion("v1.12.0", "1.12.0-st.1"))

        assertFalse(AppUpdateVersionComparator.isNewerVersion("v1.12.1-beta.1", "1.12.0"))
        assertFalse(AppUpdateVersionComparator.isNewerVersion("v1.13.0-rc1", "1.12.0"))
        assertFalse(AppUpdateVersionComparator.isNewerVersion("v1.12.0-alpha", "1.12.0"))
        assertTrue(AppUpdateVersionComparator.isNewerVersion("v1.12.0", "1.12.0-beta.1"))
    }

    @Test
    fun parseLatestReleaseJson_extractsValidReleaseAndPrefersMatchingApk() {
        val json = """
            {
              "tag_name": "v1.12.1",
              "name": "NekoVideo St 1.12.1",
              "body": "Bug fixes and PiP keep screen on",
              "html_url": "https://github.com/rafaelsturmer/NekoVideo/releases/tag/v1.12.1",
              "draft": false,
              "prerelease": false,
              "assets": [
                {
                  "name": "NekoVideo-1.12.1-debug.apk",
                  "browser_download_url": "https://example.com/debug.apk",
                  "size": 1000
                },
                {
                  "name": "NekoVideo-St-1.12.1-armeabi-v7a.apk",
                  "browser_download_url": "https://example.com/st-v7a.apk",
                  "size": 2000
                },
                {
                  "name": "NekoVideo-St-1.12.1-arm64-v8a.apk",
                  "browser_download_url": "https://example.com/st-arm64.apk",
                  "size": 3000
                }
              ]
            }
        """.trimIndent()

        val release = AppUpdateVersionComparator.parseLatestReleaseJson(
            json = json,
            supportedAbis = listOf("arm64-v8a", "armeabi-v7a"),
            appPackageName = "com.nkls.nekovideo.st"
        )

        assertNotNull(release)
        assertEquals("v1.12.1", release!!.tagName)
        assertEquals("1.12.1", release.versionName)
        assertEquals("NekoVideo-St-1.12.1-arm64-v8a.apk", release.apkAssetName)
        assertEquals("https://example.com/st-arm64.apk", release.apkDownloadUrl)
        assertEquals(3000L, release.apkSizeBytes)
    }

    @Test
    fun parseLatestReleaseJson_doesNotConfuseLatestWordWithStFlavor() {
        val json = """
            {
              "tag_name": "v1.12.1",
              "draft": false,
              "prerelease": false,
              "assets": [
                {
                  "name": "nekovideo-latest.apk",
                  "browser_download_url": "https://example.com/latest.apk",
                  "size": 1500
                },
                {
                  "name": "nekovideo-st-v1.12.1.apk",
                  "browser_download_url": "https://example.com/st.apk",
                  "size": 2500
                }
              ]
            }
        """.trimIndent()

        val release = AppUpdateVersionComparator.parseLatestReleaseJson(
            json = json,
            supportedAbis = listOf("arm64-v8a"),
            appPackageName = "com.nkls.nekovideo.st"
        )

        assertNotNull(release)
        assertEquals("nekovideo-st-v1.12.1.apk", release!!.apkAssetName)
    }

    @Test
    fun parseLatestReleaseJson_ignoresDraftPrereleaseMissingApkAndMalformedJson() {
        val draftJson = """
            {"tag_name": "v1.12.1", "draft": true, "prerelease": false, "assets": [{"name": "app.apk", "browser_download_url": "https://example.com/a.apk", "size": 1}]}
        """.trimIndent()
        val prereleaseJson = """
            {"tag_name": "v1.12.1", "draft": false, "prerelease": true, "assets": [{"name": "app.apk", "browser_download_url": "https://example.com/a.apk", "size": 1}]}
        """.trimIndent()
        val noApkJson = """
            {"tag_name": "v1.12.1", "draft": false, "prerelease": false, "assets": [{"name": "checksums.txt", "browser_download_url": "https://example.com/checksums.txt", "size": 1}]}
        """.trimIndent()

        assertNull(AppUpdateVersionComparator.parseLatestReleaseJson(draftJson, listOf("arm64-v8a"), "com.nkls.nekovideo.st"))
        assertNull(AppUpdateVersionComparator.parseLatestReleaseJson(prereleaseJson, listOf("arm64-v8a"), "com.nkls.nekovideo.st"))
        assertNull(AppUpdateVersionComparator.parseLatestReleaseJson(noApkJson, listOf("arm64-v8a"), "com.nkls.nekovideo.st"))
        assertNull(AppUpdateVersionComparator.parseLatestReleaseJson("{not json", listOf("arm64-v8a"), "com.nkls.nekovideo.st"))
    }
}
