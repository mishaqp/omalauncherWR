package dev.omalauncher.eta

import androidx.annotation.WorkerThread
import dev.omalauncher.backup.EtaBackupStream
import java.io.File
import java.io.IOException
import java.nio.file.Files

private val personalFolder = Regex("(?:(?:personal|projects)-[0-9a-f]{32}|project-notes-v1)")
private val noteFile = Regex("project-memory-[0-9a-f]{64}\\.bin")

internal fun etaPortableNote(folder: String, name: String) =
    personalFolder.matches(folder) && (noteFile.matches(name) || folder.startsWith("personal-") && name == "commands.bin")

internal class EtaBackup(private val directory: File, filesDir: File) {
    private val current = EtaChatStore(directory, null)
    private val projects = EtaBackupWorkshop(filesDir, directory, current.privateFiles(ETA_WORKSHOP_MEDIA))

    @WorkerThread
    fun workshopSize(): Long = projects.size()

    private fun folders() = directory.listFiles().orEmpty().filter {
        it.name.matches(personalFolder) && it.isDirectory && !Files.isSymbolicLink(it.toPath())
    }

    @WorkerThread
    fun size(): Long {
        val history = directory.listFiles().orEmpty().filter {
            it.isFile && (it.name.endsWith("history.bin") || it.name.contains("history-") || it.name == "profiles.bin" || it.name == "config.bin") &&
                !it.name.startsWith("image-") && !it.name.startsWith("sent-")
        }.sumOf { it.length() }
        return history + folders().sumOf { folder ->
            folder.listFiles().orEmpty().filter { etaPortableNote(folder.name, it.name) }.sumOf { it.length() }
        }
    }

    @WorkerThread
    fun export(file: File, password: String, keys: Boolean, workshop: Boolean = false) {
        EtaBackupStream.write(file, password, keys, workshop) { emit ->
            emit("models", 0L, current.profiles().portableModels(keys))
            for (scope in etaHistoryScopes(directory.list().orEmpty().toList(), emptyList())) {
                current.conversationArchive(scope.historyName).exportChats({ File(directory, it).lastModified() }, emit)
            }
            for (folder in folders()) {
                val files = current.privateFiles(folder.name)
                for (name in files.names().filter { etaPortableNote(folder.name, it) }) {
                    val bytes = files.read(name, 2 shl 20) ?: continue
                    emit("${folder.name}/$name", 0L, bytes)
                }
            }
            if (workshop) projects.export(emit)
        }
    }

    @WorkerThread
    fun prepare(file: File, password: String, keys: Boolean, destination: File, workshop: Boolean = false) {
        require(destination.mkdirs())
        val staged = EtaChatStore(destination, null)
        val restore = if (workshop) projects.Restore(destination, staged.privateFiles(ETA_WORKSHOP_MEDIA)) else null
        val archives = mutableMapOf<String, EtaConversationArchive.ImportChats>()
        var models = false
        EtaBackupStream.read(file, password, keys, workshop) { path, time, data ->
            val scope = path.substringBefore('/')
            val name = path.substringAfter('/', "")
            when {
                path == "models" -> {
                    val profiles = current.profiles()
                    val merged = profiles.restoreModels(data, keys)
                    if (merged != profiles) staged.saveProfiles(merged)
                    models = true
                }
                scope == ETA_WORKSHOP_DIR && restore != null -> restore.add(name, time, data)
                etaHistoryNameValid(scope) -> {
                    val chats = archives.getOrPut(scope) { current.conversationArchive(scope, staged).ImportChats() }
                    val body = chats.add(name, data)
                    if (body != null && time in 1..System.currentTimeMillis()) File(destination, body).setLastModified(time)
                }
                etaPortableNote(scope, name) -> {
                    val local = current.privateFiles(scope)
                    val output = staged.privateFiles(scope)
                    if (name == "commands.bin") {
                        EtaSavedCommands(output).importMissing(EtaSavedCommands(local).list(), data)
                    } else if (name !in local.names()) {
                        val count = (local.names() + output.names()).distinct().count(noteFile::matches)
                        if (count >= ETA_PROJECT_MEMORY_WORKSPACE_LIMIT) throw EtaProjectMemoryFull()
                        EtaProjectMemory(output).importNote(name, data)
                    }
                }
                else -> throw IOException("Unknown Eta backup entry")
            }
        }
        require(models)
        restore?.finish()
        archives.values.forEach { it.finish() }
    }
}
