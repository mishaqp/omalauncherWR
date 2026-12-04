package dev.omalauncher.eta

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaReferenceContinuationTest {
    private val source = EtaAttachment.Image("workouts.jpg", byteArrayOf(-1, -40, -1, -39))
    private val original = EtaMessage("user", "Создай новый рабочий стол как на картинке, используй OWL и KWGT", attachmentNames = listOf(source.name))

    @Test fun keepsTheReferenceForTheActualFollowUpsWithoutAddingItToUnrelatedRequests() {
        for (text in listOf("продолжай", "и kwgt тоже используй", "не останавливайся и сделай уже", "пока не закончишь не останавливайся")) {
            assertTrue(text, etaShouldReuseImage(text, original, listOf(source), null))
        }
        assertTrue(etaShouldReuseImage("Сделай экран по этой картинке", null, listOf(source), null))
        assertFalse(etaShouldReuseImage("Продолжай", EtaMessage("user", "Открой календарь"), listOf(source), null))
        assertFalse(etaShouldReuseImage("Открой календарь", original, listOf(source), null))
        assertFalse(etaShouldReuseImage("Продолжай", original, listOf(source), false))
        assertTrue(etaShouldReuseImage("Добавь круг", original, listOf(source), true))
        assertFalse(etaShouldReuseImage("Продолжай", original, emptyList(), true))
    }

    @Test fun continuationRequiresActualImageAndUnchangedCreationIntent() {
        val read = call("owl_list")
        val ask = answer("Пришлите, пожалуйста, картинку ещё раз.")
        val history = listOf(original, read, result(true), ask)
        assertTrue(etaConfirmHomeContinuation(history, "пока не закончишь не останавливайся", true))
        assertTrue(etaConfirmHomeContinuation(history, "", true))
        assertFalse(etaConfirmHomeContinuation(history, "Продолжай", false))
        assertFalse(etaConfirmHomeContinuation(history, "Открой календарь", true))
        assertFalse(etaConfirmHomeContinuation(history + EtaMessage("user", "Открой календарь"), "Продолжай", true))
        assertFalse(etaConfirmHomeContinuation(listOf(original, answer("Вот справочная информация.")), "", true))
    }

    @Test fun priorMutationFailureAndInterruptedToolCallsNeverAuthorizeAutomaticRecovery() {
        for (history in listOf(
            listOf(original, call("owl_write"), result(true), answer("Сделано.")),
            listOf(original, call("kwgt_begin"), result(false), answer("Не получилось.")),
            listOf(original, call("owl_list"), result(false), answer("Не получилось.")),
            listOf(original, call("owl_list")),
            listOf(original, call("arch_run"), result(true)),
            listOf(original, EtaMessage("assistant", "No saved wire data")),
        )) assertFalse(etaConfirmHomeContinuation(history, "Доделай", true))
    }

    private fun call(tool: String): EtaMessage {
        val fn = JSONObject().put("name", tool).put("arguments", "{}")
        val raw = JSONObject().put("role", "assistant").put("tool_calls", JSONArray().put(JSONObject().put("id", "inspect").put("function", fn)))
        return EtaMessage("assistant", "", raw.toString(), EtaProviderId.CODEX)
    }

    private fun result(ok: Boolean): EtaMessage = EtaMessage("tool", JSONObject().put("ok", ok).toString(),
        JSONObject().put("role", "tool").put("tool_call_id", "inspect").toString(), EtaProviderId.CODEX)

    private fun answer(text: String): EtaMessage = EtaMessage("assistant", text,
        JSONObject().put("role", "assistant").put("content", text).toString(), EtaProviderId.CODEX)
}
