package dev.omalauncher.eta

import dev.omalauncher.diagnostics.Area
import dev.omalauncher.diagnostics.LauncherEvent
import dev.omalauncher.diagnostics.Signal
import org.junit.Assert.*
import org.junit.Test

class EtaRecipeTest {
    private val source = "Check {{app}} {{minutes}} {{тема}} {{events}} {{тема}}"
    private val recipe = EtaSavedCommand(title = "Crash", body = source, template = true)

    @Test fun previousCommandsWithDoubleBracesStayLiteralAndLocalActionsNeverExpandFields() {
        val old = recipe.copy(template = false, local = true)
        val row = old.encode()
        assertFalse(row.has("template"))
        assertEquals(old, EtaSavedCommand.read(row))
        assertEquals(recipe, EtaSavedCommand.read(recipe.encode()))
        assertThrows(IllegalArgumentException::class.java) { EtaSavedCommand.read(row.put("template", true)) }
        assertFalse(recipe.copy(local = true).valid)
    }

    @Test fun requiredNamesAreUniqueAndBoundedAndInputIsNotReinterpreted() {
        assertEquals(listOf("app", "minutes", "тема", "events"), etaRecipeFields(source))
        val values = mapOf("app" to "org.sample", "minutes" to "15", "тема" to "{{app}}", "events" to "none")
        assertEquals("Check org.sample 15 {{app}} none {{app}}", recipe.fillRecipe(values))
        assertNull(recipe.fillRecipe(values - "app"))
        assertNull(recipe.fillRecipe(values + ("тема" to " ")))
        assertNull(recipe.fillRecipe(values + ("тема" to "\u202Ehide")))
        assertNull(recipe.copy(template = false).fillRecipe(values))
        for (invalid in listOf("plain", "{{", "{{name}} }}", "{{{name}}}", "{{ }}", "{{/path}}", "{{a}}".repeat(17),
            (1..7).joinToString { "{{field$it}}" })) assertFalse(invalid, recipe.copy(body = invalid).valid)
    }

    @Test fun journalOnlyOffersRecentSignalsWithoutValuesPathsOrWallTime() {
        val events = listOf(
            LauncherEvent(99L, Area.Home, Signal.FocusOut),
            LauncherEvent(100L, Area.AndroidApps, Signal.Launch, duration = 40L, value = 7291),
            LauncherEvent(300_100L, Area.App, Signal.Network),
            LauncherEvent(300_101L, Area.Terminal, Signal.Failure),
        )
        assertEquals(listOf("-300s AndroidApps.Launch (40ms)", "0s App.Network"),
            etaRecipeEvents(events, 300_100L, 5))
        assertEquals(12, etaRecipeEvents(List(220) { events[1] }, 300_100L, 5).size)
        assertTrue(etaRecipeEvents(events, 4_000_000L, 60).isEmpty())
    }

    @Test fun inputAndFrameStatsDoNotPushRecentFailuresOutOfThePicker() {
        val events = listOf(LauncherEvent(0L, Area.App, Signal.Crash)) +
            List(70) { LauncherEvent(1000L + it, Area.Frames, Signal.Draw) }
        val entries = etaRecipeEvents(events, 3000L, 5)
        assertEquals(12, entries.size)
        assertEquals("-3s App.Crash", entries.first())
        assertEquals("-1s Frames.Draw", entries.last())
    }

    @Test fun previewDoesNotReplaceOrDuplicateAnExistingDraft() {
        assertEquals("original\nnew", etaAppendCommand("original", "new"))
        assertEquals("original\nnew", etaAppendCommand("original\nnew", "new"))
        assertEquals("new", etaAppendCommand("", "new"))
        assertEquals("new", etaAppendCommand("new", "new"))
    }
}
