package dev.omalauncher

import dev.omalauncher.widgets.lang.sha256Hex
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class WrFeedTest {
    private val current = "1.22.0-oml.66"
    private val next = "$current.1"
    private val apk = ByteArray(300_000) { it.toByte() }

    private fun item(version: String = next, preview: Boolean = true): JSONObject {
        val tag = "oml/signed-v$version"
        val name = "Omalauncher-OML-$version-arm64-v8a.apk"
        val asset = JSONObject().put("name", name).put("state", "uploaded")
            .put("browser_download_url", "https://github.com/mishaqp/omalauncherWR/releases/download/$tag/$name")
            .put("size", apk.size).put("digest", "sha256:${sha256Hex(apk)}")
        return JSONObject().put("tag_name", tag).put("assets", JSONArray().put(asset))
            .put("draft", false).put("prerelease", preview).put("body", "Changes")
    }

    private fun pick(vararg items: JSONObject, preview: Boolean = true, from: String = current) =
        WrTransport { JSONArray(items.toList()).toString().byteInputStream() }.findRelease(from, preview)

    @Test fun comparesNumericWrPartsAcrossUpstreamReleases() {
        val stable = item(next, false)
        val upcoming = item("$current.10")
        assertEquals("$current.10", pick(upcoming, item("$current.2"), stable)?.version)
        assertEquals(next, pick(upcoming, stable, preview = false)?.version)
        assertEquals("Changes", pick(stable)?.notes)
        assertNull(pick(upcoming, preview = false))
        assertNull(pick(item("1.29.0-oml.65")))
        assertNull(pick(stable, from = next))
        assertNull(pick(item(), from = "1.22.0"))
        assertNull(pick(item("1.22.0-oml.66.01"), item("1.22.0-oml.67-dev"), item("1.22.1")))
    }

    @Test fun upgradesAcrossTheMajorOmalauncherVersion() {
        val previous = "1.22.0-oml.67.2"
        val release = "2.0.0-oml.68"
        assertEquals(release, pick(item(release), item(previous), from = previous)?.version)
        assertNull(pick(item(previous), from = release))
        assertNull(pick(item(release), preview = false, from = previous))
    }

    @Test fun offersWr70OnlyOnThePreviewChannelAndAcceptsTheWrCodeInsteadOfTheUpstreamCode() {
        val previous = "2.0.0-oml.69"
        val release = "2.1.0-oml.70"
        val candidates = arrayOf(item("2.1.0", false), item(previous), item(release))
        val found = requireNotNull(pick(*candidates, from = previous))
        assertEquals(release, found.version)
        assertNull(pick(*candidates, from = previous, preview = false))
        assertNull(pick(*candidates, from = release))
        val installed = WrIdentity(WR_PACKAGE, previous, 207, "4931507fc0ecbdb00ccad796988d319f0ab0944599f7b568953cf93d29863d50")
        found.checkIdentity(installed, installed.copy(name = release, code = 208), false)
        assertThrows(IllegalArgumentException::class.java) {
            found.checkIdentity(installed, installed.copy(name = release, code = 60), false)
        }
    }

    @Test fun findsAnUpdateBehindAnotherPageOfUnrelatedProducts() {
        val calls = mutableListOf<String>()
        val source = WrTransport { url ->
            calls.add(url)
            val page = JSONArray()
            if (calls.size == 1) repeat(100) { page.put(JSONObject().put("draft", true)) }
            else page.put(item())
            page.toString().byteInputStream()
        }
        assertEquals(next, source.findRelease(current, true)?.version)
        assertEquals(listOf(WR_FEED, "$WR_FEED&page=2"), calls)
    }

    @Test fun rejectsDraftsWrongAssetsMissingDigestAndOffSiteLinks() {
        assertNull(pick(item().put("draft", true), item().put("tag_name", "v$next")))
        for ((key, value) in listOf(
            "digest" to "", "digest" to "sha1:123", "size" to 0, "size" to 999_999_999,
            "state" to "deleted", "browser_download_url" to "https://example.com/file.apk",
            "name" to "Omalauncher-OML-$next-x86_64.apk",
        )) {
            val release = item()
            release.getJSONArray("assets").getJSONObject(0).put(key, value)
            assertNull(key, pick(release))
        }
        val duplicate = item()
        duplicate.getJSONArray("assets").apply { put(get(0)) }
        assertNull(pick(duplicate))
    }

    @Test fun countsActualBytesAndRejectsChangedTruncatedOrOversizedDownloads() {
        val release = requireNotNull(pick(item()))
        val out = ByteArrayOutputStream()
        val progress = mutableListOf<Int>()
        release.verifyStream(apk.inputStream(), out) { progress.add(it) }
        assertArrayEquals(apk, out.toByteArray())
        assertTrue(progress.size > 1 && progress.zipWithNext().all { it.first < it.second })
        assertEquals(100, progress.last())
        for (invalid in listOf(apk.copyOf(apk.size + 1), apk.copyOf(apk.size - 1), apk.clone().also { it[7] = 0 })) {
            assertThrows(IllegalArgumentException::class.java) {
                release.verifyStream(invalid.inputStream(), null) {}
            }
        }
    }

    @Test fun requiresInstalledAndPinnedSignerPackageVersionAndIncreasingCode() {
        val release = requireNotNull(pick(item()))
        val installed = WrIdentity(WR_PACKAGE, current, 201, "4931507fc0ecbdb00ccad796988d319f0ab0944599f7b568953cf93d29863d50")
        val update = installed.copy(name = next, code = 202)
        release.checkIdentity(installed, update, false)
        for (invalid in listOf(
            update.copy(signer = "other"), update.copy(id = "dev.omalauncher"),
            update.copy(code = 201), update.copy(code = 1), update.copy(name = "$current.2"),
        )) {
            assertThrows(IllegalArgumentException::class.java) { release.checkIdentity(installed, invalid, false) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            release.checkIdentity(installed.copy(signer = "test"), update.copy(signer = "test"), false)
        }
    }
}
