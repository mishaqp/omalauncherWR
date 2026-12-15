package dev.omalauncher.eta

import dev.omalauncher.linux.GuestEntry
import dev.omalauncher.linux.GuestFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal fun etaArchAttachments(fs: GuestFs, directory: String): List<GuestEntry> {
    require(EtaWorkspace.valid(directory))
    val folder = fs.host(directory)
    require(folder.isDirectory)
    check(folder.canRead())
    return fs.list(directory, showHidden = false)
}

internal suspend fun etaFilterArchAttachments(entries: List<GuestEntry>, query: String): List<GuestEntry> {
    val name = query.trim()
    if (name.isEmpty()) return entries
    return withContext(Dispatchers.Default) {
        entries.filter {
            ensureActive()
            it.name.contains(name, ignoreCase = true)
        }
    }
}
