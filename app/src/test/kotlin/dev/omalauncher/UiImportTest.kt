package dev.omalauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class UiImportTest {
    @Test
    fun onlyScreensUseUi() {
        val found =
            listOf("main", "foss", "play", "debug")
                .map { File("src/$it/kotlin/dev/omalauncher") }
                .filter { it.isDirectory }
                .flatMap { base ->
                    base.walk().filter { it.isFile && it.extension == "kt" }.flatMap { file ->
                        val path = file.relativeTo(base).invariantSeparatorsPath
                        if (mayUseUi(path)) emptyList() else uiReferences(file.readText()).map { "$path: $it" }
                    }
                }
        assertTrue(MESSAGE + found.joinToString("\n"), found.isEmpty())
    }

    @Test
    fun findsImportsAndQualifiedNames() {
        val text =
            """
            package dev.omalauncher.linux

            import dev.omalauncher.ui.Mono
            import dev.omalauncher.uikit.Other
            import dev.omalauncher.theme.Palette

            val x = dev.omalauncher.ui.home.Home
            """.trimIndent()
        assertEquals(listOf("dev.omalauncher.ui.Mono", "dev.omalauncher.ui.home.Home"), uiReferences(text))
    }

    @Test
    fun screensRootAndRenderMayUseUi() {
        assertEquals(
            listOf(true, true, true, true, false, false, false),
            listOf("ui/Theme.kt", "ui/home/Home.kt", "widgets/render/Render.kt", "MainActivity.kt", "linux/Proot.kt", "theme/LauncherStyle.kt", "widgets/WidgetEngine.kt").map(::mayUseUi),
        )
    }

    @Test
    fun onlyAgentScreensCanUseLauncherUi() {
        assertTrue(mayUseUi("eta/EtaChatScreen.kt"))
        assertTrue(mayUseUi("eta/EtaWorkshopLab.kt"))
        assertTrue(mayUseUi("eta/EtaWorkshopEditor.kt"))
        assertTrue(mayUseUi("eta/EtaWorkshopEditorVersions.kt"))
        assertTrue(!mayUseUi("eta/EtaWorkshopEditorCode.kt"))
        assertTrue(!mayUseUi("eta/EtaWorkshopCorePublish.kt"))
        assertTrue(!mayUseUi("eta/EtaWidgetSandbox.kt"))
        assertTrue(!mayUseUi("eta/EtaSession.kt"))
    }

    private fun mayUseUi(path: String) = '/' !in path || path.startsWith("ui/") || path.startsWith("widgets/render/") || path in AGENT_SCREENS

    private fun uiReferences(text: String) = Regex("""\bdev\.omalauncher\.ui(?:\.\w+)+""").findAll(text).map { it.value }.distinct().toList()

    private companion object {
        val AGENT_SCREENS = setOf(
            "eta/EtaApiSettings.kt", "eta/EtaArtifactReader.kt", "eta/EtaChatScreen.kt",
            "eta/EtaImageViewer.kt", "eta/EtaV4ChatBody.kt", "eta/EtaWorkshopScreen.kt",
            "eta/EtaWorkshopEditor.kt", "eta/EtaWorkshopEditorVersions.kt", "eta/EtaWorkshopLab.kt",
            "eta/EtaPrivacyUi.kt", "eta/EtaWorkspaceUi.kt",
        )
        const val MESSAGE =
            "Only ui/, agent screens, widgets/render/ and the package root may use dev.omalauncher.ui. Move what the code below needs " +
                "out of ui: style and palette to theme/, images and icons to graphics/, files and MIME types to " +
                "storage/, the app list to apps/, Android helpers to system/.\n"
    }
}
