package dev.omalauncher.eta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

class EtaIntegrationTest {
    @Test fun etaIsAnInternalScreenWithNoStandaloneEntryPoint() {
        val android = "http://schemas.android.com/apk/res/android"
        val manifest = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        val activities = manifest.getElementsByTagName("activity")
        val eta = (0 until activities.length).map { activities.item(it) as Element }
            .single { it.getAttributeNS(android, "name") == ".eta.EtaChatActivity" }
        assertEquals("false", eta.getAttributeNS(android, "exported"))
        assertEquals(0, eta.getElementsByTagName("intent-filter").length)
        assertFalse((0 until activities.length).map { (activities.item(it) as Element).getAttributeNS(android, "name") }
            .any { it.contains("AionUi", ignoreCase = true) })
    }

    @Test fun embeddedChatHasNoWebRuntimeOrAccountGate() {
        val entry = File("src/main/kotlin/dev/omalauncher/eta/EtaChatActivity.kt").readText()
        assertTrue(entry.contains("EtaChatScreen("))
        assertFalse(entry.contains("WebView"))
        assertFalse(entry.contains("Aion"))
        assertFalse(File("src/main/assets/aionui/bundle.zip").exists())
    }
}
