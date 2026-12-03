package dev.omalauncher.eta

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.*
import org.junit.Test
import org.w3c.dom.Element

class EtaRunServiceTest {
    private val first = EtaLaunchContext.Settings
    private val second = EtaLaunchContext(EtaEntryOrigin.Widget, "a.owl", "main", 3)

    @Test fun finishingBeforeAndroidDeliversTheStartCannotStopTheServicePrematurely() {
        val runs = EtaRunRegistry()
        runs.begin("first", first, "chat-one") {}
        assertEquals("chat-one", runs.finish("first")?.conversationId)
        assertFalse(runs.canStop)
        assertNull(runs.latest)
        assertNull(runs.finish("first"))
        runs.delivered("first")
        assertTrue(runs.canStop)
    }

    @Test fun concurrentAndStaleStopTokensCanOnlyCancelTheirOwnRunOnce() {
        val runs = EtaRunRegistry()
        val cancelled = mutableListOf<String>()
        runs.begin("first", first, "one") { cancelled += "first" }
        runs.delivered("first")
        runs.begin("second", second, "two") { cancelled += "second" }
        assertEquals(second, runs.latest?.entry)
        runs.stop("unknown")
        runs.stop("first")
        runs.stop("first")
        assertEquals(listOf("first"), cancelled)
        runs.delivered("second")
        runs.finish("second")
        assertEquals("first", runs.latest?.id)
        runs.stop("second")
        assertEquals(listOf("first"), cancelled)
        assertFalse(runs.canStop)
        runs.finish("first")
        assertTrue(runs.canStop)
    }

    @Test fun rejectedStartAndOutOfOrderCallbacksDoNotReleaseAnotherRun() {
        val runs = EtaRunRegistry()
        runs.begin("first", first, "one") {}
        runs.begin("bad", second, "two") { fail("Rejected start should be discarded") }
        runs.reject("bad")
        runs.delivered("bad")
        assertEquals("one", runs.latest?.conversationId)
        runs.finish("first")
        assertFalse(runs.canStop)
        runs.delivered("first")
        assertTrue(runs.canStop)
    }

    @Test fun rejectedPromotionCancelsOnlyItsRunAndTeardownSkipsPendingReplacement() {
        val runs = EtaRunRegistry()
        val cancelled = mutableListOf<String>()
        runs.begin("first", first, "A") { cancelled += "first" }
        runs.delivered("first")
        runs.begin("refused", second, "B") { cancelled += "refused" }
        runs.begin("pending", second, "C") { cancelled += "pending" }
        runs.promotionRefused("refused")
        assertEquals(listOf("refused"), cancelled)
        runs.finish("refused")
        runs.stopDelivered()
        assertEquals(listOf("refused", "first"), cancelled)
        runs.finish("first")
        assertEquals("pending", runs.latest?.id)
        assertFalse(runs.canStop)
    }

    @Test fun systemServiceIsPrivateAndIndependentOfRecentsTaskRemoval() {
        val ns = "http://schemas.android.com/apk/res/android"
        val manifest = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        val services = manifest.getElementsByTagName("service")
        val item = (0 until services.length).map { services.item(it) as Element }
            .single { it.getAttributeNS(ns, "name") == ".eta.EtaRunService" }
        assertEquals("false", item.getAttributeNS(ns, "exported"))
        assertEquals("false", item.getAttributeNS(ns, "stopWithTask"))
        assertEquals("specialUse", item.getAttributeNS(ns, "foregroundServiceType"))
        val property = item.getElementsByTagName("property").item(0) as Element
        assertEquals("android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE", property.getAttributeNS(ns, "name"))
        assertTrue(property.getAttributeNS(ns, "value").isNotBlank())
    }
}
