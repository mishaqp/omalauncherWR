package dev.omalauncher.eta

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.w3c.dom.Element

class EtaRunServiceTest {
    private val first = EtaLaunchContext.Settings
    private val second = EtaLaunchContext(EtaEntryOrigin.Widget, "a.owl", "main", 3)

    @Test fun finishingBeforeAndroidDeliversTheStartCannotStopTheServicePrematurely() = runBlocking {
        val runs = EtaRunRegistry()
        val started = runs.begin("first", first, "chat-one") {}
        assertFalse(started.isCompleted)
        assertEquals("chat-one", runs.finish("first")?.conversationId)
        assertFalse(started.await())
        assertFalse(runs.canStop)
        assertNull(runs.latest)
        assertNull(runs.finish("first"))
        runs.delivered("first")
        assertFalse(started.await())
        assertTrue(runs.canStop)
    }

    @Test fun onlySuccessfulDeliveryAcknowledgesTheMatchingRun() = runBlocking {
        val runs = EtaRunRegistry()
        val one = EtaRunLease(runs.begin("first", first, "one") {}) {}
        val secondStarted = runs.begin("second", second, "two") {}
        runs.delivered("obsolete")
        assertFalse(secondStarted.isCompleted)
        runs.delivered("first")
        assertTrue(one.awaitStarted())
        assertFalse(secondStarted.isCompleted)
        runs.delivered("second")
        assertTrue(secondStarted.await())
    }

    @Test fun concurrentAndStaleStopTokensCanOnlyCancelTheirOwnRunOnce() {
        val runs = EtaRunRegistry()
        val cancelled = mutableListOf<Pair<String, EtaRunStopCause>>()
        runs.begin("first", first, "one") { cancelled += "first" to it }
        runs.delivered("first")
        runs.begin("second", second, "two") { cancelled += "second" to it }
        assertEquals(second, runs.latest?.entry)
        runs.stop("unknown")
        runs.stop("first")
        runs.stop("first")
        assertEquals(listOf("first" to EtaRunStopCause.UserStop), cancelled)
        runs.delivered("second")
        runs.finish("second")
        assertEquals("first", runs.latest?.id)
        runs.stop("second")
        assertEquals(listOf("first" to EtaRunStopCause.UserStop), cancelled)
        assertFalse(runs.canStop)
        runs.finish("first")
        assertTrue(runs.canStop)
    }

    @Test fun rejectedStartAndOutOfOrderCallbacksDoNotReleaseAnotherRun() = runBlocking {
        val runs = EtaRunRegistry()
        val firstStarted = runs.begin("first", first, "one") {}
        val rejected = runs.begin("bad", second, "two") { fail("Rejected start should be discarded") }
        runs.reject("bad")
        runs.delivered("bad")
        assertFalse(rejected.await())
        assertFalse(firstStarted.isCompleted)
        assertEquals("one", runs.latest?.conversationId)
        runs.finish("first")
        assertFalse(runs.canStop)
        runs.delivered("first")
        assertTrue(runs.canStop)
    }

    @Test fun rejectedPromotionAndTeardownReportDistinctCausesAndSkipPendingReplacement() = runBlocking {
        val runs = EtaRunRegistry()
        val cancelled = mutableListOf<Pair<String, EtaRunStopCause>>()
        val firstStarted = runs.begin("first", first, "A") { cancelled += "first" to it }
        runs.delivered("first")
        val refused = runs.begin("refused", second, "B") { cancelled += "refused" to it }
        val pending = runs.begin("pending", second, "C") { cancelled += "pending" to it }
        runs.promotionRefused("refused")
        assertFalse(refused.await())
        assertEquals(listOf("refused" to EtaRunStopCause.PromotionFailed), cancelled)
        runs.finish("refused")
        runs.stopDelivered()
        assertTrue(firstStarted.await())
        assertEquals(listOf("refused" to EtaRunStopCause.PromotionFailed, "first" to EtaRunStopCause.ServiceEnded), cancelled)
        assertFalse(pending.isCompleted)
        runs.finish("first")
        assertEquals("pending", runs.latest?.id)
        assertFalse(runs.canStop)
    }

    @Test fun explicitStopBeforePromotionNeverAcknowledgesProviderStartup() = runBlocking {
        val runs = EtaRunRegistry()
        val cancelled = mutableListOf<EtaRunStopCause>()
        val started = runs.begin("first", first, "A") { cancelled += it }
        runs.stop("first")
        assertFalse(started.await())
        runs.delivered("first")
        runs.stopDelivered()
        assertFalse(started.await())
        assertEquals(listOf(EtaRunStopCause.UserStop), cancelled)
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
