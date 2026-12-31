package com.nuptt.app

import com.nuptt.app.data.AppUpdateManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateManagerTest {

    @Test
    fun compareVersions_handlesSemanticOrderingAndPrefix() {
        assertEquals(0, AppUpdateManager.compareVersions("2.4.16", "v2.4.16"))
        assertTrue(AppUpdateManager.compareVersions("v2.4.17", "2.4.16") > 0)
        assertTrue(AppUpdateManager.compareVersions("2.10.0", "2.9.99") > 0)
        assertTrue(AppUpdateManager.compareVersions("2.4.1", "2.4") > 0)
        assertTrue(AppUpdateManager.compareVersions("2.4.15", "2.4.16") < 0)

        assertTrue(AppUpdateManager.isNewerVersion("2.4.16", "v2.4.17"))
        assertFalse(AppUpdateManager.isNewerVersion("2.4.16", "v2.4.16"))
        assertFalse(AppUpdateManager.isNewerVersion("2.4.16", "v2.4.15"))
    }

    @Test
    fun findLatestApkRelease_skipsLatestDraftPrereleaseAndNoApk() {
        val json = """
            [
              {
                "tag_name": "latest",
                "draft": false,
                "prerelease": false,
                "assets": [
                  { "name": "app-release.apk", "browser_download_url": "https://example.com/latest.apk" }
                ]
              },
              {
                "tag_name": "v2.9.0",
                "draft": true,
                "prerelease": false,
                "assets": [
                  { "name": "app-release.apk", "browser_download_url": "https://example.com/draft.apk" }
                ]
              },
              {
                "tag_name": "v2.8.0",
                "draft": false,
                "prerelease": true,
                "assets": [
                  { "name": "app-release.apk", "browser_download_url": "https://example.com/pre.apk" }
                ]
              },
              {
                "tag_name": "v2.6.0",
                "draft": false,
                "prerelease": false,
                "assets": [
                  { "name": "notes.txt", "browser_download_url": "https://example.com/notes.txt" }
                ]
              },
              {
                "tag_name": "v2.4.16",
                "draft": false,
                "prerelease": false,
                "assets": [
                  { "name": "app-release.apk", "browser_download_url": "https://example.com/v2.4.16.apk" }
                ]
              },
              {
                "tag_name": "v2.5.0",
                "draft": false,
                "prerelease": false,
                "assets": [
                  { "name": "app-release.apk", "browser_download_url": "https://example.com/v2.5.0.apk" }
                ]
              }
            ]
        """.trimIndent()

        val found = AppUpdateManager.findLatestApkRelease(json)
        assertNotNull(found)
        assertEquals("v2.5.0", found!!.tagName)
        assertEquals("2.5.0", found.versionName)
        assertEquals("https://example.com/v2.5.0.apk", found.apkUrl)
    }

    @Test
    fun findLatestApkRelease_returnsNullOnInvalidOrEmptyJson() {
        assertNull(AppUpdateManager.findLatestApkRelease(""))
        assertNull(AppUpdateManager.findLatestApkRelease("[]"))
        assertNull(AppUpdateManager.findLatestApkRelease("{bad json"))
    }
}
