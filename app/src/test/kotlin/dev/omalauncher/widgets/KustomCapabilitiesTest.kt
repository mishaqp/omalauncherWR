package dev.omalauncher.widgets

import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.bool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

class KustomCapabilitiesTest {
    @get:Rule val files = TemporaryFolder()

    private val found = KustomInstallation(KustomPackageState.ENABLED, "3.82b621115", 382621115)
    private val ready = KustomWidgetCapabilities(true, true, "org.kustom.widget.content", true, notificationListenerListed = null)

    @Test fun packageEvidenceDoesNotClaimPermissionLicenseOrLivePreview() {
        val report = kustomCapabilitiesReport(mapOf(
            KustomProduct.WIDGET to found,
            KustomProduct.LIVE_WALLPAPER to KustomInstallation(KustomPackageState.ENABLED),
            KustomProduct.BOOSTER to KustomInstallation(KustomPackageState.NOT_FOUND),
        ), ready)
        assertEquals(Str("android_widget"), report.fields["transport"])
        assertEquals(bool(false), report.fields["remoteEditorRequired"])
        val kwgt = report.obj("products").obj("kwgt")
        assertEquals(Str("enabled"), kwgt.fields["state"])
        assertEquals(Str("3.82b621115"), kwgt.fields["versionName"])
        assertEquals(Num(382621115.0), kwgt.fields["versionCode"])
        assertEquals(Str("discovery_only"), report.obj("products").obj("klwp").fields["launcherIntegration"])
        assertEquals(Str("unknown"), report.obj("products").obj("kwch").fields["state"])
        assertEquals(Str("not_found"), report.obj("products").obj("kbooster").fields["state"])
        val widget = report.obj("widget")
        assertEquals(bool(true), widget.fields["canAttemptPlacement"])
        assertEquals(bool(true), widget.fields["draftCheckAvailable"])
        assertEquals(Num(13.0), widget.fields["minimumFlowPresetFormat"])
        assertEquals(Lst((11..17).map { Num(it.toDouble()) }), widget.fields["acceptedPresetFormats"])
        assertEquals(bool(true), widget.fields["canAttemptPreview"])
        assertEquals(bool(false), widget.fields["previewPixelsVerified"])
        assertEquals(Str("not_performed"), widget.fields["bindAndLicenseChecks"])
        assertEquals(Null, widget.fields["notificationListenerListed"])
        assertTrue("musicAndNotifications" in report.obj("requirements").fields)
    }

