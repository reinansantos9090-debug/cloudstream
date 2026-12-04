package com.lagradost.cloudstream3.roku

import java.net.URI
import java.util.Locale

/**
 * Direct playback only. A provider must opt into casting through its existing API.
 * Do not forward credentials, cookies, DRM, private URLs or arbitrary headers.
 */
internal object RokuMediaCompatibility {
    private val safeHeaders = setOf("accept", "accept-language", "user-agent", "referer", "origin")
    private val label = Regex("[a-zA-Z0-9-]{1,64}")
    private val privateSuffixes = listOf(".local", ".localhost", ".internal", ".lan", ".home", ".test", ".invalid")

    fun url(value: String?, allowHttp: Boolean = false): String {
        if (value.isNullOrBlank() || value.length > 4096 || value.any { it.isWhitespace() || it.isISOControl() }) return ""
        val uri = runCatching { URI(value) }.getOrNull() ?: return ""
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "https" && !(allowHttp && scheme == "http")) return ""
        val host = uri.host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return ""
        if (uri.userInfo != null || uri.fragment != null || !host.contains('.') ||
            host.matches(Regex("[0-9.]+")) || host.contains(':') || privateSuffixes.any(host::endsWith)) return ""
        return value
    }

    // Null means the source needs unsupported or potentially sensitive headers.
    // Never silently discard a required header, invent a Referer, or alter auth.
    fun headers(values: Map<String, String>, mediaUrl: String): List<String>? {
        if (values.size > 12) return null
        val result = linkedMapOf<String, String>()
        for ((rawName, value) in values) {
            val name = rawName.lowercase(Locale.ROOT)
            if (!label.matches(rawName) || name !in safeHeaders || value.length > 1024 ||
                value.any { it.isISOControl() } || name in result) return null
            if (name == "referer" || name == "origin") {
                val parsed = runCatching { URI(value) }.getOrNull() ?: return null
                // Do not transmit session IDs or signed credentials embedded in a referring URL.
                if (url(value, allowHttp = true).isEmpty() || parsed.rawQuery != null) return null
                if (name == "origin" && !parsed.rawPath.isNullOrEmpty() && parsed.rawPath != "/") return null
            }
            if (value.isNotBlank()) result[name] = value
        }
        if (result.isNotEmpty() && !mediaUrl.startsWith("https://", ignoreCase = true)) return null
        return result.map { (name, value) -> "$name: $value" }
    }

    fun format(url: String, kind: String): String? {
        val path = runCatching { URI(url).path.orEmpty().lowercase(Locale.ROOT) }.getOrDefault("")
        return when (kind) {
            "M3U8" -> "hls"
            "DASH" -> "dash"
            "VIDEO" -> when {
                path.endsWith(".m3u8") -> "hls"
                path.endsWith(".mpd") -> "dash"
                path.endsWith(".mkv") -> "mkv"
                path.endsWith(".mp4") || path.endsWith(".m4v") || path.endsWith(".mov") -> "mp4"
                // Many video add-ons return extensionless HTTP endpoints.
                path.substringAfterLast('/').substringAfterLast('.', "") in setOf("php", "aspx", "ashx", "cgi", "jsp", "do") -> "mp4"
                path.substringAfterLast('/').contains('.') -> null
                else -> "mp4"
            }
            else -> null
        }
    }
}
