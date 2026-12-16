package dev.omalauncher.eta

import dev.omalauncher.eta.vendor.AgentLoop
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaImageDetailsTest {
    @Test fun directDeepSeekSendsMeasurementsOnlyAndDoesNotMutateTheQueue() {
        val image = EtaAttachment.Image("launcher.jpg", byteArrayOf(-1,-40,1,-1,-39))
        val note = EtaAttachment.Text("note.txt","more")
        val incoming = listOf(image, note)
        val message = etaImageRequest("go",incoming,EtaProviderId.DEEPSEEK) { "red at top" }
        assertFalse(message.toString().contains("data:image/"))
        assertTrue(message.getString("content").contains("red at top"))
        assertTrue(message.getString("content").contains("more"))
        assertSame(image, incoming.first())
        val open = etaImageRequest("go",incoming,EtaProviderId.CUSTOM) { error("no local fallback") }
        assertTrue(open.toString().contains("data:image/jpeg"))
    }

    @Test fun resumeKeepsFilesAddedToAnInterruptedChatInPlaceOfAnOldReference() {
        val file = EtaAttachment.Text("other.toml","new")
        val old = EtaAttachment.Image("old.jpg", byteArrayOf())
        val picture = EtaAttachment.Image("launcher.jpg", byteArrayOf())
        val rows = listOf(EtaMessage("user", "Check", attachmentNames = listOf(old.name), imageAttachmentNames = listOf(old.name)))
        fun continued(files: List<EtaAttachment>) =
            etaDraftFiles(EtaDraft(attachments = files), rows, listOf(old), interrupted = true, canAttachImages = true)
        assertEquals(listOf(file, picture), continued(listOf(file, picture)).items)
        assertEquals(listOf(old), continued(emptyList()).items)
    }

    @Test fun homeCaptureWaitsForThePickerToDismissAndStopsIfTheChatCloses() = runBlocking {
        var attempts = 0
        assertTrue(awaitEtaCaptureFocus({ true }, { ++attempts == 2 }))
        assertEquals(2, attempts)
        var visible = true
        assertFalse(awaitEtaCaptureFocus({ visible }, { visible = false; false }))
        assertFalse(awaitEtaCaptureFocus({ false }, { error("Do not capture from another chat") }))
    }

    @Test fun visualToolsAreReportedAsPreviewsRatherThanWrites() {
        assertEquals(EtaToolCategory.Preview, etaApiToolCategory("home_capture").category)
    }

    @Test fun localAnalysisPreservesGeometryAndHandlesSmallImages() {
        val data = etaImageDetails(1, 2) { x, y ->
            assertEquals(0, x)
            if (y == 0) 0xff0000 else 0
        }
        assertEquals(50, data.getInt("aspect_x100"))
        assertEquals(16, data.getJSONArray("brightness_dark_to_light").length())
        val palette = data.getJSONArray("palette")
        assertEquals(2, palette.length())
        assertEquals("#ff0000", palette.getJSONObject(0).getString("rgb"))
        assertEquals(128, palette.getJSONObject(0).getInt("samples"))
    }

    @Test fun toolImagesReachOnlyNextVisionRoundAndNeverTheSavedConversation() = runBlocking {
        for (provider in listOf(EtaProviderId.DEEPSEEK, EtaProviderId.CUSTOM)) {
            val module = object : EtaTools {
                override val specs = listOf(EtaToolSpec("home_capture", "gallery", JSONObject()))
                override suspend fun execute(name: String, arguments: JSONObject): EtaToolResult =
                    EtaToolResult("colors", image = EtaAttachment.Image("tiles.jpg", byteArrayOf(-1,-40,1,-1,-39)).takeIf { arguments.has("send") })
            }
            val transcript = mutableListOf<String>()
            val loop = AgentLoop(JSONArray().put(JSONObject("""{"role":"user","content":"show"}""")), module, provider, { n, messages, _ ->
                assertEquals(n == 2 && provider != EtaProviderId.DEEPSEEK, messages.toString().contains("data:image/"))
                if (n < 3) {
                    val fn = JSONObject().put("name","home_capture").put("arguments",if (n == 1) """{"send":true}""" else "{}")
                    JSONObject().put("role","assistant").put("finish_reason","tool_calls").put("tool_calls",
                        JSONArray().put(JSONObject().put("id","c"+n).put("type","function").put("function",fn)))
                } else JSONObject("""{"role":"assistant","content":"ok","finish_reason":"stop"}""")
            }, { rows -> transcript.addAll(rows.map { it.providerMessage.orEmpty() + it.text }) }, {})
            assertEquals("ok",loop.run())
            assertFalse(transcript.joinToString().contains("data:image/"))
        }
    }
}