    @Test fun guestCliChecksExactDraftAndOptionalPlacementWithoutAnApplyRequest() {
        val assets = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.isDirectory }
        val inbox = files.newFolder()
        val token = "27e164b6-56e3-48e1-a096-379fd7cbc192"
        for (fields in listOf(listOf("check", token), listOf("check", token, "2", "1", "0", "1"),
            listOf("check-free", token, "80%", "88dp", "center", "bottom-16dp"))) {
            val args = listOf("kwgt") + fields
            val process = ProcessBuilder(listOf("bash", assets.resolve("omalauncher.sh").absolutePath) + args)
                .redirectErrorStream(true).apply { environment()["OMALAUNCHER_INBOX"] = inbox.absolutePath }.start()
            try {
                val payload = args.joinToString("\u0000", postfix = "\u0000")
                val request = waitForFile(inbox, payload.length.toLong())
                assertEquals(payload, request.readText())
                request.delete()
                val result = "{\"operation\":\"checked\",\"kustomImportVerified\":false}"
                val staging = inbox.resolve(".reply").apply { writeText("ok\n$result\n") }
                assertTrue(staging.renameTo(inbox.resolve("${request.nameWithoutExtension}.done")))
                assertTrue(process.waitFor(4, TimeUnit.SECONDS))
                assertEquals(0, process.exitValue())
                assertEquals(result, process.inputStream.bufferedReader().readText().trim())
            } finally {
                process.destroyForcibly()
            }
        }
    }

    @Test fun onlyTheSamePackageCountsAsListedAndUnavailableSettingStaysUnknown() {
        assertEquals(null, kwgtNotificationListenerListed(null))
        assertEquals(false, kwgtNotificationListenerListed(""))
        assertEquals(false, kwgtNotificationListenerListed("dev.omalauncher/.NotificationListener:org.kustom.widget.pro/.Listener:org.kustom.widget/"))
        assertEquals(true, kwgtNotificationListenerListed("other.package/.Listener:org.kustom.widget/org.kustom.lib.music.NotificationService"))
        val report = kustomCapabilitiesReport(mapOf(KustomProduct.WIDGET to found), ready.copy(notificationListenerListed = false))
        assertEquals(bool(false), report.obj("widget").fields["notificationListenerListed"])
        assertEquals(bool(true), report.obj("widget").fields["canAttemptPlacement"])
    }

    @Test fun providerAndPlacementCapabilitiesAreIndependentAndProfileStateCanBlockBoth() {
        fun widget(probe: KustomWidgetCapabilities, app: KustomInstallation = found) =
            kustomCapabilitiesReport(mapOf(KustomProduct.WIDGET to app), probe).obj("widget").fields
        val inspectionOnly = widget(ready.copy(presetLoader = false))
        assertEquals(bool(false), inspectionOnly["canAttemptPlacement"])
        assertEquals(bool(true), inspectionOnly["canAttemptInspection"])
        val placementOnly = widget(ready.copy(infoAuthority = null))
        assertEquals(bool(true), placementOnly["canAttemptPlacement"])
        assertEquals(bool(false), placementOnly["canAttemptPreview"])
        assertEquals(Null, placementOnly["infoProviderAuthority"])
        val homeLoading = widget(ready.copy(homeLayoutReady = false))
        assertEquals(bool(false), homeLoading["canAttemptPlacement"])
        assertEquals(bool(false), homeLoading["canAttemptInspection"])
        val disabledWidget = widget(ready, found.copy(state = KustomPackageState.DISABLED))
        assertEquals(bool(false), disabledWidget["canAttemptPlacement"])
        assertEquals(bool(false), disabledWidget["canAttemptPreview"])
    }

    @Test fun guestCliAcceptsOnlyTheNoArgumentCapabilityRequest() {
        val assets = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.isDirectory }
        val inbox = files.newFolder()
        fun start(vararg args: String) = ProcessBuilder(listOf("bash", assets.resolve("omalauncher.sh").absolutePath) + args)
            .redirectErrorStream(true).apply { environment()["OMALAUNCHER_INBOX"] = inbox.absolutePath }.start()

        val process = start("kwgt", "capabilities")
        try {
            val payload = "kwgt\u0000capabilities\u0000"
            val request = waitForFile(inbox, payload.length.toLong())
            assertEquals(payload, request.readText())
            request.delete()
            val staging = inbox.resolve(".reply").apply { writeText("ok\n{\"transport\":\"android_widget\"}\n") }
            assertTrue(staging.renameTo(inbox.resolve("${request.nameWithoutExtension}.done")))
            assertTrue(process.waitFor(4, TimeUnit.SECONDS))
            assertEquals(0, process.exitValue())
            assertEquals("{\"transport\":\"android_widget\"}", process.inputStream.bufferedReader().readText().trim())
        } finally {
            process.destroyForcibly()
        }

        val invalid = start("kwgt", "capabilities", "extra")
        try {
            assertTrue(invalid.waitFor(4, TimeUnit.SECONDS))
            assertEquals(2, invalid.exitValue())
            assertTrue(invalid.inputStream.bufferedReader().readText().contains("omalauncher kwgt capabilities"))
            assertFalse(inbox.listFiles().orEmpty().any { it.extension == "req" })
        } finally {
            invalid.destroyForcibly()
        }
    }

    private fun Obj.obj(key: String) = fields.getValue(key) as Obj

    private fun waitForFile(inbox: File, bytes: Long): File {
        repeat(100) {
            inbox.listFiles().orEmpty().firstOrNull { it.extension == "req" && it.length() == bytes }?.let { return it }
            Thread.sleep(25)
        }
        error("no capability request was written to the phone bridge")
    }
}
