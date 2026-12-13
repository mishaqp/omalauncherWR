package dev.omalauncher.widgets.runtime

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import dev.omalauncher.linux.localWidgetFile
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleFile
import dev.omalauncher.theme.Toml
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Str
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files

class LocalWidgetFileTest {
    @get:Rule val folder = TemporaryFolder()

    private val guest = "/root/.config/omalauncher/widgets"
    private val path = "~/.config/omalauncher/widgets/note.txt"

    @Test fun stoppedReadingRequiresExplicitOptIn() {
        val key = Style.LOCAL_FILES_WHEN_STOPPED
        assertFalse(Style()[key])
        val decoded = StyleFile.decode(Toml.parse("[widgets]\nlocal-files-when-stopped = true"))
        assertTrue(decoded.problems.isEmpty())
        assertTrue(decoded.style[key])
        assertEquals(setOf(key.key), decoded.style.changed(Style()))
    }

    @Test fun onlyExactMountsAndCleanPathsResolve() {
        val dir = folder.newFolder("widgets")
        val mounts = listOf(guest to dir)
        fun locate(name: String) = localWidgetFile(name, mounts, folder.root)
        assertTrue(File(dir, "sub").mkdir())
        assertEquals(File(dir, "note.txt"), locate(path))
        assertEquals(File(dir, "sub/data.json"), locate("$guest/sub/data.json"))
        for (bad in listOf(guest, "$guest/", "$guest.bak/data", "$guest/../style/data", "$guest/sub/../data",
            "$guest//data", "$guest/./data", "$guest/data\u0000more", "/etc/passwd", "./data", "/sdcard/data",
            "/tmp/anything", "/root/.ssh/config", "$guest/.state/other.secret")) {
            assertNull(bad, locate(bad))
        }
    }

    @Test fun linksAreRecheckedOnEveryLookup() {
        val dir = folder.newFolder("widgets")
        val mounts = listOf(guest to dir)
        val outside = folder.newFolder("outside")
        val child = File(dir, "sub").apply { mkdir() }
        val file = File(child, "note").apply { writeText("ok") }
        fun locate() = localWidgetFile("$guest/sub/note", mounts, folder.root)
        assertEquals(file, locate())
        assertTrue(file.delete())
        Files.createSymbolicLink(file.toPath(), folder.newFile().toPath())
        assertNull(locate())
        assertTrue(file.delete())
        assertTrue(child.delete())
        Files.createSymbolicLink(child.toPath(), outside.toPath())
        assertNull(locate())
        assertTrue(child.delete())
        assertTrue(dir.delete())
        Files.createSymbolicLink(dir.toPath(), outside.toPath())
        assertNull(locate())
    }

    @Test fun androidAliasIsResolvedOnlyAboveDataBinds() {
        val real = folder.newFolder("user")
        val files = File(real, "pkg/files").apply { mkdirs() }
        val widgets = File(files, "widgets").apply { mkdir() }
        val alias = Files.createSymbolicLink(File(folder.root, "alias").toPath(), real.toPath()).toFile()
        val filesAlias = File(alias, "pkg/files")
        val mounts = listOf(guest to File(filesAlias, "widgets"))
        fun locate() = localWidgetFile(path, mounts, filesAlias)
        assertEquals(File(widgets, "note.txt"), locate())
        assertNull(localWidgetFile(path, mounts, real))
        assertTrue(widgets.delete())
        Files.createSymbolicLink(widgets.toPath(), folder.newFolder("private").toPath())
        assertNull(locate())
    }

    private val calls = mutableListOf<String>()
    private val base = Proxy.newProxyInstance(Services::class.java.classLoader, arrayOf(Services::class.java)) { _, _, _ -> null } as Services
    private val services = object : Services by base {
        override fun fileUpdates(path: String) = flow {
            calls.add("guest")
            emit("from guest")
            awaitCancellation()
        }

        override fun localFileUpdates(path: String) = flow {
            calls.add("local")
            emit("from local")
            awaitCancellation()
        }
    }

    private suspend fun expectSlot(inst: WidgetInstance, slot: Int, text: String?) {
        val changes = Channel<Unit>(Channel.CONFLATED)
        val observer = Snapshot.registerGlobalWriteObserver { changes.trySend(Unit) }
        try {
            withTimeout(3000) {
                Snapshot.sendApplyNotifications()
                while (inst.read(slot) != (text?.let(::Str) ?: Null)) {
                    changes.receive()
                    Snapshot.sendApplyNotifications()
                }
            }
        } finally {
            observer.dispose()
        }
    }

