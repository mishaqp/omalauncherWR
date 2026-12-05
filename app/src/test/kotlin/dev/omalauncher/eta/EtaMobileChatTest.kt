package dev.omalauncher.eta

import dev.omalauncher.widgets.KwgtCaptureImage
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaMobileChatTest {
    @Test fun typical431DpControlsKeepTheirLabelsAndAllowLargerTextToUseIcons() {
        assertFalse(etaCompactChatControls(431f, 1f))
        assertTrue(etaCompactChatControls(320f, 1f))
        assertTrue(etaCompactChatControls(431f, 1.3f))
        assertEquals("qwen4-max", etaCompactModelName("qwen4-max(qwen-subscription)"))
        assertEquals("gpt-6.1-terra", etaCompactModelName("gpt-6.1-terra"))
    }

    @Test fun capturesHaveShortDisplayTitlesWithoutTouchingOtherHistory() {
        assertEquals("172", etaCaptureConversationTarget("Выполни omalauncher kwgt capture 172 --series"))
        assertEquals("sukuna-face.owl", etaCaptureConversationTarget("Запусти /usr/local/bin/omalauncher kwgt capture sukuna-face.owl"))
        assertEquals("current", etaCaptureConversationTarget("Сними `omalauncher kwgt capture current`"))
        assertNull(etaCaptureConversationTarget("Настрой музыку"))
        assertNull(etaCaptureConversationTarget("omalauncher kwgt capture-next"))
    }

    @Test fun darkAndMonochromeAreIndependentAndHaveReadableText() {
        assertFalse(EtaChatAppearance().dark(systemDark = true))
        assertTrue(EtaChatAppearance(EtaChatTheme.Dark).dark(systemDark = false))
        assertTrue(EtaChatAppearance(EtaChatTheme.System).dark(systemDark = true))
        assertFalse(EtaChatAppearance(EtaChatTheme.System, monochrome = true).dark(systemDark = false))
        assertEquals(etaLightColors, etaChatPalette(dark = false, monochrome = false))
        for (dark in listOf(false, true)) {
            val palette = etaChatPalette(dark, monochrome = true)
            for (shade in listOf(palette.background, palette.surface, palette.input, palette.bubble, palette.accent, palette.danger)) {
                assertEquals(shade and 255, shade ushr 8 and 255)
                assertEquals(shade and 255, shade ushr 16 and 255)
            }
            assertTrue(etaContrast(palette.text, palette.background) > 7)
            assertTrue(etaContrast(palette.secondary, palette.raised) > 4.5)
            assertTrue(etaContrast(palette.onAccent, palette.accent) > 4.5)
        }
    }

    @Test fun realCaptureResultUsesItsImagesAndCanOnlyCompareTheSameSurface() {
        val first = parse(captureReceipt("1", label = "before"))
        val second = parse(captureReceipt("2", label = "after"))
        assertEquals(25, first.observed)
        assertEquals(KwgtCaptureImage.Widget, first.closeUp.kind)
        assertTrue(first.canCompareTo(second))
        assertFalse(first.canCompareTo(second.copy(id = 157)))
        assertFalse(first.canCompareTo(second.copy(screen = "cover")))
        assertFalse(first.canCompareTo(first))
        assertFalse(first.canCompareTo(second.copy(atMs = first.atMs - 1)))
        assertEquals(8, parse(captureReceipt("3", observed = 8)).observed)
    }

    @Test fun toolOutputCannotPointTheImageViewerAtArbitraryFiles() {
        val valid = captureReceipt("3")
        val text = "Output:\n$valid\n"
        assertNull(etaCaptureEvidence("cat /tmp/arbitrary", text))
        assertNull(etaCaptureEvidence(COMMAND, text.replace("/run/user/0/omalauncher-kwgt-live-3/home.png", "/root/private.png")))
        assertNull(etaCaptureEvidence(COMMAND, text.replace("omalauncher-kwgt-live-3/series.png", "omalauncher-kwgt-live-4/series.png")))
        assertNull(etaCaptureEvidence(COMMAND, text.replace("\"widthPx\":1120", "\"widthPx\":99999")))
        assertNull(etaCaptureEvidence(COMMAND, text.replace("\"missedSamples\":0", "\"missedSamples\":5")))
        assertEquals(3, parse(valid).images.size)
    }

    private fun parse(json: JSONObject) = checkNotNull(etaCaptureEvidence(COMMAND, "Output:\n$json\n"))

    private companion object {
        const val COMMAND = "omalauncher kwgt capture 172 --series"
    }
}

internal fun captureReceipt(suffix: String, label: String = "before", observed: Int = 25): JSONObject {
    val root = "/run/user/0/omalauncher-kwgt-live-$suffix"
    val images = JSONObject()
    for (image in KwgtCaptureImage.entries) images.put(image.key, JSONObject()
        .put("path", "$root/${image.filename}").put("widthPx", 1120).put("heightPx", 800).put("bytes", 124_000))
    return JSONObject().put("source", "launcher_window").put("captureStatus", if (observed == 25) "complete" else "partial")
        .put("mode", "series").put("screen", "main").put("page", -1).put("id", 172).put("face", "sukuna-face.owl").put("label", label)
        .put("capturedAtEpochMs", 1_800_000_000_000L).put("plannedSamples", 25).put("missedSamples", 25 - observed)
        .put("samples", JSONArray(List(observed) { JSONObject().put("slot", it) })).put("images", images)
}
