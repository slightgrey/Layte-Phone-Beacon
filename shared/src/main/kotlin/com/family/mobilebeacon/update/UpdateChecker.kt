package com.family.mobilebeacon.update

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest

/** A newer release found on GitHub, with the one file this platform installs. */
data class UpdateInfo(
    /** e.g. "1.5" (tag without the leading "v"). */
    val version: String,
    /** The release page, for "What's new". */
    val pageUrl: String,
    val assetName: String,
    val assetUrl: String,
    val assetSize: Long,
    /** Lower-case hex SHA-256 that GitHub recorded for the file, if any. */
    val sha256: String?,
)

/**
 * Checks this project's GitHub releases for a newer version and downloads it safely.
 * Only used for updates: finding and ringing phones never needs the internet.
 */
object UpdateChecker {
    const val REPO = "slightgrey/Layte-Phone-Beacon"
    private const val LATEST_URL = "https://api.github.com/repos/$REPO/releases/latest"
    /** Release files must come from this repo's own download area. */
    private const val ASSET_PREFIX = "https://github.com/$REPO/releases/download/"
    private const val USER_AGENT = "LayteBeacon-update-check"

    /**
     * Returns the latest release if it is newer than [currentVersion] and has a file ending in
     * [assetSuffix] (".apk" or ".msi"); null if up to date. Throws IOException when offline.
     */
    fun checkForUpdate(currentVersion: String, assetSuffix: String, timeoutMs: Int = 10_000): UpdateInfo? {
        val json = httpGet(LATEST_URL, timeoutMs)
        val latest = parseLatest(json, assetSuffix) ?: return null
        return latest.takeIf { isNewer(it.version, currentVersion) }
    }

    /** Parses GitHub's "latest release" JSON. Visible for tests. */
    fun parseLatest(json: String, assetSuffix: String): UpdateInfo? {
        val release = Json.parseToJsonElement(json) as? JsonObject ?: return null
        if (release.bool("draft") == true || release.bool("prerelease") == true) return null
        val version = release.str("tag_name")?.removePrefix("v")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val assets = release["assets"] as? JsonArray ?: return null
        val asset = assets.filterIsInstance<JsonObject>().firstOrNull {
            it.str("name")?.endsWith(assetSuffix, ignoreCase = true) == true &&
                it.str("browser_download_url")?.startsWith(ASSET_PREFIX) == true
        } ?: return null
        return UpdateInfo(
            version = version,
            pageUrl = release.str("html_url") ?: "https://github.com/$REPO/releases/latest",
            assetName = asset.str("name")!!,
            assetUrl = asset.str("browser_download_url")!!,
            assetSize = (asset["size"] as? JsonPrimitive)?.longOrNull ?: -1,
            sha256 = asset.str("digest")?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.lowercase(),
        )
    }

    /** True if [candidate] (e.g. "1.10") is a higher version than [current] (e.g. "1.9.0"). */
    fun isNewer(candidate: String, current: String): Boolean {
        val a = parts(candidate)
        val b = parts(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /**
     * Downloads [info]'s file to [dest] and checks its SHA-256 against GitHub's record.
     * Deletes the file and throws if the download is incomplete or doesn't match.
     */
    fun download(info: UpdateInfo, dest: File, onProgress: (done: Long, total: Long) -> Unit = { _, _ -> }): File {
        require(info.assetUrl.startsWith(ASSET_PREFIX)) { "Unexpected download location" }
        dest.parentFile?.mkdirs()
        val digest = MessageDigest.getInstance("SHA-256")
        val conn = open(info.assetUrl, 30_000)
        try {
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: info.assetSize
            var done = 0L
            conn.inputStream.use { input ->
                dest.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        done += n
                        onProgress(done, total)
                    }
                }
            }
            if (info.assetSize > 0 && done != info.assetSize) throw IOException("Download incomplete")
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (info.sha256 != null && actual != info.sha256) throw IOException("Downloaded file is damaged (checksum mismatch)")
            return dest
        } catch (e: Exception) {
            dest.delete()
            throw e
        } finally {
            conn.disconnect()
        }
    }

    private fun httpGet(url: String, timeoutMs: Int): String {
        val conn = open(url, timeoutMs)
        try {
            if (conn.responseCode == 404) return "{}" // no releases yet
            if (conn.responseCode !in 200..299) throw IOException("GitHub answered ${conn.responseCode}")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun open(url: String, timeoutMs: Int): HttpURLConnection =
        (URI(url).toURL().openConnection() as HttpURLConnection).apply {
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            instanceFollowRedirects = true // GitHub downloads redirect to its file host (https → https)
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/vnd.github+json")
        }

    private fun parts(version: String): List<Int> =
        version.removePrefix("v").split('.', '-', '+').map { p -> p.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
}
