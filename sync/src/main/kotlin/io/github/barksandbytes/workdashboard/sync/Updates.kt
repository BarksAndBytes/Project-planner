package io.github.barksandbytes.workdashboard.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Update check against this app's GitHub release (the app's only connection besides sync). The
 * release carries build.txt (the CI build number), the installers and SHA256SUMS.txt; a download is
 * used only if its SHA-256 matches. Android also refuses an APK not signed with the app's own key.
 */
class Updates(private val repo: String = "BarksAndBytes/Project-planner", private val tag: String = "kotlin-preview") {
    data class Available(val build: Int, val url: String, val sha256: String, val fileName: String)

    private fun get(url: String, max: Int): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 60_000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "work-dashboard")
        c.setRequestProperty("Accept", "application/octet-stream, application/json")
        try {
            if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode}")
            val bytes = c.inputStream.use { it.readNBytesCompat(max + 1) }
            if (bytes.size > max) throw java.io.IOException("Download too large")
            return bytes
        } finally {
            c.disconnect()
        }
    }

    private fun java.io.InputStream.readNBytesCompat(n: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0
        while (total < n) {
            val r = read(buf, 0, minOf(buf.size, n - total))
            if (r < 0) break
            out.write(buf, 0, r); total += r
        }
        return out.toByteArray()
    }

    /** The newer build for [assetName] (e.g. "WorkDashboard-preview.apk"), or null when this one is current. */
    fun check(currentBuild: Int, assetName: String): Available? {
        val release = Json.parseToJsonElement(get("https://api.github.com/repos/$repo/releases/tags/$tag", 1_000_000).decodeToString()).jsonObject
        val assets = (release["assets"] as? JsonArray).orEmpty().map { it.jsonObject }
        fun url(name: String) = assets.firstOrNull { it["name"]?.jsonPrimitive?.content == name }?.get("browser_download_url")?.jsonPrimitive?.content
        val build = url("build.txt")?.let { get(it, 100).decodeToString().trim().toIntOrNull() } ?: return null
        if (build <= currentBuild) return null
        val sums = url("SHA256SUMS.txt")?.let { get(it, 10_000).decodeToString() } ?: return null
        val sha = sums.lines().map { it.trim().split(Regex("\\s+")) }.firstOrNull { it.size == 2 && it[1].trimStart('*') == assetName }?.get(0) ?: return null
        val download = url(assetName) ?: return null
        return Available(build, download, sha.lowercase(), assetName)
    }

    /** Downloads and checks the installer; returns the file, or throws if the checksum doesn't match. */
    fun download(a: Available, dir: File): File {
        dir.mkdirs()
        dir.listFiles()?.forEach { it.delete() }
        val bytes = get(a.url, 300_000_000)
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        if (sha != a.sha256) throw SecurityException("The download didn't match its checksum, so it wasn't installed.")
        return File(dir, a.fileName).apply { writeBytes(bytes) }
    }
}
