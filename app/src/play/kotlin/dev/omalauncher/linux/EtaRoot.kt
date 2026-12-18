package dev.omalauncher.linux

import java.io.File
import java.io.IOException

@Suppress("UNUSED_PARAMETER")
internal class EtaRoot(
    nativeDir: File,
    filesDir: File,
    binds: List<Pair<String, File>>,
    environment: () -> List<String>,
    stopped: () -> Boolean,
) {
    val supported = false

    fun check() = EtaRootCheck.Failed

    fun start(script: String, authorized: () -> Boolean = { true }): Process = throw IOException("Root unavailable")

    fun stopAll() = Unit
}
