package dev.omalauncher.ui.home

import java.net.IDN
import java.net.URI
import java.net.URISyntaxException

internal const val HYPR_FOLDER_LIMIT = 24

internal fun hyprFolderComponents(value: String): List<String> =
    value.take(8192).splitToSequence(',').filter { '/' in it }.distinct().take(HYPR_FOLDER_LIMIT).toList()

internal fun hyprWebUrl(raw: String): String? {
    val text = raw.trim()
    if (text.isEmpty() || text.length > 2048 || text.any { it.isISOControl() || it.isWhitespace() || it == '\\' }) return null
    val link = if (text.startsWith("https://", true)) text.drop(8) else text
    val authority = link.takeWhile { it != '/' && it != '?' && it != '#' }
    if (authority.isEmpty() || '@' in authority || authority.endsWith(':')) return null
    return try {
        val ascii = if (authority.startsWith('[')) authority else {
            val host = authority.substringBefore(':')
            IDN.toASCII(host, IDN.USE_STD3_ASCII_RULES) + authority.drop(host.length)
        }
        val url = "https://" + ascii + link.drop(authority.length)
        val uri = URI(url).parseServerAuthority()
        url.takeIf { uri.host != null && (uri.port == -1 || uri.port in 1..65535) && it.length <= 2048 }
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: URISyntaxException) {
        null
    }
}
