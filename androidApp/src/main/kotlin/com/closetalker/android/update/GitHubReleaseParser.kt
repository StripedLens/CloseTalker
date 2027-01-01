package com.closetalker.android.update

data class ReleaseAsset(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val contentType: String = "",
)

data class GitHubReleaseInfo(
    val tagName: String,
    val version: SemanticVersion,
    val name: String,
    val body: String,
    val htmlUrl: String,
    val apkAsset: ReleaseAsset,
    val checksumAsset: ReleaseAsset?,
)

/**
 * Parses GitHub Releases API (`/releases/latest`) JSON payloads into [GitHubReleaseInfo].
 * Enforces HTTPS asset download URLs and ignores draft releases or releases without an APK asset.
 */
object GitHubReleaseParser {

    fun parse(json: String): GitHubReleaseInfo? {
        val root = MinimalJson.parseObject(json) ?: return null
        if (root["draft"] == true) return null

        val tagName = (root["tag_name"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val version = SemanticVersion.parse(tagName) ?: return null
        val releaseName = (root["name"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: tagName
        val body = (root["body"] as? String)?.trim().orEmpty()
        val htmlUrl = (root["html_url"] as? String)?.trim().orEmpty()

        @Suppress("UNCHECKED_CAST")
        val rawAssets = root["assets"] as? List<Any?> ?: return null
        val assets = rawAssets.mapNotNull { entry ->
            @Suppress("UNCHECKED_CAST")
            val obj = entry as? Map<String, Any?> ?: return@mapNotNull null
            val name = (obj["name"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val downloadUrl = (obj["browser_download_url"] as? String)?.trim()
                ?.takeIf { it.startsWith("https://", ignoreCase = true) }
                ?: return@mapNotNull null
            val sizeBytes = (obj["size"] as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L
            val contentType = (obj["content_type"] as? String)?.trim().orEmpty()
            ReleaseAsset(
                name = name,
                downloadUrl = downloadUrl,
                sizeBytes = sizeBytes,
                contentType = contentType,
            )
        }

        val apkAssets = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
        val apkAsset = apkAssets.firstOrNull { it.name.startsWith("CloseTalker-", ignoreCase = true) }
            ?: apkAssets.firstOrNull()
            ?: return null

        val checksumAsset = assets.firstOrNull { asset ->
            asset.name.equals("SHA256SUMS", ignoreCase = true) ||
                asset.name.equals("SHA256SUMS.txt", ignoreCase = true)
        }

        return GitHubReleaseInfo(
            tagName = tagName,
            version = version,
            name = releaseName,
            body = body,
            htmlUrl = htmlUrl,
            apkAsset = apkAsset,
            checksumAsset = checksumAsset,
        )
    }
}
