package dev.omalauncher.eta

import dev.omalauncher.linux.ScreenApp
import dev.omalauncher.linux.ScreenCommandsTest.FakeScreen
import dev.omalauncher.linux.ScreenControl
import dev.omalauncher.linux.ScreenNode
import dev.omalauncher.linux.ScreenRange
import dev.omalauncher.linux.ScreenView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaAndroidObservationTest {
    private val app = ScreenApp("example.editor", "Notes")
    private val phone = FakeScreen(app)
    private var service: ScreenControl = phone
    private val session = EtaAndroidScreen()
    private var allowed = true
    private var trusted = true
    private var duringConsent: () -> Unit = {}
    private val sample = ScreenNode("Text", "Private", "", "body", listOf(0, 0, 100, 100))

    private fun args() = JSONObject().put("package", app.pkg)
    private suspend fun call(name: String, data: JSONObject) =
        session.execute(name, data, service, "dev.omalauncher.oml", false, { allowed }, { trusted }) { target, _ ->
            assertEquals(app, target)
            duringConsent()
            true
        }

    private suspend fun read(find: String? = null): JSONObject {
        val result = call(ANDROID_READ, args().putOpt("find", find))
        assertFalse(result.text, result.isError)
        return JSONObject(result.text)
    }

    private fun action(frame: JSONObject, op: String, vararg values: String) = args().put("frame", frame.getString("frame"))
        .put("action", op).put("args", JSONArray(values.toList()))

    @Test fun lookupFindsControlsBeyondTheUsualCutAndRestrictsNodeIds() = runBlocking {
        phone.extra = List(280) { sample.copy(text = "private".repeat(26)) } +
            sample.copy(role = "Button", text = "Save", click = true, res = "persist")
        assertTrue(read().getBoolean("cut"))
        val result = read("persist")
        assertEquals(1, result.getJSONArray("nodes").length())
        val id = result.getJSONArray("nodes").getJSONObject(0).getInt("id")
        assertEquals(id, result.getJSONObject("controls").getJSONArray("tap").getInt(0))
        assertFalse(result.toString().contains("private"))
        assertTrue(call(ANDROID_ACTION, action(result, "tap", "0")).isError)
        assertTrue(phone.done.isEmpty())
        val refreshed = read("save")
        assertFalse(call(ANDROID_ACTION, action(refreshed, "tap", id.toString())).isError)
        assertEquals(listOf("tap $id"), phone.done)
    }

    @Test fun searchesCannotBecomeTheBaseOfADeltaOrHideAmbiguity() = runBlocking {
        phone.extra = listOf(sample.copy(text = "Send"), sample.copy(text = "Send later", click = true, disabled = true))
        val found = read("send")
        assertEquals(3, found.getInt("matches"))
        assertEquals(2, found.getInt("exact"))
        assertEquals(1, found.getJSONObject("controls").getJSONArray("tap").length())
        val full = call(ANDROID_READ, args().put("since", found.getString("frame")))
        assertFalse(JSONObject(full.text).has("since"))
        assertEquals(0, read("missing").getInt("matches"))
        assertTrue(call(ANDROID_READ, args().put("find", "send").put("since", "x")).isError)
        assertTrue(call(ANDROID_READ, args().put("find", " ")).isError)
    }

    @Test fun lateNavigationCanMatchWithoutReturningPrivateDataOrReplaying() = runBlocking {
        var readsAfterTap = 0
        service = object : ScreenControl by phone {
            override suspend fun read(): ScreenView? {
                if (phone.done.isNotEmpty() && ++readsAfterTap >= 2) phone.extra = listOf(sample)
                return phone.read()
            }
        }
        val request = action(read(), "tap", "0").put("expect", "Private")
        val response = call(ANDROID_ACTION, request)
        val check = JSONObject(response.text).getJSONObject("check")
        assertEquals("visible", check.getString("condition"))
        assertEquals("not_observed", check.getString("before"))
        assertEquals("matched", check.getString("state"))
        assertFalse(response.text.contains("Private"))
        assertTrue(call(ANDROID_ACTION, request).isError)
        assertEquals(listOf("tap 0"), phone.done)
    }

    @Test fun checkActualFieldAndSliderInsteadOfAnUnrelatedUiChange() = runBlocking {
        val bar = sample.copy(range = ScreenRange(0f, 10f, 1f))
        phone.extra = listOf(bar)
        service = object : ScreenControl by phone {
            override suspend fun read(): ScreenView? {
                val view = phone.read() ?: return null
                if (phone.done.isEmpty()) return view
                return view.copy(nodes = view.nodes.map { if (it.edit) it.copy(text = "Draft") else it })
            }
        }
        val text = call(ANDROID_ACTION, action(read(), "fill", "Draft"))
        assertEquals("matched", JSONObject(text.text).getJSONObject("check").getString("state"))
        assertFalse(text.text.contains("Draft"))
        val slider = call(ANDROID_ACTION, action(read(), "set", "2", "7"))
        val receipt = JSONObject(slider.text)
        assertEquals("not_observed", receipt.getJSONObject("check").getString("state"))
        assertEquals("read_and_replan", receipt.getString("next"))
        assertEquals(listOf("fill Draft", "set 2 7.0"), phone.done)
    }

    @Test fun staleTargetsGetFreshReadGuidanceOnlyWhileStillAuthorized() = runBlocking {
        val first = action(read(), "tap", "0")
        duringConsent = { phone.extra = listOf(sample) }
        val stale = call(ANDROID_ACTION, first)
        assertTrue(stale.isError)
        assertEquals("not_dispatched", JSONObject(stale.text).getString("status"))
        assertEquals("read_and_replan", JSONObject(stale.text).getString("next"))
        val second = action(read(), "tap", "0")
        duringConsent = { allowed = false }
        val revoked = call(ANDROID_ACTION, second)
        assertTrue(revoked.isError)
        assertFalse(revoked.text.contains("read_and_replan"))
        assertTrue(phone.done.isEmpty())
    }

    @Test fun oneTimeConsentAndRevocationNeverAuthorizeAnExtraReadOrCheck() = runBlocking {
        trusted = false
        val one = call(ANDROID_ACTION, action(read(), "tap", "0").put("expect", "Send"))
        assertFalse(JSONObject(one.text).has("check"))
        trusted = true
        service = object : ScreenControl by phone {
            override suspend fun read() = phone.read().also { if (phone.done.size == 2) allowed = false }
        }
        val revoked = call(ANDROID_ACTION, action(read(), "tap", "0").put("expect", "Send"))
        val result = JSONObject(revoked.text)
        assertFalse(result.has("check") || result.has("observation"))
        assertEquals("stop", result.getString("next"))
        assertEquals(2, phone.done.size)
    }

    @Test fun changedFocusOrIncompleteSearchCannotDirectTypingToAnotherField() = runBlocking {
        val search = read("Send")
        assertTrue(call(ANDROID_ACTION, action(search, "fill", "draft")).isError)
        val request = action(read(), "type", "draft")
        duringConsent = { phone.focusedId = 0 }
        val denied = call(ANDROID_ACTION, request)
        assertTrue(denied.isError)
        assertTrue(phone.done.isEmpty())
    }

    @Test fun rejectedPackageConsumesTheSingleUseActionFrame() = runBlocking {
        val request = action(read(), "tap", "0")
        val rejected = JSONObject(request.toString()).put("package", "com.android.settings")
        assertTrue(call(ANDROID_ACTION, rejected).isError)
        assertTrue(call(ANDROID_ACTION, request).isError)
        assertTrue(phone.done.isEmpty())
    }

    @Test fun changingTheClickableAncestorInvalidatesTheTarget() = runBlocking {
        phone.extra = listOf(
            sample.copy(text = "First", click = true),
            sample.copy(text = "Second", click = true, parent = 2),
            sample.copy(parent = 2),
        )
        val request = action(read(), "tap", "4")
        duringConsent = { phone.extra = phone.extra.dropLast(1) + sample.copy(parent = 3) }
        val result = call(ANDROID_ACTION, request)
        assertTrue(result.isError)
        assertEquals("not_dispatched", JSONObject(result.text).getString("status"))
        assertTrue(phone.done.isEmpty())
    }

    @Test fun lockDuringFinalForegroundCheckBlocksDispatch() = runBlocking {
        var targetChecked = false
        service = object : ScreenControl by phone {
            override fun nodeApp(id: Int) = phone.nodeApp(id).also { targetChecked = true }
            override suspend fun foreground() = phone.app.also { if (targetChecked) phone.lockedNow = true }
        }
        val request = action(read(), "tap", "0")
        assertTrue(call(ANDROID_ACTION, request).isError)
        assertTrue(targetChecked)
        assertTrue(phone.done.isEmpty())
    }

    @Test fun cancelledObservationCannotAuthorizeAnotherDispatch() = runBlocking {
        val observing = CompletableDeferred<Unit>()
        service = object : ScreenControl by phone {
            override suspend fun read(): ScreenView? {
                if (phone.done.isEmpty()) return phone.read()
                observing.complete(Unit)
                return CompletableDeferred<ScreenView?>().await()
            }
        }
        val request = action(read(), "tap", "0")
        val pending = async { call(ANDROID_ACTION, request) }
        withTimeout(5_000L) { observing.await() }
        pending.cancelAndJoin()
        assertTrue(call(ANDROID_ACTION, request).isError)
        assertEquals(listOf("tap 0"), phone.done)
    }
}
