package dev.omalauncher.eta

import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.runtime.isMaybeAnimated
import java.io.File
import java.util.Base64
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EtaAnimatedAssetsTest {
    @get:Rule val folder = TemporaryFolder()

    private val gif = "R0lGODlhDAAMAPAAAP8AAAAAACH/C05FVFNDQVBFMi4wAwEAAAAh+QQAHgAAACwAAAAADAAMAAACCoSPqcvtD6OclBUAIfkEAB4AAAAsAAAAAAwADACAAAD/AAAAAgqEj6nL7Q+jnJQVADs="
    private val webp = "UklGRsAAAABXRUJQVlA4WAoAAAACAAAACwAACwAAQU5JTQYAAAD/////AABBTk1GSAAAAAAAAAAAAAsAAAsAACwBAAJWUDggMAAAANABAJ0BKgwADAACADQloAJ0ugH4AAOwAP7wxAv/ILlhdcjX/yA/5Af8gP/48gAAAEFOTUZEAAAAAAAAAAAACwAACwAALAEAAFZQOCAsAAAAlAEAnQEqDAAMAAAANCWgAnS6AAOYAP75k2//kB//kB//kB//ID/iF3sgMAA="

    @Test fun owl31KeepsBothFramesOfEachEmbeddedAssetFromDraftThroughPublication() {
        for (encoded in listOf(gif, webp)) {
            val bytes = Base64.getDecoder().decode(encoded)
            assertTrue(isMaybeAnimated(bytes))
            val source = """face "Animation" {
                meta { owl: 31 }
                asset scene = base64"$encoded"
                Image { src: scene; height: 100 }
            }"""
            val draft = etaCompileWidgetDraft(source)
            assertEquals(31, draft.level)
            assertArrayEquals(bytes, draft.asset("scene"))
            val files = EtaOwlFiles(folder.root, null)
            val name = files.creationFile
            val saved = files.save(name, source, null)
            val disk = EtaOwlFiles(folder.root, name).read(name)
            assertEquals(saved.sha, disk.sha)
            assertArrayEquals(bytes, Compiler.compile(disk.text).asset("scene"))

            val menu = folder.newFolder()
            val workshop = EtaWorkshopFiles(folder.newFolder(), menu)
            val project = workshop.save(workshop.fresh(EtaWorkshopKind.Program).copy(source = source.replaceFirst("face", "app")))
            val checked = workshop.check(project)
            assertArrayEquals(bytes, checked.program.asset("scene"))
            workshop.publish(project, checked.sha)
            val installed = File(menu, project.fileName).readText()
            assertEquals(checked.installSource, installed)
            assertArrayEquals(bytes, Compiler.compile(installed).asset("scene"))
        }
    }
}
