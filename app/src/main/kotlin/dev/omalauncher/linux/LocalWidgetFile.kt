package dev.omalauncher.linux

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

internal fun localWidgetFile(path: String, dataBinds: List<Pair<String, File>>, filesDir: File): File? {
    if (path.length > 4096 || '\u0000' in path) return null
    val guest = if (path.startsWith("~/")) Proot.GUEST_HOME + path.drop(1) else path
    val (prefix, root) = dataBinds.firstOrNull { guest.startsWith(it.first + "/") } ?: return null
    if (root.parentFile != filesDir || root.name.startsWith('.')) return null
    val names = guest.substring(prefix.length + 1).split('/')
    if (names.any { it.isEmpty() || it.startsWith('.') }) return null
    return runCatching {
        var dir = filesDir.canonicalFile.toPath().resolve(root.name)
        for (name in names) {
            if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) return null
            dir = dir.resolve(name)
        }
        if (Files.notExists(dir, NOFOLLOW_LINKS) || Files.isRegularFile(dir, NOFOLLOW_LINKS)) dir.toFile() else null
    }.getOrNull()
}