    @Test fun defaultsAndComputedPathsStayOffWhileStopped() = runBlocking {
        for (dynamic in listOf(false, true)) {
            val argument = if (dynamic) "location" else "\"$path\""
            val src = " state location = \"$path\"\n source note = file($argument) optional"
            val program = Compiler.compile("widget {\n meta { owl: 12 }\n$src\n Text { text: note } }")
            val inst =
                if (dynamic) WidgetInstance(program, services, { error(it) }, linux = { false }, localFilesWhenStopped = { true })
                else WidgetInstance(program, services, { error(it) }, linux = { false })
            val slot = program.globals.indexOfFirst { it.name == "note" }
            inst.write(slot, Str("stale"))
            inst.start(this) { true }
            try {
                expectSlot(inst, slot, null)
                assertTrue(calls.isEmpty())
            } finally {
                inst.stop()
            }
        }
    }

    @Test fun localFileStopsOnRevokeAndReturnsToGuestWhenLinuxStarts() = runBlocking {
        val linux = mutableStateOf(false)
        val setting = mutableStateOf(true)
        val program = Compiler.compile("widget {\n meta { owl: 12 }\n source note = file(\"$path\") optional\n Text { text: note } }")
        val inst = WidgetInstance(program, services, { error(it) }, linux = { linux.value }, localFilesWhenStopped = { setting.value })
        suspend fun expect(value: String?) = expectSlot(inst, 0, value)
        inst.start(this) { true }
        try {
            expect("from local")
            setting.value = false
            expect(null)
            linux.value = true
            expect("from guest")
            setting.value = true
            linux.value = false
            expect("from local")
            assertEquals(listOf("local", "guest", "local"), calls)
        } finally {
            inst.stop()
        }
    }

    @Test fun requiredFileAlwaysUsesTheGuestReader() = runBlocking {
        val program = Compiler.compile("widget {\n meta { owl: 5 }\n source note = file(\"$path\")\n Text { text: note } }")
        val inst = WidgetInstance(program, services, { error(it) }, linux = { false }, localFilesWhenStopped = { true })
        inst.start(this) { true }
        try {
            expectSlot(inst, 0, "from guest")
            assertEquals(listOf("guest"), calls)
        } finally {
            inst.stop()
        }
    }

    @Test fun hiddenWidgetLosesAccessImmediatelyAndDoesNotReadAgainUntilVisible() = runBlocking {
        val visible = mutableStateOf(true)
        val linux = mutableStateOf(false)
        val setting = mutableStateOf(true)
        val program = Compiler.compile("widget {\n meta { owl: 5 }\n source note = file(\"$path\") optional\n Text { text: note } }")
        val inst = WidgetInstance(program, services, { error(it) }, linux = { linux.value }, localFilesWhenStopped = { setting.value })
        inst.start(this) { visible.value }
        try {
            expectSlot(inst, 0, "from local")
            visible.value = false
            setting.value = false
            expectSlot(inst, 0, null)
            linux.value = true
            visible.value = true
            expectSlot(inst, 0, "from guest")
            visible.value = false
            linux.value = false
            setting.value = true
            expectSlot(inst, 0, null)
            assertEquals(listOf("local", "guest"), calls)
            visible.value = true
            expectSlot(inst, 0, "from local")
            assertEquals(listOf("local", "guest", "local"), calls)
        } finally {
            inst.stop()
        }
    }

    @Test fun resumingTheSameLocalFileNeverPublishesAnIntermediateNull() = runBlocking {
        val events = Channel<String>(Channel.UNLIMITED)
        val visible = mutableStateOf(true)
        lateinit var inst: WidgetInstance
        val observed = object : Services by services {
            override fun localFileUpdates(path: String) = flow {
                events.send(if (inst.read(0) == Null) "empty" else "retained")
                try {
                    emit("from local")
                    awaitCancellation()
                } finally {
                    events.trySend("cancelled")
                }
            }
        }
        val program = Compiler.compile("widget {\n meta { owl: 5 }\n source note = file(\"$path\") optional\n Text { text: note } }")
        inst = WidgetInstance(program, observed, { error(it) }, linux = { false }, localFilesWhenStopped = { true })
        inst.start(this) { visible.value }
        try {
            withTimeout(3000) {
                assertEquals("empty", events.receive())
                visible.value = false
                Snapshot.sendApplyNotifications()
                assertEquals("cancelled", events.receive())
                visible.value = true
                Snapshot.sendApplyNotifications()
                assertEquals("retained", events.receive())
            }
        } finally {
            inst.stop()
        }
    }
}
