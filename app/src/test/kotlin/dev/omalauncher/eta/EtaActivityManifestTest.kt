package dev.omalauncher.eta

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element

class EtaActivityManifestTest {
    @Test
    fun etaHasOnePrivateRecentTaskSeparateFromHome() {
        val android = "http://schemas.android.com/apk/res/android"
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val manifest = factory.newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        val elements = manifest.getElementsByTagName("activity")
        val activities = (0 until elements.length).map { elements.item(it) as Element }
        val eta = activities.single { it.getAttributeNS(android, "name") == ".eta.EtaChatActivity" }
        val home = activities.single { it.getAttributeNS(android, "name") == ".MainActivity" }

        assertEquals("false", eta.getAttributeNS(android, "exported"))
        assertEquals("false", eta.getAttributeNS(android, "excludeFromRecents"))
        assertEquals("singleTask", eta.getAttributeNS(android, "launchMode"))
        assertEquals("\${applicationId}.eta", eta.getAttributeNS(android, "taskAffinity"))
        assertEquals("@string/eta_chat_title", eta.getAttributeNS(android, "label"))
        assertEquals(0, eta.getElementsByTagName("intent-filter").length)
        assertEquals("true", home.getAttributeNS(android, "excludeFromRecents"))
    }
}
