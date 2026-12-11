package dev.omalauncher.eta

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaConsoleOptionsTest {
    private val session = "48f499fa-a064-4d12-83b8-d6f943ffc8a7"
    private val frames = mutableListOf<JSONObject>()

    @Test fun favoriteKeepsTheEffectiveOptionsAndCannotRequestAnUnavailableSpeed() {
        val standard = EtaConsoleChoice("default", "Standard")
        val fast = EtaConsoleChoice("priority", "Fast")
        val low = EtaConsoleChoice("low", "Low")
        val offer = EtaConsoleModelOptions("model-a", "Model A", listOf(low), listOf(standard, fast))
        val current = EtaConsoleSettings(offer.id, low.id, standard.id)
        val catalogue = EtaConsoleCatalogue(listOf(offer), current)
        val settings = checkNotNull(catalogue.favoriteSettings(EtaConsoleSettings(speed = fast.id)))
        assertEquals(current.copy(speed = fast.id), settings)
        val favorites = listOf(EtaConsoleFavorite(EtaConsoleAgent.Codex, settings), EtaConsoleFavorite(EtaConsoleAgent.Qwen, current))
        assertEquals(favorites, decodeEtaConsoleFavorites(encodeEtaConsoleFavorites(favorites + favorites)))
        val restricted = catalogue.copy(models = listOf(offer.copy(speed = listOf(standard))))
        assertFalse(restricted.contains(settings))
        assertNull(restricted.favoriteSettings(settings))
    }

    @Test fun codexReadsItsOwnCatalogueWithoutStartingAConversation() {
        val protocol = EtaLocalCodexProtocol { frames += JSONObject(it) }
        protocol.openOptions("/root/widgets", null)
        reply(protocol, "{}")
        assertEquals("config/read", method())
        assertEquals("/root/widgets", params().getString("cwd"))
        reply(protocol, """{"config":{"model":"gpt-6.2-sol","model_reasoning_effort":"medium","service_tier":null}}""")
        assertEquals("model/list", method())
        val catalogue = (reply(protocol, codexModels()).single() as EtaLocalCodexEvent.Options).catalogue
        assertFalse(frames.any { it.optString("method").startsWith("thread/") })
        assertEquals(EtaConsoleSettings("gpt-6.2-sol", "medium", "default"), catalogue.current)
        val model = catalogue.models.single()
        assertEquals(true, model.imageInput)
        assertEquals(listOf("low", "medium", "ultra"), model.reasoning.map { it.id })
        assertEquals(listOf("default", "priority"), model.speed.map { it.id })
        assertEquals("Fast", model.speed.last().name)
    }

    @Test fun codexSendsExplicitOptionsWithoutWaitingForTheCatalogueAgain() {
        val protocol = codexReady()
        protocol.configuredTurn("Hello", emptyList(), EtaConsoleSettings("gpt-6.2-sol", "ultra", "priority"))
        assertEquals("turn/start", method())
        val turn = frames.last().getInt("id")
        assertEquals(EtaLocalCodexEvent.TurnSent, protocol.turnWritten(turn))
        assertNull(protocol.turnWritten(turn))
        assertFalse(frames.any { it.optString("method") == "model/list" })
        assertEquals("gpt-6.2-sol", params().getString("model"))
        assertEquals("ultra", params().getString("effort"))
        assertEquals("priority", params().getString("serviceTier"))
        assertEquals("Hello", params().getJSONArray("input").getJSONObject(0).getString("text"))
    }

    @Test fun aRejectedCodexSettingNeverSendsTheRequestAgainWithAnotherSetting() {
        val protocol = codexReady()
        protocol.configuredTurn("Keep my settings", emptyList(), EtaConsoleSettings("old-model", "medium", "priority"))
        assertEquals("turn/start", method())
        assertEquals("old-model", params().getString("model"))
        val id = frames.last().getInt("id")
        val events = protocol.read("""{"id":$id,"error":{"code":-32602,"data":{"codexErrorInfo":"modelNotFound"}}}""")
        assertEquals(listOf(EtaLocalCodexEvent.TurnSent, EtaLocalCodexEvent.Failed("turn_failed", EtaDiagnosticsIssue.Options)), events)
        assertEquals(1, frames.count { it.optString("method") == "turn/start" })
    }

    @Test fun aModelSwitchUsesItsCachedDefaultWithoutWaitingForAnotherCatalogue() {
        val protocol = codexReady()
        val selected = EtaConsoleModelOptions("another-model", "Another model", defaultReasoning = "low")
        val catalogue = EtaConsoleCatalogue(listOf(selected), EtaConsoleSettings("gpt-6.2-sol", "medium", "priority"))
        protocol.configuredTurn("Hello", emptyList(), EtaConsoleSettings("another-model"), catalogue)
        assertEquals("turn/start", method())
        assertEquals("another-model", params().getString("model"))
        assertEquals("low", params().getString("effort"))
        assertFalse(frames.any { it.optString("method") == "model/list" })
    }

    @Test fun anUncachedModelSwitchChecksItsDefaultBeforeSendingIt() {
        val protocol = codexReady()
        protocol.configuredTurn("Hello", emptyList(), EtaConsoleSettings("another-model"))
        assertEquals("model/list", method())
        assertNull(protocol.turnWritten(frames.last().getInt("id")))
        reply(protocol, """{"data":[{"model":"another-model","defaultReasoningEffort":"low",
            "supportedReasoningEfforts":[{"reasoningEffort":"low"}]}]}""")
        assertEquals("turn/start", method())
        assertEquals(EtaLocalCodexEvent.TurnSent, protocol.turnWritten(frames.last().getInt("id")))
        assertEquals("low", params().getString("effort"))
    }

    @Test fun aThreadMissingItsModelPreservesItsEffortAndTierWhenChoosingTheCatalogueDefault() {
        val menu = EtaLocalCodexProtocol { frames += JSONObject(it) }
        menu.openOptions("/root", null)
        reply(menu, "{}")
        reply(menu, """{"config":{"model":"configured-elsewhere"}}""")
        val catalogue = (reply(menu, codexModels()).single() as EtaLocalCodexEvent.Options).catalogue

        val protocol = EtaLocalCodexProtocol { frames += JSONObject(it) }
        protocol.open(null, "/root", "")
        reply(protocol, "{}")
        reply(protocol, """{"thread":{"id":"$session"},"reasoningEffort":"low","serviceTier":"priority"}""")
        protocol.configuredTurn("Keep my defaults", emptyList(), EtaConsoleSettings("gpt-6.2-sol"), catalogue)
        assertEquals("turn/start", method())
        assertEquals("gpt-6.2-sol", params().getString("model"))
        assertFalse(params().has("effort"))
        assertFalse(params().has("serviceTier"))
    }

    @Test fun aCachedConflictChecksTheActualThreadModelAndSendsOnlyAfterConfirmation() {
        val protocol = codexReady()
        val low = EtaConsoleChoice("low", "Low")
        val ultra = EtaConsoleChoice("ultra", "Ultra")
        val cache = EtaConsoleCatalogue(listOf(
            EtaConsoleModelOptions("ui-default", "Menu default", reasoning = listOf(ultra)),
            EtaConsoleModelOptions("gpt-6.2-sol", "Thread model", reasoning = listOf(low)),
        ), EtaConsoleSettings("ui-default"))
        protocol.configuredTurn("Hello", emptyList(), EtaConsoleSettings(reasoning = "ultra"), cache)
        assertEquals("model/list", method())
        assertFalse(frames.any { it.optString("method") == "turn/start" })
        val refreshed = (reply(protocol, codexModels()).single() as EtaLocalCodexEvent.Options).catalogue
        assertEquals("turn/start", method())
        assertEquals("ultra", params().getString("effort"))
        assertFalse(params().has("model"))
        assertEquals(1, frames.count { it.optString("method") == "turn/start" })
        val reopened = codexReady()
        reopened.configuredTurn("Next message", emptyList(), EtaConsoleSettings(reasoning = "ultra"), refreshed)
        assertEquals("turn/start", method())
        assertEquals(1, frames.count { it.optString("method") == "model/list" })
    }

    @Test fun aSettingMissingFromBothCataloguesNeverSubmitsTheUserPrompt() {
        val protocol = codexReady()
        val cache = EtaConsoleCatalogue(listOf(EtaConsoleModelOptions("gpt-6.2-sol", "Thread model")),
            EtaConsoleSettings("gpt-6.2-sol"))
        protocol.configuredTurn("Keep my settings", emptyList(), EtaConsoleSettings(speed = "removed-tier"), cache)
        assertEquals("model/list", method())
        assertEquals(listOf(EtaLocalCodexEvent.Failed("options_unavailable")), reply(protocol, codexModels()))
        assertFalse(frames.any { it.optString("method") == "turn/start" })
    }

    @Test fun mikaCodexKeepsTheWorkshopPermissionsAndSendsOnlyTheSelectedEffort() {
        val protocol = EtaLocalCodexProtocol(workshopOnly = true) { frames += JSONObject(it) }
        protocol.open(null, "/root", "", false, false)
        reply(protocol, "{}")
        assertEquals("read-only", params().getString("sandbox"))
        assertEquals("never", params().getString("approvalPolicy"))
        assertTrue(params().getBoolean("ephemeral"))
        reply(protocol, """{"thread":{"id":"$session"},"model":"gpt-6.2-sol","approvalPolicy":"never","sandbox":{"type":"readOnly"}}""")
        val request = etaArchRequest(session, "codex", "Hello", reasoning = "ultra")!!
        protocol.configuredTurn(request.prompt, request.attachments, request.settings)
        assertEquals("model/list", method())
        reply(protocol, codexModels())
        assertEquals("turn/start", method())
        assertEquals("ultra", params().getString("effort"))
        assertFalse(params().has("model"))
        assertFalse(params().has("serviceTier"))
    }

    @Test fun mikaCodexDoesNotSendThePromptIfItsCurrentModelNoLongerOffersTheSavedEffort() {
        val protocol = codexReady(workshopOnly = true)
        val request = etaArchRequest(session, "codex", "Do not send yet", reasoning = "xhigh")!!
        protocol.configuredTurn(request.prompt, request.attachments, request.settings)
        assertEquals(listOf(EtaLocalCodexEvent.Failed("options_unavailable")), reply(protocol, codexModels()))
        assertFalse(frames.any { it.optString("method") == "turn/start" })
    }

    @Test fun mikaQwenReadsSessionReasoningEvenWhenTheAgentDoesNotReportItsModelName() {
        val protocol = EtaQwenProtocol { frames += JSONObject(it) }
        protocol.openOptions("/root", null)
        qwenInitialized(protocol)
        val response = """{"sessionId":"$session","configOptions":[
            {"id":"reasoning_effort","category":"thought_level","type":"select","currentValue":"medium",
             "options":[{"value":"medium","name":"Medium"},{"value":"high","name":"High"}]}]}"""
        val catalogue = (reply(protocol, response).single() as EtaLocalCodexEvent.Options).catalogue
        assertNull(catalogue.current.model)
        assertEquals(listOf("medium", "high"), catalogue.etaArchReasoningLevels())
        assertFalse(frames.any { it.optString("method") == "session/prompt" })
    }

    @Test fun mikaQwenSetsReasoningWithoutChangingTheModelAndWaitsForItsReceipt() {
        val protocol = EtaQwenProtocol { frames += JSONObject(it) }
        protocol.open(null, "/root", "", false, false)
        qwenInitialized(protocol)
        reply(protocol, qwenOptions("qwen4-max", "medium"))
        val request = etaArchRequest(session, "qwen", "Look into this", reasoning = "high")!!
        protocol.configuredTurn(request.prompt, request.attachments, request.settings)
        assertEquals("session/set_config_option", method())
        assertEquals("reasoning_effort", params().getString("configId"))
        assertEquals("high", params().getString("value"))
        assertFalse(frames.any { it.optString("method") == "session/prompt" })
        reply(protocol, qwenOptions("qwen4-max", "high"))
        assertEquals("session/prompt", method())
        assertEquals("Look into this", params().getJSONArray("prompt").getJSONObject(0).getString("text"))
    }

    @Test fun qwenInspectsTheSelectedModelInTheSeparateOptionsSession() {
        val protocol = EtaQwenProtocol { frames += JSONObject(it) }
        protocol.openOptions("/root/widgets", "qwen4-max")
        qwenInitialized(protocol, images = true)
        reply(protocol, qwenOptions(active = "qwen3.8-flash", effort = "low"))
        assertEquals("session/set_config_option", method())
        assertEquals("model", params().getString("configId"))
        assertEquals("qwen4-max", params().getString("value"))
        val catalogue = (reply(protocol, qwenOptions(active = "qwen4-max", effort = "medium")).single() as EtaLocalCodexEvent.Options).catalogue
        assertEquals(EtaConsoleSettings("qwen4-max", "medium"), catalogue.current)
        assertEquals(true, catalogue.imageInput)
        assertEquals(listOf("qwen4-max", "qwen3.8-flash"), catalogue.models.map { it.id })
        assertEquals(listOf("medium", "high"), catalogue.model(null)?.reasoning?.map { it.id })
        assertTrue(catalogue.model(null)?.speed?.isEmpty() == true)
        assertFalse(frames.any { it.optString("method") == "session/prompt" })
    }

    @Test fun qwenWaitsForModelAndReasoningReceiptsBeforePrompting() {
        val protocol = EtaQwenProtocol { frames += JSONObject(it) }
        protocol.open(null, "/root", "", false, false)
        qwenInitialized(protocol)
        assertEquals(listOf(EtaLocalCodexEvent.Ready(session, "qwen3.8-flash", EtaQwenSessionOpen.New)),
            reply(protocol, qwenOptions("qwen3.8-flash", "low")))
        protocol.configuredTurn("Hello", emptyList(), EtaConsoleSettings("qwen4-max", "high"))
        assertEquals("model", params().getString("configId"))
        reply(protocol, qwenOptions("qwen4-max", "medium"))
        assertEquals("reasoning_effort", params().getString("configId"))
        assertEquals("high", params().getString("value"))
        assertFalse(frames.any { it.optString("method") == "session/prompt" })
        reply(protocol, qwenOptions("qwen4-max", "high"))
        assertEquals("session/prompt", method())
        assertEquals("Hello", params().getJSONArray("prompt").getJSONObject(0).getString("text"))
    }

    @Test fun qwenDoesNotPromptWhenItReportsItDidNotApplyTheSelection() {
        val protocol = EtaQwenProtocol { frames += JSONObject(it) }
        protocol.open(null, "/root", "", false, false)
        qwenInitialized(protocol)
        reply(protocol, qwenOptions("qwen4-max", "medium"))
        protocol.configuredTurn("Do not send yet", emptyList(), EtaConsoleSettings("qwen4-max", "high"))
        assertEquals(listOf(EtaLocalCodexEvent.Failed("options_unavailable")), reply(protocol, qwenOptions("qwen4-max", "medium")))
        assertFalse(frames.any { it.optString("method") == "session/prompt" })
    }

    @Test fun qwenRejectsAStaleCurrentEffortIfTheSessionNoLongerOffersIt() {
        val protocol = EtaQwenProtocol { frames += JSONObject(it) }
        protocol.open(null, "/root", "", false, false)
        qwenInitialized(protocol)
        reply(protocol, qwenOptions("qwen4-max", "low"))
        val request = etaArchRequest(session, "qwen", "Do not send yet", reasoning = "low")!!
        val failure = runCatching { protocol.configuredTurn(request.prompt, request.attachments, request.settings) }
            .exceptionOrNull() as EtaLocalCodexFailure
        assertEquals("options_unavailable", failure.reason)
        assertFalse(frames.any { it.optString("method") == "session/prompt" })
    }

    @Test fun qwenDoesNotTreatAnAckWithoutFreshOptionsAsAnAppliedReset() {
        val protocol = EtaQwenProtocol { frames += JSONObject(it) }
        protocol.open(null, "/root", "", false, false)
        qwenInitialized(protocol)
        reply(protocol, qwenOptions("qwen4-max", "high", allowReset = true))
        val request = etaArchRequest(session, "qwen", "Do not send yet", reasoning = "default")!!
        protocol.configuredTurn(request.prompt, request.attachments, request.settings)
        assertEquals("session/set_config_option", method())
        assertEquals(listOf(EtaLocalCodexEvent.Failed("options_unavailable")), reply(protocol, "{}"))
        assertFalse(frames.any { it.optString("method") == "session/prompt" })
    }

    private fun codexReady(workshopOnly: Boolean = false): EtaLocalCodexProtocol {
        val protocol = EtaLocalCodexProtocol(workshopOnly = workshopOnly) { frames += JSONObject(it) }
        protocol.open(null, "/root", "", false, false)
        reply(protocol, "{}")
        reply(protocol, """{"thread":{"id":"$session"},"model":"gpt-6.2-sol","reasoningEffort":"medium",
            "approvalPolicy":"never","sandbox":{"type":"readOnly"}}""")
        return protocol
    }

    private fun method() = frames.last().getString("method")
    private fun params() = frames.last().getJSONObject("params")
    private fun reply(protocol: EtaConsoleProtocol, result: String): List<EtaLocalCodexEvent> {
        val id = frames.last().getInt("id")
        return protocol.read("""{"jsonrpc":"2.0","id":$id,"result":$result}""")
    }

    private fun qwenInitialized(protocol: EtaQwenProtocol, images: Boolean = false) {
        reply(protocol, """{"protocolVersion":1,"agentCapabilities":{"loadSession":true,"promptCapabilities":{"image":$images}}}""")
        assertEquals("session/new", method())
    }

    private fun codexModels() =
        """{"data":[{"model":"gpt-6.2-sol","displayName":"GPT-6.2-Sol","isDefault":true,
            "defaultReasoningEffort":"medium","serviceTiers":[{"id":"priority","name":"Fast","description":"2x speed, increased usage"}],
            "inputModalities":["text","image"],
            "supportedReasoningEfforts":[{"reasoningEffort":"low"},{"reasoningEffort":"medium"},{"reasoningEffort":"ultra"}]}]}"""

    private fun qwenOptions(active: String, effort: String, allowReset: Boolean = false): String {
        val reset = if (allowReset) """,{"value":"default","name":"Default"}""" else ""
        return """{"sessionId":"$session","configOptions":[
        {"id":"model","category":"model","type":"select","currentValue":"$active",
          "options":[{"value":"qwen4-max","name":"Qwen4 Max"},{"value":"qwen3.8-flash","name":"Qwen3.8 Flash"}]},
        {"id":"reasoning_effort","category":"thought_level","type":"select","currentValue":"$effort",
          "options":[{"value":"medium","name":"Medium"},{"value":"high","name":"High"}$reset]}]}"""
    }
}
