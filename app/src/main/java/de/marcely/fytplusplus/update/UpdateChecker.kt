package de.marcely.fytplusplus.update

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** A published release that carries an installable APK. */
data class AppRelease(
    /** Version without the leading "v", e.g. "1.2". */
    val version: String,
    val notes: String,
    val apkUrl: String,
    val apkSize: Long,
    /** Lowercase hex, if GitHub reports one. */
    val apkSha256: String? = null
)

/** Reads the latest release from GitHub. Drafts and pre-releases are never offered. */
object UpdateChecker {
    private const val LATEST_RELEASE_URL = "https://api.github.com/repos/MrEAlderson/FytPlusPlus/releases/latest"
    private const val TIMEOUT_MS = 10_000

    /** Blocking. Null if there is no release with an APK; throws if GitHub can't be asked. */
    fun fetchLatest(): AppRelease? {
        val connection = URL(LATEST_RELEASE_URL).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("User-Agent", "FytPlusPlus")
            return when (val code = connection.responseCode) {
                HttpURLConnection.HTTP_OK -> parse(connection.inputStream.bufferedReader().use { it.readText() })
                // Nothing published yet.
                HttpURLConnection.HTTP_NOT_FOUND -> null
                else -> throw IOException("GitHub answered with HTTP $code")
            }
        } finally {
            connection.disconnect()
        }
    }

    internal fun parse(json: String): AppRelease? {
        val release = JSONObject(json)
        val assets = release.optJSONArray("assets") ?: return null
        val apk = (0 until assets.length())
            .map { assets.getJSONObject(it) }
            .firstOrNull { it.optString("name").endsWith(".apk", ignoreCase = true) }
            ?: return null
        val url = apk.optString("browser_download_url")
        if (!url.startsWith("https://")) return null
        return AppRelease(
            version = release.getString("tag_name").removePrefix("v"),
            notes = tidyNotes(release.optString("body").takeUnless { release.isNull("body") }.orEmpty()),
            apkUrl = url,
            apkSize = apk.optLong("size"),
            apkSha256 = apk.optString("digest")
                .takeIf { it.startsWith("sha256:") }
                ?.removePrefix("sha256:")
                ?.lowercase()
        )
    }

    /** True if [candidate] is a higher version than [current] ("1.10" > "1.9", "1.0.0" == "1.0"). */
    fun isNewer(candidate: String, current: String): Boolean {
        val a = numbers(candidate) ?: return false
        val b = numbers(current) ?: return false
        for (i in 0 until maxOf(a.size, b.size)) {
            val difference = a.getOrElse(i) { 0 }.compareTo(b.getOrElse(i) { 0 })
            if (difference != 0) return difference > 0
        }
        return false
    }

    private fun numbers(version: String): List<Int>? {
        val core = version.trim().removePrefix("v").substringBefore('-')
        return core.split('.').map { it.toIntOrNull() ?: return null }
    }

    /** The release notes are Markdown (see the build workflow); the dialog shows plain text. */
    internal fun tidyNotes(markdown: String): String = markdown.lineSequence()
        .map { it.trim() }
        .filterNot { it.startsWith("**Full Changelog**") }
        .map { line ->
            line.replace(Regex("^#+\\s*"), "")
                .replace(Regex("^[*-]\\s+"), "• ")
                .replace(Regex("\\s*\\([0-9a-f]{7,40}\\)$"), "")
                .replace("**", "")
        }
        .joinToString("\n")
        .trim()
}
