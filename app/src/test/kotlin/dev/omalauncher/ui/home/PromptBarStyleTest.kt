package dev.omalauncher.ui.home

import dev.omalauncher.eta.EtaMd
import dev.omalauncher.eta.parseEtaMarkdown
import org.junit.Assert.*
import org.junit.Test

class PromptBarStyleTest {
    private val source = """{"background":"#13151A","color":"#FFFFFF","muted":"#B0B7C8","accent":"#B5D0FF","border":"#35405A","borderWidth":1,"radius":22,"fontSize":16,"font":"sans"}"""

    @Test fun formattingInTheAnswerDoesNotChangeTheSavedStyle() {
        val message = "```oml-bar\n" + source.replace(",", ",\n   ") + "\n```"
        val style = parseEtaMarkdown(message).single() as EtaMd.Code
        assertEquals("oml-bar", style.language)
        val parsed = PromptBarStyle.parse(style.text)
        assertEquals(source, parsed?.source)
        assertEquals(parsed?.source, PromptBarStyle.parse(source)?.source)
        assertNotNull(PromptBarStyle.parse(source.replace("sans", "mono").replace("22", "0")))
        assertNotNull(PromptBarStyle.parse(source.replace("sans", "serif").replace("22", "32")))
    }

    @Test fun rejectsInvisibleTextInvalidSizesExternalResourcesAndExtraFields() {
        for (invalid in listOf(
            source.replace("#FFFFFF", "#13151B"), source.replace("#B5D0FF", "#000000"),
            source.replace("#B0B7C8", "#222222"), source.replace("#13151A", "#0013151A"),
            source.replace("16", "11"), source.replace("16", "23"), source.replace("22", "33"),
            source.replace("22", "1.5"), source.replace("22", "-1"), source.replace("22", "01"),
            source.replace("sans", "https://example.org/a.ttf"), source.replace("sans", "command"),
            source.replace("{", """{"color":"#111111","""), source.replace("{", """{"enabled":true,"""),
            source.replace("\"borderWidth\":1,", ""), source + " {}", source + " ".repeat(1024),
        )) assertNull(invalid, PromptBarStyle.parse(invalid))
    }
}
