package dev.omalauncher.eta

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherEtaToolsTest {
    @Test fun queuedLaunchAndLinuxRefreshRecheckVisibilityAndPermission() = runBlocking {
        var visible = false
        var allowed = true
        var launches = 0
        suspend fun open(refresh: (suspend () -> Unit)? = null) = etaLaunchApp(
            { visible }, { if (allowed) null else etaError("Permission withdrawn.") }, refresh,
        ) {
            launches++
            EtaToolResult("requested")
        }
        assertTrue(open().isError)
        visible = true
        assertTrue(open { visible = false }.isError)
        visible = true
        assertTrue(open { allowed = false }.isError)
        assertEquals(0, launches)
        allowed = true
        assertFalse(open().isError)
        assertFalse(open {}.isError)
        assertEquals(2, launches)
    }

    @Test fun packageNamesCannotCarryFlagsPathsUrlsOrShellSyntax() {
        for (name in listOf("inkscape","g++","lib32-libxml2","python-zope.interface")) {
            val cmd = requireNotNull(etaPackageInstallCommand(name))
            assertTrue(cmd.contains("name='$name'"))
            assertTrue(cmd.contains("for repo in core extra alarm; do"))
            assertTrue(cmd.contains("/usr/bin/pacman -S --needed --noconfirm -- \"\$repo/\$name\""))
            assertTrue(cmd.contains("/usr/bin/pacman -Q -- \"\$name\""))
        }
        for (name in listOf("", " -x", "--config", "aur/yay", "../pkg", "URL://file", "x;id", "pkg\ncmd", "a b", "a'foo")) {
            assertNull(etaPackageInstallCommand(name))
        }
    }
}
