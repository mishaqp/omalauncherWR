package dev.omalauncher.eta

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element

class EtaActivityManifestTest {
    @Test fun onlyAndroidCanBindTheEtaQuickSettingsShortcut() {
        val android = "http://schemas.android.com/apk/res/android"
        val manifest = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        val services = manifest.getElementsByTagName("service")
        val tile = (0 until services.length).map { services.item(it) as Element }
            .single { it.getAttributeNS(android, "name") == ".eta.EtaTileService" }
        assertEquals("true", tile.getAttributeNS(android, "exported"))
        assertEquals("android.permission.BIND_QUICK_SETTINGS_TILE", tile.getAttributeNS(android, "permission"))
        assertEquals("@string/eta_surface_name", tile.getAttributeNS(android, "label"))
        assertEquals("", tile.getAttributeNS(android, "foregroundServiceType"))
        val actions = tile.getElementsByTagName("action")
        assertEquals(1, actions.length)
        assertEquals("android.service.quicksettings.action.QS_TILE", (actions.item(0) as Element).getAttributeNS(android, "name"))
        val metadata = tile.getElementsByTagName("meta-data")
        val activeTile = (0 until metadata.length).map { metadata.item(it) as Element }
            .single { it.getAttributeNS(android, "name") == "android.service.quicksettings.ACTIVE_TILE" }
        assertEquals("true", activeTile.getAttributeNS(android, "value"))
    }

    @Test
    fun etaHasOnePrivateRecentTaskSeparateFromHome() {
        val android = "http://schemas.android.com/apk/res/android"
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val manifest = factory.newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        val elements = manifest.getElementsByTagName("activity")
        val activities = (0 until elements.length).map { elements.item(it) as Element }
        val eta = activities.single { it.getAttributeNS(android, "name") == ".eta.EtaChatActivity" }
        val home = activities.single { it.getAttributeNS(android, "name") == ".MainActivity" }

        assertEquals("true", eta.getAttributeNS(android, "enableOnBackInvokedCallback"))
        assertEquals("true", home.getAttributeNS(android, "enableOnBackInvokedCallback"))
        assertEquals("false", eta.getAttributeNS(android, "exported"))
        assertEquals("false", eta.getAttributeNS(android, "excludeFromRecents"))
        assertEquals("singleTask", eta.getAttributeNS(android, "launchMode"))
        assertEquals("\${applicationId}.eta", eta.getAttributeNS(android, "taskAffinity"))
        assertEquals("@string/eta_chat_title", eta.getAttributeNS(android, "label"))
        assertEquals(0, eta.getElementsByTagName("intent-filter").length)
        assertEquals("true", home.getAttributeNS(android, "excludeFromRecents"))
    }
}
