package dev.omalauncher.eta

import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EtaOwlFilesTest {
    @get:Rule val folder = TemporaryFolder()
    private val dir get() = folder.root
    private val face = """face "Новая" { meta { owl: 10 }
        source power = android.battery
        Text { text: "Hello" }
    }"""
    private val tile = """widget "Tile" { Text { text: "Hello" } }"""

    @Test fun createsLiveFaceAtIssuedNameAndRejectsDuplicateOrOccupiedNames() {
        val files = EtaOwlFiles(dir, null)
        val name = files.creationFile
        val saved = files.save(name, face, null)
        assertTrue(saved.program.isFace)
        assertEquals(face, File(dir, name).readText())
        assertNotEquals(name, files.creationFile)
        assertThrows(IllegalArgumentException::class.java) { files.save(name, face, null) }
        val collision = File(dir, files.creationFile).apply { writeText("user copy") }
        assertThrows(java.nio.file.FileAlreadyExistsException::class.java) { files.save(collision.name, face, null) }
        assertEquals("user copy", collision.readText())
    }

    @Test fun selectedFileNeedsCurrentShaAndKeepsItsKind() {
        val file = File(dir, "Мои часы.owl").apply { writeText(tile) }
        val files = EtaOwlFiles(dir, file.name)
        val old = files.read(file.name)
        assertThrows(IllegalArgumentException::class.java) { files.save(file.name, face, old.sha) }
        val manual = tile.replace("Hello", "manual")
        file.writeText(manual)
        assertThrows(IllegalArgumentException::class.java) { files.save(file.name, tile, old.sha) }
        assertEquals(manual, file.readText())
        val result = files.save(file.name, tile, files.read(file.name).sha)
        assertEquals(tile, file.readText())
        assertEquals(result.sha, files.read(file.name).sha)
    }

    @Test fun rejectsPathsLinksWrongTargetsAndInvalidSyntax() {
        val file = File(dir, "normal.owl").apply { writeText(tile) }
        val files = EtaOwlFiles(dir, file.name)
        assertThrows(IllegalArgumentException::class.java) { files.read("../normal.owl") }
        assertThrows(IllegalArgumentException::class.java) { EtaOwlFiles(dir,"../normal.owl").read("../normal.owl") }
        assertThrows(IllegalArgumentException::class.java) { EtaOwlFiles(dir,"kwgt:12").read(file.name) }
        assertThrows(IllegalArgumentException::class.java) { files.save(file.name, "not owl", files.read(file.name).sha) }
        val link = File(dir, "shortcut.owl").toPath()
        Files.createSymbolicLink(link, file.toPath())
        assertThrows(IllegalArgumentException::class.java) { EtaOwlFiles(dir,"shortcut.owl").read("shortcut.owl") }
        assertEquals(tile, file.readText())
    }

    @Test fun rejectsGuestCommandsNetworkAndPrivateSourcesBeforePublishing() {
        val files = EtaOwlFiles(dir, null)
        for (snippet in listOf(
            """source x = cmd("true") every 10m optional""",
            """source x = http("https://example.com/data") every 10m""",
            """source x = android.sms""",
            """onTap: { terminal("whoami") }""",
        )) {
            val src = """face "Test" { meta { owl: 30 }
                $snippet
                Text { text: "Hi" }
            }"""
            val e = assertThrows(IllegalArgumentException::class.java) { files.save(files.creationFile, src, null) }
            assertTrue(e.message.orEmpty(), e.message.orEmpty().startsWith("Eta "))
        }
        val dynamicImage = """face "Test" { meta { owl: 30 }
            state imagePath = "x"
            Image { src: imagePath }
        }"""
        val error = assertThrows(IllegalArgumentException::class.java) { files.save(files.creationFile, dynamicImage, null) }
        assertTrue(error.message.orEmpty().contains("embedded"))
        assertTrue(dir.list().orEmpty().isEmpty())
    }

    @Test fun concurrentSavesWithOneRevisionKeepTheWinner() {
        val first = EtaOwlFiles(dir, "t.owl")
        val second = EtaOwlFiles(dir, "t.owl")
        val file = File(dir,"t.owl").apply { writeText(tile) }
        val base = first.read(file.name).sha
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val futures = listOf(first, second).mapIndexed { i, store ->
                executor.submit<Boolean> {
                    start.await()
                    runCatching { store.save(file.name, tile.replace("Hello", "edit$i"), base) }.isSuccess
                }
            }
            start.countDown()
            assertEquals(1, futures.count { it.get() })
        } finally {
            executor.shutdownNow()
        }
    }

    @Test fun restylingAnExistingCodexButtonCannotRemoveOrChangeItsAction() {
        val old = """widget "Codex Remote" { meta { owl: 30 }
            Box { onTap: terminal("codex"); Text { text: "Codex Remote"; size: 15 } }
        }"""
        val file = File(dir, "widget-codex-remote.owl").apply { writeText(old) }
        val store = EtaOwlFiles(dir, file.name, preservePage = true)
        val original = store.read(file.name).sha
        assertThrows(IllegalArgumentException::class.java) { store.save(file.name, old.replace("terminal(\"codex\")", "terminal(\"echo unsafe\")"), original) }
        assertThrows(IllegalArgumentException::class.java) { store.save(file.name, old.replace("onTap: terminal(\"codex\"); ", ""), original) }
        assertEquals(old, file.readText())
        val styled = old.replace("size: 15", "size: 19")
        val saved = store.save(file.name, styled, original)
        assertEquals(styled, file.readText())
        assertEquals(saved.sha, store.read(file.name).sha)
        assertThrows(IllegalArgumentException::class.java) { store.save(file.name, old, original) }
    }
}
