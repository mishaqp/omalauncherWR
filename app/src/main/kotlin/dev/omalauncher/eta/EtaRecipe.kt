package dev.omalauncher.eta

import dev.omalauncher.diagnostics.LauncherEvent
import dev.omalauncher.diagnostics.Signal

private val recipeField = Regex("""\{\{([\p{L}\p{M}\p{N} _.-]{1,32})\}\}""")
internal val recipeMinutes = listOf(5, 15, 60)
private val problems = setOf(Signal.Failure, Signal.Network, Signal.IO, Signal.Timeout, Signal.Denied, Signal.Invalid,
    Signal.Crash, Signal.Frozen, Signal.MemoryLimit, Signal.Missing, Signal.Linkage, Signal.InvalidState, Signal.NullValue,
    Signal.Bounds, Signal.Concurrency, Signal.Corrupt, Signal.Unsupported, Signal.StackLimit, Signal.Mark)

internal fun etaRecipeFields(body: String): List<String> {
    val fields = linkedSetOf<String>()
    var count = 0
    var offset = 0
    for (match in recipeField.findAll(body)) {
        val name = match.groupValues[1]
        val gap = body.substring(offset, match.range.first)
        if (++count > 16 || name.isBlank() || name.trim() != name || "{{" in gap || "}}" in gap ||
            gap.endsWith('{') || body.getOrNull(match.range.last + 1) == '}') return emptyList()
        fields += name
        if (fields.size > 6) return emptyList()
        offset = match.range.last + 1
    }
    val suffix = body.substring(offset)
    return if ("{{" in suffix || "}}" in suffix) emptyList() else fields.toList()
}

internal fun EtaSavedCommand.fillRecipe(values: Map<String, String>): String? {
    if (!template || !valid) return null
    for (key in etaRecipeFields(body)) {
        val value = values[key] ?: return null
        if (value.isBlank() || !etaProjectMemoryTextValid(value) || value.any { it.category == CharCategory.FORMAT }) return null
    }
    return recipeField.replace(body) { values.getValue(it.groupValues[1]) }
}

internal fun etaRecipeEvents(events: List<LauncherEvent>, now: Long, minutes: Int): List<String> {
    require(minutes in recipeMinutes)
    val recent = events.filter { it.elapsed in (now - minutes * 60_000L)..now }
    val incidents = recent.indices.filter { recent[it].signal in problems }.takeLast(8)
    val context = recent.indices.filterNot { it in incidents }.takeLast(12 - incidents.size)
    return (incidents + context).sorted().map { index ->
        val event = recent[index]
        val age = (now - event.elapsed) / 1000
        "${-age}s ${event.area.name}.${event.signal.name}" + event.duration?.let { " (${it}ms)" }.orEmpty()
    }
}

internal fun etaAppendCommand(draft: String, command: String) = when {
    draft.isBlank() -> command
    draft == command || draft.endsWith("\n$command") -> draft
    else -> "$draft\n$command"
}
