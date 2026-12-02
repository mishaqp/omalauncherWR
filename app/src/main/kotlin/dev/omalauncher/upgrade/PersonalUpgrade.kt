package dev.omalauncher.upgrade

import java.io.File

internal object PersonalUpgrade {
    val launcherManifestMarkers = setOf("widgets/.stock-ash-controls.owl")
    val guestManifestMarkers = setOf("arch/usr/local/bin/omalauncher-steam-test", "arch/usr/local/bin/omalauncher-x11")

    fun preserveLayout(manifest: File, layout: File) {
        val previous = Versioned.readFile(manifest, ManagedFiles.MANIFEST_VERSION) ?: return
        if (launcherManifestMarkers.none(previous::has)) return

        val backup = layout.resolveSibling("layout.personal40-backup.toml")
        val noPreviousLayout = layout.resolveSibling(".personal40-no-layout")
        if (backup.isFile || noPreviousLayout.isFile) return
        if (layout.exists()) {
            writeAtomically(backup, layout.readBytes())
        } else {
            writeAtomically(noPreviousLayout, byteArrayOf())
        }
    }
}
