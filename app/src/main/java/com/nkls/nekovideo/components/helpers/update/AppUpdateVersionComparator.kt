package com.nkls.nekovideo.components.helpers.update

import com.google.gson.JsonObject
import com.google.gson.JsonParser

object AppUpdateVersionComparator {

    private data class ParsedVersion(
        val coreNumbers: List<Int>,
        val suffix: String?
    )

    private data class ApkAssetCandidate(
        val name: String,
        val downloadUrl: String,
        val sizeBytes: Long
    )

    private val LOCAL_BUILD_SUFFIXES = listOf("-debug", "-recoverylab", "-tagsynchost")
    private val PRERELEASE_KEYWORDS = listOf("alpha", "beta", "rc", "dev", "snapshot")
    private val KNOWN_ABIS = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
    private val ST_TOKEN_REGEX = Regex("""(^|[-_.])st([-_.]|$)""", RegexOption.IGNORE_CASE)
    private val DIGITS_REGEX = Regex("""\d+""")

    fun normalizeVersion(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.startsWith('v', ignoreCase = true)) {
            trimmed.substring(1).trim()
        } else {
            trimmed
        }
    }

    fun isNewerVersion(remoteTag: String, currentVersion: String): Boolean {
        val remoteNormalized = normalizeVersion(remoteTag)
        val currentNormalized = stripLocalBuildSuffix(normalizeVersion(currentVersion))

        val remote = parseVersion(remoteNormalized) ?: return false
        val current = parseVersion(currentNormalized) ?: return false

        if (isPrereleaseSuffix(remote.suffix)) return false

        val maxLen = maxOf(remote.coreNumbers.size, current.coreNumbers.size)
        for (i in 0 until maxLen) {
            val remoteSegment = remote.coreNumbers.getOrElse(i) { 0 }
            val currentSegment = current.coreNumbers.getOrElse(i) { 0 }
            if (remoteSegment != currentSegment) {
                return remoteSegment > currentSegment
            }
        }

        if (isPrereleaseSuffix(current.suffix)) {
            return true
        }

        val remotePatchNumbers = extractSuffixNumbers(remote.suffix)
        val currentPatchNumbers = extractSuffixNumbers(current.suffix)
        val maxSuffixLen = maxOf(remotePatchNumbers.size, currentPatchNumbers.size)
        for (i in 0 until maxSuffixLen) {
            val remotePatch = remotePatchNumbers.getOrElse(i) { 0 }
            val currentPatch = currentPatchNumbers.getOrElse(i) { 0 }
            if (remotePatch != currentPatch) {
                return remotePatch > currentPatch
            }
        }

        return false
    }

    fun parseLatestReleaseJson(
        json: String,
        supportedAbis: List<String>,
        appPackageName: String
    ): GitHubReleaseInfo? {
        return runCatching {
            val root = JsonParser.parseString(json).asJsonObject
            if (root.optBoolean("draft") || root.optBoolean("prerelease")) {
                return@runCatching null
            }

            val tagName = root.optString("tag_name").trim()
            if (tagName.isBlank()) return@runCatching null

            val assetsArray = root.getAsJsonArray("assets") ?: return@runCatching null
            val apkAssets = assetsArray.mapNotNull { element ->
                if (!element.isJsonObject) return@mapNotNull null
                val obj = element.asJsonObject
                val name = obj.optString("name").trim()
                val downloadUrl = obj.optString("browser_download_url").trim()
                val sizeBytes = obj.optLong("size")
                if (name.lowercase().endsWith(".apk") && downloadUrl.isNotBlank()) {
                    ApkAssetCandidate(name = name, downloadUrl = downloadUrl, sizeBytes = sizeBytes)
                } else {
                    null
                }
            }
            if (apkAssets.isEmpty()) return@runCatching null

            val selectedAsset = selectBestApkAsset(apkAssets, supportedAbis, appPackageName)
                ?: return@runCatching null

            val releaseName = root.optString("name").trim().ifBlank { tagName }
            GitHubReleaseInfo(
                tagName = tagName,
                versionName = normalizeVersion(tagName),
                releaseName = releaseName,
                releaseNotes = root.optString("body"),
                htmlUrl = root.optString("html_url"),
                apkAssetName = selectedAsset.name,
                apkDownloadUrl = selectedAsset.downloadUrl,
                apkSizeBytes = selectedAsset.sizeBytes
            )
        }.getOrNull()
    }

    private fun selectBestApkAsset(
        assets: List<ApkAssetCandidate>,
        supportedAbis: List<String>,
        appPackageName: String
    ): ApkAssetCandidate? {
        val nonDebug = assets.filterNot { it.name.lowercase().contains("debug") }
        val poolAfterDebug = nonDebug.ifEmpty { assets }

        val poolAfterForkFlavor = if (appPackageName.endsWith(".st")) {
            val stAssets = poolAfterDebug.filter { isStFlavorAsset(it.name) }
            stAssets.ifEmpty { poolAfterDebug }
        } else {
            poolAfterDebug
        }

        if (poolAfterForkFlavor.size == 1) return poolAfterForkFlavor.first()

        for (abi in supportedAbis) {
            val normalizedAbi = abi.lowercase()
            val abiMatch = poolAfterForkFlavor.firstOrNull {
                it.name.lowercase().contains(normalizedAbi)
            }
            if (abiMatch != null) return abiMatch
        }

        val supportedLower = supportedAbis.map { it.lowercase() }.toSet()
        val universalMatch = poolAfterForkFlavor.firstOrNull { candidate ->
            val lowerName = candidate.name.lowercase()
            KNOWN_ABIS.none { abi -> lowerName.contains(abi) && abi !in supportedLower }
        }
        return universalMatch ?: poolAfterForkFlavor.firstOrNull()
    }

    private fun isStFlavorAsset(name: String): Boolean {
        val baseName = name.substringBeforeLast('.')
        return ST_TOKEN_REGEX.containsMatchIn(baseName) ||
            baseName.contains("nekovideost", ignoreCase = true)
    }

    private fun stripLocalBuildSuffix(version: String): String {
        var result = version
        for (suffix in LOCAL_BUILD_SUFFIXES) {
            if (result.lowercase().endsWith(suffix)) {
                result = result.dropLast(suffix.length)
                break
            }
        }
        return result.trim()
    }

    private fun parseVersion(version: String): ParsedVersion? {
        if (version.isBlank()) return null
        val corePart = version.substringBefore('-')
        val suffixPart = version.substringAfter('-', "").trim().takeIf { it.isNotEmpty() }
        if (corePart.isBlank()) return null

        val parts = corePart.split('.')
        val numbers = parts.map { token ->
            token.toIntOrNull()?.takeIf { it >= 0 } ?: return null
        }
        return ParsedVersion(coreNumbers = numbers, suffix = suffixPart)
    }

    private fun isPrereleaseSuffix(suffix: String?): Boolean {
        if (suffix.isNullOrBlank()) return false
        val lower = suffix.lowercase()
        return PRERELEASE_KEYWORDS.any { keyword -> lower.contains(keyword) }
    }

    private fun extractSuffixNumbers(suffix: String?): List<Int> {
        if (suffix.isNullOrBlank()) return emptyList()
        return DIGITS_REGEX.findAll(suffix)
            .mapNotNull { it.value.toIntOrNull() }
            .toList()
    }

    private fun JsonObject.optString(key: String): String {
        val elem = get(key) ?: return ""
        return if (!elem.isJsonNull && elem.isJsonPrimitive) elem.asString else ""
    }

    private fun JsonObject.optBoolean(key: String): Boolean {
        val elem = get(key) ?: return false
        return if (!elem.isJsonNull && elem.isJsonPrimitive) elem.asBoolean else false
    }

    private fun JsonObject.optLong(key: String): Long {
        val elem = get(key) ?: return -1L
        return if (!elem.isJsonNull && elem.isJsonPrimitive) elem.asLong else -1L
    }
}
