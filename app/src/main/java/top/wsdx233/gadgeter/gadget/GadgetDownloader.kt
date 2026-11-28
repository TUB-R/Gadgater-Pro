package top.wsdx233.gadgeter.gadget

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tukaani.xz.XZInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

object GadgetDownloader {

    // Fallback version list (newest first), used when the GitHub
    // releases API cannot be reached. Sync with
    // https://github.com/frida/frida/releases as needed.
    val FALLBACK_VERSIONS = listOf(
        "17.27.4", "17.26.0", "17.25.0", "17.24.4", "17.23.2",
        "17.22.0", "17.21.0", "17.20.0", "17.2.14", "17.2.8",
        "17.1.4", "16.6.6", "16.5.9", "16.2.1"
    )

    // Download mirrors tried in order. "" means direct GitHub.
    // gh-proxy.org is the default accelerator.
    val MIRRORS = listOf(
        "https://gh-proxy.org/",
        "https://ghproxy.net/",
        ""
    )

    /**
     * Fetch available Frida release versions.
     * Tries the GitHub releases API (through gh-proxy first, then direct),
     * falls back to the hardcoded list on any failure.
     */
    fun fetchVersions(): List<String> {
        val apiBase = "https://api.github.com/repos/frida/frida/releases?per_page=30"
        for (mirror in MIRRORS) {
            try {
                val conn = URL(mirror + apiBase).openConnection() as HttpURLConnection
                conn.requestMethod = "GET"
                conn.connectTimeout = 8000
                conn.readTimeout = 10000
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                conn.connect()
                if (conn.responseCode != HttpURLConnection.HTTP_OK) continue
                val body = conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
                conn.disconnect()
                val tags = Regex("\"tag_name\"\\s*:\\s*\"([^\"]+)\"")
                    .findAll(body)
                    .map { it.groupValues[1] }
                    .filter { it.matches(Regex("\\d+\\.\\d+\\.\\d+")) }
                    .toList()
                if (tags.isNotEmpty()) return tags.distinct()
            } catch (_: Exception) {
                // try next mirror
            }
        }
        return FALLBACK_VERSIONS
    }

    suspend fun downloadGadget(
        context: Context,
        arch: String,
        version: String,
        onProgress: (String, Float) -> Unit
    ): File? = withContext(Dispatchers.IO) {
        val abi = when (arch) {
            "arm64-v8a" -> "arm64"
            "armeabi-v7a" -> "arm"
            "x86_64" -> "x86_64"
            "x86" -> "x86"
            else -> "arm64"
        }

        val releaseBase =
            "https://github.com/frida/frida/releases/download/$version/" +
            "frida-gadget-$version-android-$abi.so.xz"

        val cacheDir = File(context.cacheDir, "gadgets")
        if (!cacheDir.exists()) cacheDir.mkdirs()

        val targetSo = File(cacheDir, "libfrida-gadget-$version-$abi.so")
        if (targetSo.exists()) {
            onProgress("Gadget already cached: ${targetSo.name}", 1.0f)
            return@withContext targetSo
        }

        val downloadedXz = File(cacheDir, "libfrida-gadget-$version-$abi.so.xz")

        // Try each mirror until one succeeds.
        for (mirror in MIRRORS) {
            val url = mirror + releaseBase
            onProgress("Downloading Frida Gadget $version ($abi)...", 0.0f)
            onProgress("Mirror: ${if (mirror.isBlank()) "direct github" else mirror}", 0.0f)
            try {
                val connection = URL(url).openConnection() as HttpURLConnection
                connection.requestMethod = "GET"
                connection.connectTimeout = 10000
                connection.readTimeout = 30000
                connection.connect()

                if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                    onProgress("HTTP ${connection.responseCode} from mirror, trying next...", 0f)
                    connection.disconnect()
                    continue
                }

                val totalSize = connection.contentLength
                var downloaded = 0

                connection.inputStream.use { input ->
                    FileOutputStream(downloadedXz).use { output ->
                        val buffer = ByteArray(8192)
                        var read: Int
                        while (input.read(buffer).also { read = it } != -1) {
                            output.write(buffer, 0, read)
                            downloaded += read
                            if (totalSize > 0) {
                                if (downloaded % (1024 * 512) == 0) {
                                    val fraction = downloaded.toFloat() / totalSize.toFloat()
                                    onProgress(
                                        "Downloading... ${downloaded / 1024 / 1024} MB / ${totalSize / 1024 / 1024} MB",
                                        fraction
                                    )
                                }
                            }
                        }
                    }
                }
                connection.disconnect()

                onProgress("Extracting XZ file...", 0.95f)
                XZInputStream(downloadedXz.inputStream()).use { xzInput ->
                    FileOutputStream(targetSo).use { soOutput ->
                        xzInput.copyTo(soOutput)
                    }
                }
                downloadedXz.delete()
                onProgress("Gadget downloaded and extracted successfully.", 1.0f)
                return@withContext targetSo
            } catch (e: Exception) {
                onProgress("Mirror failed: ${e.message}", 0f)
                if (downloadedXz.exists()) downloadedXz.delete()
                // fall through to next mirror
            }
        }

        onProgress("Error: all mirrors failed for $abi $version", 0f)
        null
    }
}
