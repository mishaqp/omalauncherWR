package dev.omalauncher.eta

import dev.omalauncher.linux.ScreenApp
import dev.omalauncher.linux.ScreenCommands
import dev.omalauncher.linux.ScreenCommandsTest.FakeScreen
import dev.omalauncher.linux.ScreenAnswer
import dev.omalauncher.linux.ScreenNode
import dev.omalauncher.linux.ScreenView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaAndroidScreenTest {
    private val app = ScreenApp("org.example", "Notes")
    private val phone = FakeScreen(app)
    private val session = EtaAndroidScreen()
    private var allowed = true
    private var deny = false
    private var pending: () -> Unit = {}
    private val asks = mutableListOf<String>()
    private fun args() = JSONObject().put("package", app.pkg)
    private suspend fun call(name: String, data: JSONObject = args()) =
        session.execute(name, data, phone, "dev.omalauncher.oml", false, { allowed }) { target, label ->
            assertEquals(app, target)
            asks += label
            pending()
            !deny
        }

    private suspend fun move(action: String, vararg values: String): JSONObject {
        val read = call(ANDROID_READ)
        assertFalse(read.text, read.isError)
        return args().put("frame", JSONObject(read.text).getString("frame")).put("action", action).put("args", JSONArray(values.toList()))
    }

    @Test fun classifyOnlyObservedDifferencesWithoutGuessingSuccess() {
        val button = ScreenNode("Button", "Send", "", "send", listOf(0, 0, 55, 60), click = true)
        val view = ScreenView(app, 800, 1280, false, listOf(button))
        fun change(node: ScreenNode) = etaScreenChange(view, view.copy(nodes = listOf(node)))
        assertNull(change(button))
        assertEquals("text", change(button.copy(text = "3:07")))
        assertEquals("text", change(button.copy(desc = "Timer")))
        assertEquals("state", change(button.copy(checked = true, text = "ON")))
        assertEquals("state", change(button.copy(disabled = true)))
        assertEquals("structure", change(button.copy(res = "cancel")))
        assertEquals("structure", change(button.copy(role = "Input")))
        assertEquals("structure", change(button.copy(click = false)))
        assertEquals("layout", change(button.copy(bounds = listOf(2, 2, 52, 62))))
        assertEquals("layout", etaScreenChange(view, view.copy(keyboard = true)))
        assertEquals("partial", etaScreenChange(view, view.copy(cut = true)))
        assertEquals("structure", etaScreenChange(view, view.copy(nodes = emptyList())))
        assertNull(etaScreenChange(view, view.copy(app = ScreenApp("org.other", "Other"))))
    }

    @Test fun observationIsPrivateSingleUseAndRequiresAnAppGrantThroughout() = runBlocking {
        phone.pages = listOf("clock", "private next page", "another value")
        val request = move("scroll", "down")
        suspend fun action(data: JSONObject, trusted: () -> Boolean) = session.execute(
            ANDROID_ACTION, data, phone, "dev.omalauncher.oml", false, { allowed }, trusted,
        ) { _, _ -> true }
        val result = action(request) { true }
        val receipt = JSONObject(result.text)
        assertEquals("changed", receipt.getString("observation"))
        assertEquals("text", receipt.getString("change"))
        assertFalse(result.text.contains("private") || result.text.contains("send"))
        assertTrue(action(request) { true }.isError)
        var calls = 0
        val second = action(move("scroll", "down")) { ++calls == 1 }
        assertFalse(JSONObject(second.text).has("observation"))
        assertFalse(JSONObject(second.text).has("change"))
    }

    @Test fun aTextOnlyChangeStillBlocksStaleInput() = runBlocking {
        phone.pages = listOf("10:32", "10:33")
        val request = move("tap", "0")
        pending = { phone.page++ }
        assertTrue(call(ANDROID_ACTION, request).isError)
        assertTrue(phone.done.isEmpty())
    }

    @Test fun oneReadOneActionAndNoReplay() = runBlocking {
        val request = move("tap", "0")
        assertFalse(call(ANDROID_ACTION, request).isError)
        assertTrue(call(ANDROID_ACTION, request).isError)
        assertEquals(listOf("tap 0"), phone.done)
        assertEquals(2, asks.size)
        assertTrue(asks.last().contains("Send"))
        val guard = EtaToolLoopGuard()
        val key = etaCallKey(ANDROID_ACTION, request)
        guard.receipt(key, ANDROID_ACTION, JSONObject().put("ok", true))
        assertEquals("ALREADY_EXECUTED", guard.replayCode(key, ANDROID_ACTION))
        guard.receipt("x", ANDROID_ACTION, null)
        assertEquals("OUTCOME_UNKNOWN", guard.replayCode("y", ANDROID_ACTION))
    }

    @Test fun aChangedScreenDuringConsentInvalidatesTheTarget() = runBlocking {
        val request = move("tap", "40", "140")
        pending = { phone.extra = listOf(ScreenNode("Text", "different", "", "", listOf(20, 100, 40, 140))) }
        assertTrue(call(ANDROID_ACTION, request).isError)
        assertTrue(phone.done.isEmpty())
    }

    @Test fun recheckFrameAndGrantAfterTheUserDragsVoice() = runBlocking {
        phone.bubbleRelease = { phone.blank = true; true }
        assertTrue(call(ANDROID_ACTION, move("tap", "0")).isError)
        phone.blank = false
        phone.bubbleRelease = { allowed = false; true }
        assertTrue(call(ANDROID_ACTION, move("swipe", "20", "300", "20", "100")).isError)
        allowed = true
        phone.bubbleRelease = { false }
        val request = move("tap", "10", "20")
        assertTrue(call(ANDROID_ACTION, request).isError)
        phone.bubbleRelease = { true }
        assertTrue(call(ANDROID_ACTION, request).isError)
        assertFalse(call(ANDROID_ACTION, move("tap", "0")).isError)
        assertEquals(listOf("tap 0"), phone.done)
    }

    @Test fun turnDenialBlocksReadsAndMutations() = runBlocking {
        val request = move("type", "Привет")
        deny = true
        assertTrue(call(ANDROID_ACTION, request).isError)
        deny = false
        assertTrue(call(ANDROID_READ).isError)
        assertEquals(2, asks.size)
        assertTrue(phone.done.isEmpty())
    }

    @Test fun inputAndNavigationFollowOnlyTheApprovedTarget() = runBlocking {
        for ((op, args) in listOf("type" to listOf("Привет"), "scroll" to listOf("down"),
            "swipe" to listOf("20", "300", "20", "100"), "back" to emptyList())) {
            assertFalse(call(ANDROID_ACTION, move(op, *args.toTypedArray())).isError)
        }
        assertEquals("type Привет", phone.done.first())
        assertEquals(4, phone.done.size)
        assertEquals(8, asks.size)
    }

    @Test fun revokedPolicyAndNewForegroundAreCheckedAgain() = runBlocking {
        val request = move("hold", "0")
        pending = { allowed = false }
        assertTrue(call(ANDROID_ACTION, request).isError)
        allowed = true
        pending = { phone.app = ScreenApp("other.pkg", "Elsewhere") }
        val result = call(ANDROID_READ)
        assertTrue(result.isError)
        assertFalse(result.text.contains("Send"))
        assertTrue(phone.done.isEmpty())
    }

    @Test fun hiddenLockedVisionAndOwnAppFailClosed() = runBlocking {
        assertTrue(call(ANDROID_IMAGE).isError)
        for (pkg in listOf("com.android.settings", "dev.omalauncher.oml", "com.android.systemui")) {
            assertTrue(call(ANDROID_READ, args().put("package", pkg)).isError)
        }
        phone.lockedNow = true
        assertTrue(call(ANDROID_READ).isError)
        phone.lockedNow = false
        phone.withheld = "Secure"
        assertTrue(call(ANDROID_READ).isError)
        assertTrue(asks.isEmpty())
    }

    @Test fun invalidArgumentsCannotSendAnAction() = runBlocking {
        for (request in listOf("tap" to listOf("-1", "70"), "hold" to listOf("123"), "key" to listOf("paste"),
            "open" to listOf("some.app"), "type" to listOf("ok\u202e"), "scroll" to listOf("to", "anything"))) {
            assertTrue(call(ANDROID_ACTION, move(request.first, *request.second.toTypedArray())).isError)
        }
        assertTrue(phone.done.isEmpty())
    }

    @Test fun profileAndContextGrantsRemainSeparate() {
        for (profile in EtaPrivacyProfile.entries) {
            for (name in etaScreenTools) {
                assertEquals(EtaPrivacyDecision.Confirm, EtaPrivacyPolicy(profile).decision(name, args()))
                assertEquals(EtaPrivacyDecision.Deny, EtaPrivacyPolicy(EtaPrivacyProfile.Custom, setOf(name)).decision(name, args()))
            }
        }
        val noRead = EtaPrivacyPolicy(EtaPrivacyProfile.Custom, setOf(ANDROID_READ, ETA_WINDOW_IMAGE))
        assertFalse(noRead.allowed(ANDROID_IMAGE))
        assertFalse(noRead.allowed(ANDROID_ACTION))
        assertEquals(etaScreenTools, etaScreenSpecs.map { it.name }.toSet())
    }

    @Test fun cancelledRequestReleasesTheGuestQueue() = runBlocking {
        val commands = ScreenCommands(true, { phone }, { ScreenAnswer.Yes }, { _, _ -> null },
            guestApproval = { _, _ -> false })
        val entered = CompletableDeferred<Unit>()
        val pending = async { commands.exclusive { entered.complete(Unit); CompletableDeferred<Unit>().await() } }
        entered.await()
        val guest = async { commands.run(listOf("home")) }
        pending.cancelAndJoin()
        assertTrue(guest.await().text.startsWith("denied:"))
        assertTrue(phone.done.isEmpty())
    }
}
