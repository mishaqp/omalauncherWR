package dev.omalauncher.eta

import dev.omalauncher.linux.LinuxState
import org.junit.Assert.*
import org.junit.Test

class EtaFailureHelpTest {
    @Test fun onlyInstalledAndExplicitlyStoppedLinuxOffersManualStart() {
        assertEquals(EtaArchHelp.Start, etaArchHelp(LinuxState.Installed, running = false, stopped = true))
        assertEquals(EtaArchHelp.Wait, etaArchHelp(LinuxState.Installed, running = false, stopped = false))
        assertEquals(EtaArchHelp.Ready, etaArchHelp(LinuxState.Installed, running = true, stopped = false))
        assertEquals(EtaArchHelp.Settings, etaArchHelp(LinuxState.NotInstalled, running = false, stopped = true))
        assertEquals(EtaArchHelp.Wait, etaArchHelp(LinuxState.Removing, running = false, stopped = true))
    }

    @Test fun localProfileCheckDistinguishesMissingSettingsFromExpiredSessionsAndDenials() {
        assertEquals(EtaAccountHelp.Configure, etaAccountHelp(null, null, false))
        val api = EtaConfig("secret", "model")
        assertNull(etaAccountHelp(api, null, false))
        assertNull(etaAccountHelp(api, 429, false))
        assertEquals(EtaAccountHelp.Check, etaAccountHelp(api, 403, false))
        assertEquals(EtaAccountHelp.Check, etaAccountHelp(api, 401, false))
        assertEquals(EtaAccountHelp.SignIn, etaAccountHelp(api.copy(provider = EtaProviderId.CODEX), null, false))
        assertEquals(EtaAccountHelp.SignIn, etaAccountHelp(api, null, true))
    }
}
