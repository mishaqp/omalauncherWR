package dev.omalauncher.theme

import dev.omalauncher.storage.DesktopArchive
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.util.Base64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DesktopStyleTest {
    @get:Rule val tmp = TemporaryFolder()
    private val files by lazy { tmp.newFolder("files") }
    private val stage by lazy { tmp.newFolder("stage") }
    private val png = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=")

    private fun source(path: String) = File(files, path).apply { parentFile?.mkdirs() }

    @Test fun manySiblingPageDesignsStayPortable() {
        val designs = (1..128).associate { it.toString() to PageDesign("[$it]", columns = 8, rows = 9).table() }
        val style = Style().with(Style.PAGE_DESIGNS, designs)
        DesktopStyle.export(files, stage, style)
        assertEquals(style, DesktopStyle.validate(stage))
    }

    @Test fun defaultsAndPageCurlRoundTripWithoutAnyThemeFiles() {
        for (style in listOf(Style(), Style().with(Style.PAGE_TURN, "curl"))) {
            val backup = tmp.newFolder()
            DesktopStyle.export(files, backup, style)
            val text = File(backup, "style/style.toml").readText()
            assertEquals(Toml.write(StyleFile.encode(emptyMap(), style), StyleFile.HEADER), text)
            assertEquals(style, DesktopStyle.validate(backup))
        }
    }

    @Test fun denseHomeGridSurvivesExportAndRestore() {
        val style = Style().with(Style.COLUMNS, 12).with(Style.ROWS, 20)
        DesktopStyle.export(files, stage, style)
        assertEquals(style, DesktopStyle.validate(stage))
    }

    @Test fun preservesVisualsAndWallpaperSelectionWithoutGuestConfigs() {
        val style = Style().with(Style.THEME, "my-theme").with(Style.BACKGROUND, "雪 day.PNG")
            .with(Style.COLUMNS, 8).with(Style.TILE_OPACITY, 0.7).with(Style.STATUS_BAR.background, "#112233")
            .with(Style.TERMINAL_SPLASH, listOf("torus")).with(Style.SWIPE_DOWN, "my-panel.owl")
            .with(Style.FONT, "M+ 1 Code").with(Style.ICON_PACK, "org.example.icons")
        val extras = "backgrounds/my-theme/雪 day.PNG"
        val themeImage = "themes/my-theme/backgrounds/1-art.png"
        val colors = "themes/my-theme/colors.toml"
        source(extras).writeBytes(png)
        source(themeImage).writeBytes(png)
        source(colors).writeText("background = \"#010203\" # private\nmode = \"light\"\naccent = \"#ABCDEF\"\ntoken = \"#123456\"\nred = \"bad\"\n")
        for (path in listOf("themes/my-theme/foot.ini", "themes/my-theme/.git/config", "themes/my-theme/x.lua",
            "themes/my-theme/.omalauncher-source", "style/style.toml", "style/errors.txt", "backgrounds/my-theme/note.png",
            "omarchy/themes/stock/colors.toml")) source(path).writeText("private")

        DesktopStyle.export(files, stage, style)
        assertEquals(style, DesktopStyle.validate(stage))
        assertEquals(setOf("style/style.toml", colors, extras, themeImage),
            stage.walk().filter { it.isFile }.map { it.relativeTo(stage).path }.toSet())
        assertArrayEquals(png, File(stage, extras).readBytes())
        assertArrayEquals(png, File(stage, themeImage).readBytes())
        assertEquals(mapOf("background" to "#010203", "mode" to "light", "accent" to "#ABCDEF"),
            Toml.parse(File(stage, colors).readText()))
        assertFalse(File(stage, colors).readText().contains("private"))
        val dirs = ThemeDirs(File(stage, "omarchy/themes"), File(stage, "themes"), File(stage, "backgrounds"))
        assertEquals(File(stage, extras), dirs.load("my-theme")!!.backgroundNamed(style[Style.BACKGROUND]!!))
    }

    @Test fun extractsOnlyColorsFromOlderThemes() {
        val normal = listOf("black", "red", "green", "yellow", "blue", "magenta", "cyan", "white").joinToString("\n") { "$it = \"#102030\"" }
        source("themes/old/alacritty.toml").writeText("[shell]\nprogram = \"secret\"\n[colors.normal]\n$normal\n")
        DesktopStyle.export(files, stage, Style())
        DesktopStyle.validate(stage)
        assertFalse(File(stage, "themes/old/alacritty.toml").exists())
        val palette = File(stage, "themes/old/colors.toml")
        assertEquals("#102030", ThemeColors.load(palette)["accent"])
        assertFalse(palette.readText().contains("secret"))
    }

    @Test fun excludesDeviceAccessAndRejectsUnsafeOrInvalidSettings() {
        val style = Style().with(Style.LOCAL_FILES_WHEN_STOPPED, true).with(Style.SWIPE_DOWN, "a:app:secret")
        DesktopStyle.export(files, stage, style)
        assertEquals(Style(), DesktopStyle.validate(stage))
        for (value in listOf(
            "version = 2", "version = 1\nunknown = 3", "version = 1\n\n[home]\ncolumns = 20",
            "version = 1\n\n[widgets]\nlocal-files-when-stopped = true", "version = 1\ntheme = \"..\"",
            "version = 1\nbackground = \"../secret.png\"", "version = 1\n\n[gestures]\nswipe-up = \"../secret.owl\"",
            "version = 1\n\n[terminal]\nfont = \"name\\nshell=run\"", "version = 1\n\n[terminal]\nsplash = " + "[".repeat(8000),
        )) {
            File(stage, "style/style.toml").writeText(StyleFile.HEADER + "$value\n")
            assertThrows(Exception::class.java) { DesktopStyle.validate(stage) }
        }
    }

    @Test fun mediaPathsAreExact() {
        for (path in listOf("style/style.toml", "backgrounds/nord/file.jpg", "themes/a+b/colors.toml",
            "themes/mine/backgrounds/a.WeBP", "backgrounds/theme/1.jpeg")) assertTrue(path, DesktopStyle.accepts(path))
        for (path in listOf("/style/style.toml", "style/errors.txt", "style/style.toml/", "themes/user/foot.ini",
            "themes/../colors.toml", "themes/.private/colors.toml", "themes/user/backgrounds/a/b.png", "themes/user/x.png",
            "backgrounds//pic.png", "backgrounds/nord/../secret.png", "backgrounds/nord/.secret.jpg",
            "backgrounds/nord/..\\secret.jpg", "backgrounds/nord/pic\u0000.jpg", "backgrounds/nord/pic.png.sh")) {
            assertFalse(path, DesktopStyle.accepts(path))
        }
    }

    @Test fun ignoresSymlinksOnExportAndRejectsThemInStaging() {
        val privateImage = source("private/secret.png").apply { writeBytes(png) }
        Files.createSymbolicLink(source("backgrounds/nord").toPath(), checkNotNull(privateImage.parentFile).toPath())
        Files.createSymbolicLink(source("themes/mine/backgrounds/secret.png").toPath(), privateImage.toPath())
        Files.createSymbolicLink(source("themes/mine/colors.toml").toPath(), privateImage.toPath())
        DesktopStyle.export(files, stage, Style())
        assertEquals(listOf("style.toml"), stage.walk().filter { it.isFile }.map { it.name }.toList())
        Files.createSymbolicLink(File(stage, "backgrounds").toPath(), files.toPath())
        assertThrows(Exception::class.java) { DesktopStyle.validate(stage) }
    }

    @Test fun refusesToWriteThroughStageLinks() {
        val outside = tmp.newFolder("outside")
        Files.createSymbolicLink(File(stage, "style").toPath(), outside.toPath())
        assertThrows(Exception::class.java) { DesktopStyle.export(files, stage, Style()) }
        assertTrue(outside.listFiles()!!.isEmpty())
    }

    @Test fun rejectsTamperedMediaAndOversizedFiles() {
        source("themes/my/colors.toml").writeText("background = \"#123456\"\n")
        source("backgrounds/my/photo.png").writeBytes(png)
        DesktopStyle.export(files, stage, Style())
        val image = File(stage, "backgrounds/my/photo.png")
        image.writeText("a file that isn't an image")
        assertThrows(Exception::class.java) { DesktopStyle.validate(stage) }
        image.writeBytes(png)
        RandomAccessFile(image, "rw").use { it.setLength(DesktopArchive.MAX_FILE + 1) }
        assertThrows(Exception::class.java) { DesktopStyle.validate(stage) }
        image.writeBytes(png)
        File(stage, "themes/my/colors.toml").appendText("blue = \"payload\"\n")
        assertThrows(Exception::class.java) { DesktopStyle.validate(stage) }
    }
}
