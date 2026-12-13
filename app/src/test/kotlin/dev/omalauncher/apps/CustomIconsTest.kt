package dev.omalauncher.apps

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CustomIconsTest {
    @get:Rule val folder = TemporaryFolder()

    private val widgets get() = folder.root
    private val assets get() = File(widgets, "assets")
    private val directory get() = File(assets, "oml-icons")
    private val icon get() = File(directory, "org.example.App_2.png")

    @Test fun onlyPackagePngFilesAreOverrides() {
        assertEquals("org.example.App_2", iconPackage(icon.name))
        assertEquals("android", iconPackage("android.png"))
        assertEquals("a".repeat(251), iconPackage("a".repeat(251) + ".png"))
        for (invalid in listOf(".png", "org..chat.png", "org.0.png", "../other.png", "app/.Main.png", "org.chat@12.png",
                "com.chat.png.bak", ".temp.png", "com.chat.svg", "a".repeat(252) + ".png")) {
            assertNull(invalid, iconPackage(invalid))
        }
    }

    @Test fun emptyOrOversizeOverridesAndDeletedFilesFallBack() {
        assertTrue(customIconFiles(widgets).isEmpty())
        assertFalse(directory.exists())
        assertTrue(directory.mkdirs())
        icon.writeBytes(byteArrayOf())
        assertTrue(customIconFiles(widgets).isEmpty())
        icon.writeBytes(ByteArray(MAX_ICON_BYTES + 1))
        assertTrue(customIconFiles(widgets).isEmpty())
        icon.writeBytes(ByteArray(MAX_ICON_BYTES))
        assertEquals(mapOf("org.example.App_2" to icon), customIconFiles(widgets))
        assertTrue(icon.delete())
        assertTrue(customIconFiles(widgets).isEmpty())
    }

    @Test fun linkedDirectoriesAndLinkedFilesAreNotAccepted() {
        val outside = folder.newFolder("outside")
        val nested = File(outside, "oml-icons").apply { mkdir() }
        val real = File(nested, icon.name).apply { writeText("not an icon") }
        Files.createSymbolicLink(assets.toPath(), outside.toPath())
        assertTrue(customIconFiles(widgets).isEmpty())
        assertTrue(assets.delete())
        assertTrue(assets.mkdir())
        Files.createSymbolicLink(directory.toPath(), nested.toPath())
        assertTrue(customIconFiles(widgets).isEmpty())
        assertTrue(directory.delete())
        assertTrue(directory.mkdir())
        Files.createSymbolicLink(icon.toPath(), real.toPath())
        assertTrue(customIconFiles(widgets).isEmpty())
    }

    @Test fun inPlaceWritesAndDirectoryReplacementInvalidateTheRightApps() {
        val before = setOf("org.chat", "org.mail", "org.clock")
        val after = setOf("org.chat", "org.mail", "org.browser")
        assertEquals(setOf("org.chat"), changedIcons(before, before, setOf("org.chat")))
        assertEquals(setOf("org.chat", "org.clock", "org.browser"), changedIcons(before, after, setOf("org.chat")))
        assertEquals(before + after, changedIcons(before, after, null))
        assertEquals(before, changedIcons(before, emptySet(), null))
    }

    @Test fun onlyStaticPngImagesWithBoundedDimensionsAreDecoded() {
        assertTrue(validIconImage("image/png", 256, 512, false))
        assertTrue(validIconImage("image/png", 2048, 2048, false))
        assertFalse(validIconImage("image/png", 512, 0, false))
        assertFalse(validIconImage("image/png", 2049, 512, false))
        assertFalse(validIconImage("image/png", 512, 2049, false))
        assertFalse(validIconImage("image/png", 512, 512, true))
        assertFalse(validIconImage("image/jpeg", 512, 512, false))
    }
}
