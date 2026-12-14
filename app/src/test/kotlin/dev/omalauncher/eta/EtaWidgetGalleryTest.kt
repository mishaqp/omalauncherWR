package dev.omalauncher.eta

import dev.omalauncher.eta.vendor.AgentLoop
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaWidgetGalleryTest {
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
        assertEquals(listOf(file, picture), etaResumeFiles(listOf(file, picture), listOf(old)).items)
        assertEquals(listOf(old), etaResumeFiles(emptyList(), listOf(old)).items)
    }

    @Test fun comparisonAccountsForColorAndSpatialLayoutAndValidatesCrop() {
        val left = etaVisualSample(48, 48, null) { x, _ -> if (x < 24) 0xff0000 else 0 }
        val mirror = etaVisualSample(48, 48, null) { x, _ -> if (x >= 24) 0xff0000 else 0 }
        val yellow = etaVisualSample(48, 48, null) { x, _ -> if (x < 24) 0xffff00 else 0 }
        val region = etaGalleryCrop(JSONArray("[500,0,1000,500]"))
        val cropped = etaVisualSample(96, 96, region) { x, y -> if (x in 48..71 && y < 48) 0xff0000 else 0 }
        assertEquals(0, left.distance(cropped))
        assertTrue(left.distance(mirror) > 0)
        assertTrue(left.distance(yellow) > 0)
        assertTrue(left.details().toString().contains("#ff0000", true))
        for (bad in listOf("[0,1,1,1]", "[-1,0,100,100]", "[0,0,2000,300]", "[0,0,2]", "[0,0,4.2,9]")) {
            assertTrue(runCatching { etaGalleryCrop(JSONArray(bad)) }.isFailure)
        }
    }

    @Test fun galleryAcceptsOnlyBoundedDistinctProviderIdsAndCurrentImages() {
        val token = "b".repeat(32)
        fun request() = JSONObject().put("provider_ids", JSONArray().put(token))
        assertEquals(listOf(token), etaGalleryQuery(request(), 0).ids)
        assertEquals(0, etaGalleryQuery(request().put("reference", 1), 1).reference)
        for (bad in listOf(request().put("reference", 1), request().put("crop", JSONArray("[0,0,10,10]")),
                request().put("path", "/etc/file"), request().put("provider_ids", JSONArray().put(token).put(token)),
                request().put("provider_ids", JSONArray((1..9).map { it.toString().padStart(32,'0') })))) {
            assertTrue(runCatching { etaGalleryQuery(bad, 0) }.isFailure)
        }
    }

    @Test fun androidOnlyToolsDoNotAdvertiseCopiesOrMutateTheRegularChatSchema() {
        val properties = JSONObject()
        for (key in listOf("widget_id", "slot", "panels", "wallpaper_image", "moves")) properties.put(key, JSONObject())
        val page = EtaToolSpec("home_page", "Copy OWL widgets", JSONObject().put("properties", properties))
        val tools = etaAndroidOnlySpecs(listOf(page, page.copy(name = "arch_run")))
        val restricted = tools.single()
        assertEquals("home_page", restricted.name)
        assertEquals(setOf("wallpaper_image", "moves"), restricted.parameters.getJSONObject("properties").keys().asSequence().toSet())
        assertFalse("OWL" in restricted.description)
        assertEquals(5, properties.length())
    }

    @Test fun androidOnlyDisallowsShellWritesAndCopiesYetAllowsMoves() {
        for (name in listOf("owl_write","arch_run","arch_write_file","arch_install_package","new_unknown_tool")) {
            assertFalse(etaAndroidOnlyAllows(name, JSONObject()))
        }
        assertTrue(etaAndroidOnlyAllows("android_widgets", JSONObject().put("action", "apply")))
        assertTrue(etaAndroidOnlyAllows("widget_gallery", JSONObject()))
        assertTrue(etaAndroidOnlyAllows("home_page", JSONObject().put("moves", JSONArray())))
        assertFalse(etaAndroidOnlyAllows("home_page", JSONObject().put("slot", "now").put("widget_id", 1)))
    }

    @Test fun toolImagesReachOnlyNextVisionRoundAndNeverTheSavedConversation() = runBlocking {
        for (provider in listOf(EtaProviderId.DEEPSEEK, EtaProviderId.CUSTOM)) {
            val module = object : EtaTools {
                override val specs = listOf(EtaToolSpec("widget_gallery", "gallery", JSONObject()))
                override suspend fun execute(name: String, arguments: JSONObject): EtaToolResult =
                    EtaToolResult("colors", image = EtaAttachment.Image("tiles.jpg", byteArrayOf(-1,-40,1,-1,-39)).takeIf { arguments.has("send") })
            }
            val transcript = mutableListOf<String>()
            val loop = AgentLoop(JSONArray().put(JSONObject("""{"role":"user","content":"show"}""")), module, provider, { n, messages, _ ->
                assertEquals(n == 2 && provider != EtaProviderId.DEEPSEEK, messages.toString().contains("data:image/"))
                if (n < 3) {
                    val fn = JSONObject().put("name","widget_gallery").put("arguments",if (n == 1) """{"send":true}""" else "{}")
                    JSONObject().put("role","assistant").put("finish_reason","tool_calls").put("tool_calls",
                        JSONArray().put(JSONObject().put("id","c"+n).put("type","function").put("function",fn)))
                } else JSONObject("""{"role":"assistant","content":"ok","finish_reason":"stop"}""")
            }, { rows -> transcript.addAll(rows.map { it.providerMessage.orEmpty() + it.text }) }, {})
            assertEquals("ok",loop.run())
            assertFalse(transcript.joinToString().contains("data:image/"))
        }
    }
}
