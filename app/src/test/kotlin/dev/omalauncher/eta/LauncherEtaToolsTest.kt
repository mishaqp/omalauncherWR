package dev.omalauncher.eta

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherEtaToolsTest {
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
