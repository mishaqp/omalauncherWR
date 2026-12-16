package dev.omalauncher.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HyprContentTest {
    @Test fun siteNamesBecomeSecureUrls() {
        assertEquals("https://example.com", hyprWebUrl(" example.com "))
        assertEquals("https://example.com:8443/path?q=1#here", hyprWebUrl("HTTPS://example.com:8443/path?q=1#here"))
        assertEquals("https://xn--e1afmkfd.xn--p1ai", hyprWebUrl("пример.рф"))
    }

    @Test fun rejectUnsafeOrAmbiguousNavigation() {
        for (text in listOf(
            "", "//host", "http://example.org", "file:///etc/hosts", "content://local/file", "data:text/html,test",
            "javascript:alert(1)", "https://user:pass@example.com", "example.com:65536", "bad host", "x\\@example.org",
            "example.org\n.evil", "https:///", "example.com/" + "a".repeat(2050),
        )) assertNull(text, hyprWebUrl(text))
    }

    @Test fun foldersKeepSelectionOrderAndBoundStoredContent() {
        assertEquals(listOf("b/.A", "a/.B"), hyprFolderComponents("b/.A,a/.B,b/.A,"))
        assertEquals(24, hyprFolderComponents((1..33).joinToString(",") { "org.example$it/.Main" }).size)
        assertEquals(emptyList<String>(), hyprFolderComponents("folder:1234"))
    }
}
