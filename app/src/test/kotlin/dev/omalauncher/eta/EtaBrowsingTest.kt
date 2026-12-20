package dev.omalauncher.eta

import java.net.InetAddress
import org.junit.Assert.*
import org.junit.Test

class EtaBrowsingTest {
    private val domain = "https://docs.example.org"
    private val profile = EtaConfig("private-key", "same")
    private val public = InetAddress.getByName("8.8.8.8")

    @Test fun onlyOrdinaryHttpsOriginsCanOpen() {
        assertEquals("docs.example.org", etaBrowserUri("$domain/path?lang=de#chapter")?.host)
        for (blocked in listOf(
            "http://example.org", "https://name:password@example.org/", "https://host@docs.example.org",
            "file:///data/data/foo", "content://docs.example.org", "data:text/html", "intent://x",
            "javascript:alert(1)", "https://127.1", "https://127.0.0.1", "https://0177.0.0.1",
            "https://[::1]", "https://localhost.", "https://foo.local", "https://a.internal",
            "https://foo.localhost", "https://host", "$domain:444/test", "$domain\\@evil.com/",
            "https://x%2Eexample.com", "$domain/a\u200b", "$domain/a\n", "$domain/" + "a".repeat(4096),
        )) assertNull(blocked, etaBrowserUri(blocked))
    }

    @Test fun anyNonPublicDnsResultStopsTheWholeNavigation() {
        val url = requireNotNull(etaBrowserUri(domain))
        assertTrue(etaPublicBrowserHost(url) { arrayOf(public) })
        assertFalse(etaPublicBrowserHost(url) { emptyArray() })
        assertFalse(etaPublicBrowserHost(url) { throw java.net.UnknownHostException() })
        for (local in listOf("127.0.0.1", "0.0.0.0", "224.0.0.1", "10.1.1.1", "172.20.1.2",
            "100.72.0.1", "192.168.3.4", "169.254.169.254", "198.18.0.1", "::1", "fd00::1",
            "fe80::a", "::ffff:127.0.0.1", "2002:7f00:1::", "64:ff9b::a00:1")) {
            assertFalse(local, etaPublicBrowserHost(url) { arrayOf(public, InetAddress.getByName(local)) })
        }
        assertTrue(etaPublicBrowserHost(url) { arrayOf(InetAddress.getByName("2606:4700:4700::1111")) })
    }

    @Test fun pageResourcesCannotCrossTheSelectedOriginOrSubmitFormsInTheBackground() {
        var requests = 0
        fun allowed(address: String, method: String = "GET", origin: String? = "docs.example.org") =
            etaBrowserRequest(address, method, origin) {
                requests++
                arrayOf(public)
            }
        assertFalse(allowed(domain, "POST"))
        assertFalse(allowed(domain, origin = null))
        assertFalse(allowed("https://docs.example.org.attacker.net/"))
        assertFalse(allowed("file:///data/local/file"))
        assertFalse(allowed("https://not-same.org/"))
        assertEquals(0, requests)
        assertTrue(allowed("$domain/a?q=read"))
        assertEquals(1, requests)
        assertFalse(etaBrowserRequest(domain, "GET", "docs.example.org") { arrayOf(InetAddress.getLoopbackAddress()) })
    }

    @Test fun onlyVisibleLinksFromTheLastFinishedReplyAreOffered() {
        val history = listOf(EtaMessage("user", "$domain/user"),
            EtaMessage("assistant", "$domain/old"), EtaMessage("user", "question"))
        assertTrue(etaBrowserLinks(history, listOf(profile)).isEmpty())
        val reply = EtaMessage("assistant", "[help]($domain/docs) $domain/docs $domain/private-key https://host/",
            providerMessage = "$domain/hidden")
        assertEquals(listOf("$domain/docs"), etaBrowserLinks(history + reply, listOf(profile)))
    }

    @Test fun onlyTheReviewedFragmentGoesIntoTheAttachment() {
        val fragment = "text from the page"
        val file = requireNotNull(etaBrowserAttachment(fragment, listOf(profile)))
        assertTrue(fragment in file.content)
        assertFalse(file.content.contains(domain))
        assertFalse(file.content.contains(profile.apiKey))
        for (invalid in listOf("", " ", profile.apiKey, "a\u0000b", "x\u202e", "x".repeat(12_001))) {
            assertNull(etaBrowserAttachment(invalid, listOf(profile)))
        }
    }
}
