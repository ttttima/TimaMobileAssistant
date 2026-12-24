package com.tima.mobileassistant.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleasesTest {
    @Test fun versionCodesMatchTheReleaseScript() {
        assertEquals(10000, Releases.versionCodeFor("v1.0.0"))
        assertEquals(10203, Releases.versionCodeFor("v1.2.3"))
        assertEquals(20100, Releases.versionCodeFor("2.1"))
        assertEquals(10100, Releases.versionCodeFor("v1.1.0-beta"))
        assertNull(Releases.versionCodeFor("nightly"))
        assertNull(Releases.versionCodeFor("v1.100.0"))
        assertNull(Releases.versionCodeFor("asset-0123456789ab"))
    }

    private fun json(tag: String, assetName: String = "app.apk", prerelease: Boolean = false) = """
        {
          "tag_name": "$tag", "draft": false, "prerelease": $prerelease, "body": "Faster start",
          "assets": [
            {"name": "notes.txt", "size": 10, "browser_download_url": "https://github.com/o/r/notes.txt"},
            {"name": "$assetName", "size": 2400000,
             "browser_download_url": "https://github.com/o/r/releases/download/$tag/$assetName"}
          ]
        }
    """.trimIndent()

    @Test fun parsesLatestRelease() {
        val r = Releases.parseLatest(json("v1.1.0"))!!
        assertEquals("1.1.0", r.versionName)
        assertEquals(10100, r.versionCode)
        assertEquals(2400000, r.apkSize)
        assertTrue(r.apkUrl.endsWith("/v1.1.0/app.apk"))
        assertEquals("Faster start", r.notes)
    }

    @Test fun ignoresReleasesWithoutApkAndPrereleases() {
        assertNull(Releases.parseLatest(json("v1.1.0", assetName = "source.zip")))
        assertNull(Releases.parseLatest(json("v1.1.0", prerelease = true)))
        assertNull(Releases.parseLatest("{}"))
    }

    @Test fun releaseNotesLoseMarkdownMarks() =
        assertEquals("Full Changelog: https://x/y\nFixes", Releases.plainText("**Full Changelog**: https://x/y\n## Fixes"))

    @Test fun newerOnlyWhenVersionCodeIsHigher() {
        val r = Releases.parseLatest(json("v1.1.0"))!!
        assertTrue(Releases.isNewer(r, installedVersionCode = 10000))
        assertFalse(Releases.isNewer(r, installedVersionCode = 10100))
    }
}
