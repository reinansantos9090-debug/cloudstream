package com.lagradost.cloudstream3.roku

import org.junit.Assert.*
import org.junit.Test

class RokuMediaCompatibilityTest {
    @Test fun nativeFormats() {
        assertEquals("hls", RokuMediaCompatibility.format("https://media.example.org/live.m3u8?a=1", "VIDEO"))
        assertEquals("dash", RokuMediaCompatibility.format("https://media.example.org/live.mpd", "VIDEO"))
        assertEquals("mp4", RokuMediaCompatibility.format("https://media.example.org/video/123", "VIDEO"))
        assertEquals("mkv", RokuMediaCompatibility.format("https://media.example.org/video.mkv", "VIDEO"))
        assertNull(RokuMediaCompatibility.format("https://media.example.org/video", "TORRENT"))
        assertNull(RokuMediaCompatibility.format("https://media.example.org/index.html", "VIDEO"))
        assertEquals("mp4", RokuMediaCompatibility.format("https://media.example.org/play.php?id=1", "VIDEO"))
        assertNull(RokuMediaCompatibility.format("https://media.example.org/manifest.json", "VIDEO"))
    }

    @Test fun ordinaryHeadersAndNoCredentials() {
        val media = "https://media.example.org/video.mp4"
        assertEquals(listOf("user-agent: ExamplePlayer", "referer: https://example.org/video"),
            RokuMediaCompatibility.headers(linkedMapOf("User-Agent" to "ExamplePlayer", "Referer" to "https://example.org/video"), media))
        assertNull(RokuMediaCompatibility.headers(mapOf("Authorization" to "secret"), media))
        assertNull(RokuMediaCompatibility.headers(mapOf("Cookie" to "secret"), media))
        assertNull(RokuMediaCompatibility.headers(mapOf("Referer" to "https://example.org/?session=secret"), media))
        assertNull(RokuMediaCompatibility.headers(mapOf("User-Agent" to "test\r\nCookie: secret"), media))
        assertNull(RokuMediaCompatibility.headers(mapOf("User-Agent" to "test"), "http://media.example.org/video.mp4"))
        assertEquals(emptyList<String>(), RokuMediaCompatibility.headers(emptyMap(), "http://media.example.org/video.mp4"))
    }

    @Test fun urlValidation() {
        assertEquals("", RokuMediaCompatibility.url("https://127.0.0.1/video"))
        assertEquals("", RokuMediaCompatibility.url("https://device.local/video"))
        assertEquals("", RokuMediaCompatibility.url("https://user:password@media.example.org/video"))
        assertEquals("", RokuMediaCompatibility.url("magnet:?xt=test", true))
        assertEquals("http://media.example.org/video", RokuMediaCompatibility.url("http://media.example.org/video", true))
    }
}
