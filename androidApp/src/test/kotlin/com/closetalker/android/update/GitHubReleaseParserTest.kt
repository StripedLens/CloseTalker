package com.closetalker.android.update

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class GitHubReleaseParserTest {

    @Test
    fun parsesReleaseWithApkAndSha256SumsAssets() {
        val json = """
            {
              "tag_name": "v0.2.0",
              "name": "CloseTalker v0.2.0",
              "draft": false,
              "prerelease": false,
              "html_url": "https://github.com/StripedLens/CloseTalker/releases/tag/v0.2.0",
              "body": "### What's New\n- Offline delivery improvements\n- Bug fixes",
              "assets": [
                {
                  "name": "SHA256SUMS",
                  "size": 128,
                  "content_type": "text/plain",
                  "browser_download_url": "https://github.com/StripedLens/CloseTalker/releases/download/v0.2.0/SHA256SUMS"
                },
                {
                  "name": "other-debug.apk",
                  "size": 1000,
                  "content_type": "application/vnd.android.package-archive",
                  "browser_download_url": "https://github.com/StripedLens/CloseTalker/releases/download/v0.2.0/other-debug.apk"
                },
                {
                  "name": "CloseTalker-v0.2.0.apk",
                  "size": 12345678,
                  "content_type": "application/vnd.android.package-archive",
                  "browser_download_url": "https://github.com/StripedLens/CloseTalker/releases/download/v0.2.0/CloseTalker-v0.2.0.apk"
                }
              ]
            }
        """.trimIndent()

        val release = GitHubReleaseParser.parse(json)
        assertNotNull(release)
        assertEquals("v0.2.0", release.tagName)
        assertEquals(SemanticVersion(0, 2, 0), release.version)
        assertEquals("CloseTalker v0.2.0", release.name)
        assertEquals("### What's New\n- Offline delivery improvements\n- Bug fixes", release.body)
        assertEquals("https://github.com/StripedLens/CloseTalker/releases/tag/v0.2.0", release.htmlUrl)
        assertEquals("CloseTalker-v0.2.0.apk", release.apkAsset.name)
        assertEquals(12345678L, release.apkAsset.sizeBytes)
        val checksumAsset = release.checksumAsset
        assertNotNull(checksumAsset)
        assertEquals("SHA256SUMS", checksumAsset.name)
    }

    @Test
    fun parsesReleaseWithoutSha256SumsAsset() {
        val json = """
            {
              "tag_name": "v0.3.0",
              "name": "",
              "draft": false,
              "html_url": "https://github.com/StripedLens/CloseTalker/releases/tag/v0.3.0",
              "body": null,
              "assets": [
                {
                  "name": "closetalker-universal.apk",
                  "size": 5000,
                  "browser_download_url": "https://github.com/StripedLens/CloseTalker/releases/download/v0.3.0/closetalker-universal.apk"
                }
              ]
            }
        """.trimIndent()

        val release = GitHubReleaseParser.parse(json)
        assertNotNull(release)
        assertEquals("v0.3.0", release.name)
        assertEquals("", release.body)
        assertEquals("closetalker-universal.apk", release.apkAsset.name)
        assertNull(release.checksumAsset)
    }

    @Test
    fun returnsNullWhenApkMissingOrDraftOrNonHttpsOrMalformed() {
        val noApkJson = """
            {
              "tag_name": "v0.2.0",
              "draft": false,
              "assets": [
                {
                  "name": "SHA256SUMS",
                  "size": 90,
                  "browser_download_url": "https://github.com/StripedLens/CloseTalker/releases/download/v0.2.0/SHA256SUMS"
                }
              ]
            }
        """.trimIndent()
        assertNull(GitHubReleaseParser.parse(noApkJson))

        val draftJson = """
            {
              "tag_name": "v0.2.0",
              "draft": true,
              "assets": [
                {
                  "name": "CloseTalker-v0.2.0.apk",
                  "size": 90,
                  "browser_download_url": "https://github.com/StripedLens/CloseTalker/releases/download/v0.2.0/CloseTalker-v0.2.0.apk"
                }
              ]
            }
        """.trimIndent()
        assertNull(GitHubReleaseParser.parse(draftJson))

        val cleartextUrlJson = """
            {
              "tag_name": "v0.2.0",
              "draft": false,
              "assets": [
                {
                  "name": "CloseTalker-v0.2.0.apk",
                  "size": 90,
                  "browser_download_url": "http://example.com/CloseTalker-v0.2.0.apk"
                }
              ]
            }
        """.trimIndent()
        assertNull(GitHubReleaseParser.parse(cleartextUrlJson))

        assertNull(GitHubReleaseParser.parse("{not valid json"))
        assertNull(GitHubReleaseParser.parse("[]"))
        assertNull(GitHubReleaseParser.parse(""))
    }
}
