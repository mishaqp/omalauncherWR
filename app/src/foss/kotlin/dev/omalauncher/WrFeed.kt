package dev.omalauncher

import dev.omalauncher.net.openHttp
import dev.omalauncher.widgets.lang.hex
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

internal const val WR_PACKAGE = "dev.omalauncher.oml"
private const val REPO = "mishaqp/omalauncherWR"
internal const val WR_FEED = "https://api.github.com/repos/$REPO/releases?per_page=100"
private const val MAX_APK = 128L * 1024 * 1024
private val wrName = Regex("""(?:0|[1-9]\d{0,8})(?:\.(?:0|[1-9]\d{0,8})){2}-oml\.([1-9]\d{0,8}(?:\.(?:0|[1-9]\d{0,8})){0,3})""")
private val digestPattern = Regex("sha256:([a-f0-9]{64})")

internal fun wrNumber(version: String) = wrName.matchEntire(version)?.groupValues?.get(1)

internal data class WrRelease(
    val version: String,
    val notes: String,
    val url: String,
    val bytes: Long,
    val digest: String,
    val preview: Boolean,
)

private fun parseRelease(item: JSONObject, previews: Boolean): WrRelease? {
    if (item.opt("draft") != false) return null
    val preview = item.opt("prerelease") as? Boolean ?: return null
    if (preview && !previews) return null
    val tag = item.optString("tag_name")
    val prefix = "oml/signed-v"
    if (!tag.startsWith(prefix)) return null
    val version = tag.removePrefix(prefix)
    if (wrNumber(version) == null) return null
    val name = "Omalauncher-OML-$version-arm64-v8a.apk"
    val url = "https://github.com/$REPO/releases/download/$tag/$name"
    val assets = item.optJSONArray("assets") ?: return null
    val asset = (0 until assets.length()).mapNotNull { assets.optJSONObject(it) }.singleOrNull {
        it.optString("name") == name
    } ?: return null
    if (asset.optString("state") != "uploaded" || asset.optString("browser_download_url") != url) return null
    val bytes = asset.optLong("size")
    if (bytes !in 1..MAX_APK) return null
    val hash = digestPattern.matchEntire(asset.optString("digest"))?.groupValues?.get(1) ?: return null
    return WrRelease(version, (item.opt("body") as? String).orEmpty().trim(), url, bytes, hash, preview)
}

internal fun interface WrTransport {
    fun open(url: String): InputStream
}

internal object GitHubTransport : WrTransport {
    override fun open(url: String): InputStream {
        var next = URL(url)
        repeat(5) {
            require(next.protocol == "https" && next.port == -1 && next.userInfo == null &&
                next.host in setOf("api.github.com", "github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com"))
            val connection = openHttp(next.toString(), 10_000, 30_000) as HttpsURLConnection
            var transferred = false
            try {
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.setRequestProperty("User-Agent", "OmalauncherWR")
                when (connection.responseCode) {
                    200 -> {
                        val input = connection.inputStream
                        transferred = true
                        return object : FilterInputStream(input) {
                            override fun close() {
                                try {
                                    super.close()
                                } finally {
                                    connection.disconnect()
                                }
                            }
                        }
                    }
                    301, 302, 303, 307, 308 -> next = URL(next, connection.getHeaderField("Location") ?: throw IOException())
                    else -> throw IOException("GitHub HTTP ${connection.responseCode}")
                }
            } finally {
                if (!transferred) connection.disconnect()
            }
        }
        throw IOException("Too many redirects")
    }
}

internal fun WrTransport.findRelease(current: String, previews: Boolean): WrRelease? {
    var best: WrRelease? = null
    var bestNumber = wrNumber(current) ?: return null
    for (page in 1..10) {
        val response = open(if (page == 1) WR_FEED else "$WR_FEED&page=$page").use { input ->
            val out = ByteArrayOutputStream()
            val block = ByteArray(16384)
            while (true) {
                val n = input.read(block)
                if (n < 0) break
                if (out.size() + n > 8 * 1024 * 1024) throw IOException("Oversized feed")
                out.write(block, 0, n)
            }
            JSONArray(out.toString("UTF-8"))
        }
        for (i in 0 until response.length()) {
            val release = parseRelease(response.optJSONObject(i) ?: continue, previews) ?: continue
            val number = wrNumber(release.version) ?: continue
            if (LauncherUpdates.compareVersions(number, bestNumber) > 0) {
                best = release
                bestNumber = number
            }
        }
        if (response.length() < 100) return best
    }
    throw IOException("Release feed too large")
}

internal fun WrRelease.verifyStream(input: InputStream, output: OutputStream?, progress: (Int) -> Unit) {
    val sha = MessageDigest.getInstance("SHA-256")
    val block = ByteArray(65536)
    var total = 0L
    var last = 0
    while (true) {
        val count = input.read(block)
        if (count < 0) break
        total += count
        require(total <= bytes)
        sha.update(block, 0, count)
        output?.write(block, 0, count)
        val percent = (total * 100 / bytes).toInt()
        if (percent > last) {
            last = percent
            progress(percent)
        }
    }
    require(total == bytes && sha.digest().hex() == digest)
}
