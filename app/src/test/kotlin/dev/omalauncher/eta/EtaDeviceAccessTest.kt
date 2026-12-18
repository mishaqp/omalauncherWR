package dev.omalauncher.eta

import dev.omalauncher.linux.ScreenApp
import dev.omalauncher.linux.ScreenCommandsTest.FakeScreen
import dev.omalauncher.linux.ScreenControl
import dev.omalauncher.linux.ScreenShot
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaDeviceAccessTest {
    @Test fun trustsOnlyTheChosenAppInstallationAndRecipient() {
        val grant = EtaAppGrant("owner", "org.notepad", "10023:245:cert")
        val stored = mapOf(grant.key to grant.install)
        assertTrue(grant.matches(stored[grant.key]))
        for (different in listOf(
            grant.copy(owner = "work"), grant.copy(pkg = "org.notepad.pro"),
            grant.copy(install = "10123:245:cert"), grant.copy(install = "10023:256:cert"),
            grant.copy(install = "10023:245:replaced"),
        )) assertFalse(different.matches(stored[different.key]))
        assertFalse(grant.matches(null))
    }

    @Test fun appGrantDoesNotAuthorizeDisplayCaptureOrSystemControls() {
        assertTrue(etaMayRememberScreen(ANDROID_READ, null, false))
        assertTrue(etaMayRememberScreen(ANDROID_IMAGE, null, true))
        assertFalse(etaMayRememberScreen(ANDROID_IMAGE, null, false))
        for (name in listOf("scroll", "back", "type", "tap", "swipe", "hold", "zoom", "key", "fill", "set")) {
            assertTrue(etaMayRememberScreen(ANDROID_ACTION, name, true))
        }
        for (name in listOf("home", "notifications", "recents", "quick", "unknown")) {
            assertFalse(etaMayRememberScreen(ANDROID_ACTION, name, true))
        }
        assertFalse(etaMayRememberScreen("arch_run", "tap", true))
    }

    @Test fun unavailableWindowShotNeverFallsBackToTheDisplay() = runBlocking {
        val app = ScreenApp("org.example", "Notes")
        var attempted = false
        val control = object : ScreenControl by FakeScreen(app) {
            override suspend fun appShot(pkg: String): ScreenShot? {
                assertEquals(app.pkg, pkg)
                attempted = true
                return null
            }
            override suspend fun shot(): ScreenShot? = error("Full display leaked")
        }
        val result = EtaAndroidScreen().execute(ANDROID_IMAGE, JSONObject().put("package", app.pkg),
            control, "dev.omalauncher.oml", true, { true }, { true }) { _, _ -> true }
        assertTrue(attempted)
        assertTrue(result.isError)
        assertNull(result.image)
    }

    @Test fun inheritanceRespectsPerChatGrantsAndRevocation() {
        val standard = EtaAccessGrant()
        val root = EtaAccessGrant(EtaAccessMode.Android, EtaAccessScope.Always)
        assertEquals(standard, etaEffectiveAccess(standard, null, false, false))
        assertEquals(root, etaEffectiveAccess(standard, null, false, true))
        assertEquals(standard, etaEffectiveAccess(standard, null, true, true))
        assertEquals(root, etaEffectiveAccess(root, null, false, false))
        for (mode in listOf(EtaAccessMode.ReadOnly, EtaAccessMode.Auto, EtaAccessMode.Arch)) {
            val chat = EtaAccessGrant(mode, EtaAccessScope.Always)
            assertEquals(chat, etaEffectiveAccess(chat, null, false, true))
            val temporary = EtaAccessGrant(mode, EtaAccessScope.Task)
            assertEquals(temporary, etaEffectiveAccess(standard, temporary, false, true))
            assertEquals(standard, etaEffectiveAccess(root, temporary, true, true))
        }
    }
}
