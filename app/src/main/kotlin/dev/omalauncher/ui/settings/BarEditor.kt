package dev.omalauncher.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.omalauncher.App
import dev.omalauncher.R
import dev.omalauncher.bar.BarDesign
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.ConfirmDialog
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextDialog
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.card
import dev.omalauncher.ui.frame
import dev.omalauncher.ui.home.BarBindings
import dev.omalauncher.ui.home.PromptBarSample
import dev.omalauncher.ui.home.PromptBarSettings
import dev.omalauncher.ui.home.PromptBarStyle
import dev.omalauncher.ui.home.missingBarRefs

private enum class BarTab(@StringRes val title: Int, val tag: String) {
    Layout(R.string.bar_layout, "bar_layout"),
    Colors(R.string.bar_colors, "bar_colors"),
    Buttons(R.string.bar_buttons, "bar_buttons"),
    Presets(R.string.bar_presets, "bar_presets"),
}

private val barSaver = Saver<BarDesign, String>(save = { it.encode().ifEmpty { null } }, restore = BarDesign::parse)

@Composable
internal fun BarEditor(settings: PromptBarSettings, close: () -> Unit) {
    var draft by rememberSaveable(stateSaver = barSaver) { mutableStateOf(settings.custom?.design ?: BarDesign()) }
    var tab by rememberSaveable { mutableStateOf(BarTab.Layout) }
    var review by rememberSaveable { mutableStateOf(false) }
    val style = remember(draft) { PromptBarStyle.fromDesign(draft) }
    val catalog = (LocalContext.current.applicationContext as? App)?.runtime?.androidApps
    val apps = catalog?.apps?.toList().orEmpty()
    val loaded = loadedBarImages(draft.refs(), settings)
    val missing = missingBarRefs(draft, apps, loaded)
    val back = { if (review) review = false else close() }
    Dialog(back, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        LauncherDirection {
            OverlayPanel(
                stringResource(if (review) R.string.bar_review else R.string.prompt_bar_title),
                onDismiss = back,
                contentWidth = ReadingWidth,
                onBack = if (review) back else null,
            ) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val compact = maxHeight < 420.dp || maxHeight < 340.dp * LocalDensity.current.fontScale
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        @Composable
                        fun Header() {
                            if (style != null) PromptBarSample(style)
                            if (style == null || missing.isNotEmpty()) {
                                BasicText(
                                    stringResource(if (style == null) R.string.prompt_bar_invalid else R.string.bar_missing),
                                    style = Mono.copy(color = Palette.red),
                                )
                            }
                            if (!review) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    for (page in BarTab.entries) {
                                        BarChoice(stringResource(page.title), page.tag, page == tab) { tab = page }
                                    }
                                }
                            }
                        }
                        if (!compact) Header()
                        key(tab, review) {
                            Column(
                                Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (compact) Header()
                                val change: (BarDesign) -> Unit = { draft = it }
                                when {
                                    review -> {
                                        BasicText(stringResource(R.string.prompt_bar_scope), style = Mono.copy(color = Palette.muted))
                                        BarBindings(draft, Palette.foreground, Palette.muted)
                                    }
                                    tab == BarTab.Layout -> BarLayout(draft, settings, change)
                                    tab == BarTab.Colors -> BarColors(draft, change)
                                    tab == BarTab.Buttons -> BarButtons(draft, apps, settings, change)
                                    else -> BarPresets(settings, style?.takeIf { missing.isEmpty() }) {
                                        draft = it
                                        tab = BarTab.Layout
                                    }
                                }
                            }
                        }
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            BracketAction(stringResource(R.string.files_cancel), Palette.muted, Modifier.testTag("bar_cancel"), close)
                            if (review) {
                                BracketAction(stringResource(R.string.files_edit), Palette.foreground) { review = false }
                                if (style != null && missing.isEmpty()) {
                                    BracketAction(stringResource(R.string.prompt_bar_apply), Palette.accent, Modifier.testTag("bar_apply")) {
                                        val images = loaded.intersect(settings.images)
                                        if (settings.enabled && missingBarRefs(draft, catalog?.apps.orEmpty(), images).isEmpty()) {
                                            settings.applyStyle(style)
                                            close()
                                        }
                                    }
                                }
                            } else if (style != null && missing.isEmpty()) {
                                BracketAction(stringResource(R.string.bar_review), Palette.accent, Modifier.testTag("bar_review")) { review = true }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun BarChoice(label: String, tag: String, active: Boolean, choose: () -> Unit) {
    BasicText(
        label,
        Modifier.testTag(tag).frame(1.dp, if (active) Palette.accent else Palette.border,
            if (active) Palette.accent else Palette.surface, radius = 10.dp)
            .semantics { selected = active }.clickable(onClick = choose).padding(horizontal = 10.dp, vertical = 10.dp),
        style = Mono.copy(color = if (active) Palette.background else Palette.foreground),
    )
}

@Composable
private fun BarPresets(settings: PromptBarSettings, style: PromptBarStyle?, load: (BarDesign) -> Unit) {
    var naming by remember { mutableStateOf(false) }
    var replacing by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf(false) }
    val presets = settings.presets
    fun save(name: String) {
        error = style == null || !settings.savePreset(name, style)
        replacing = null
        naming = false
    }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
        BasicText("${presets.size} / ${PromptBarSettings.MAX_PRESETS}", style = Mono.copy(color = Palette.muted))
        if (style != null) {
            BracketAction(stringResource(R.string.bar_save), Palette.accent, Modifier.testTag("bar_save_preset")) { naming = true }
        }
    }
    if (error) {
        BasicText(stringResource(R.string.bar_preset_error, PromptBarSettings.MAX_NAME, PromptBarSettings.MAX_PRESETS),
            style = Mono.copy(color = Palette.red))
    }
    BasicText(stringResource(R.string.bar_preset_note), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
    for ((name, preset) in presets) {
        Row(Modifier.card(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).testTag("bar_load_$name").clickable { load(preset.design) }.padding(6.dp)) {
                BasicText(name, style = Mono.copy(color = Palette.accent))
                BarSwatches(preset.design)
            }
            BracketAction(stringResource(R.string.style_remove), Palette.muted, Modifier.testTag("bar_remove_$name")) { removing = name }
        }
    }
    if (naming) {
        TextDialog(stringResource(R.string.bar_name), "", stringResource(R.string.editor_save), onDismiss = { naming = false }) {
            if (it in presets) {
                naming = false
                replacing = it
            } else save(it)
        }
    }
    replacing?.let { name ->
        ConfirmDialog(
            stringResource(R.string.bar_replace, name),
            stringResource(R.string.bar_preset_note),
            stringResource(R.string.style_replace),
            onDismiss = { replacing = null },
        ) { save(name) }
    }
    removing?.let { name ->
        ConfirmDialog(
            stringResource(R.string.style_remove_theme_title, name),
            stringResource(R.string.bar_preset_note),
            stringResource(R.string.style_remove),
            onDismiss = { removing = null },
        ) {
            settings.deletePreset(name)
            removing = null
            error = false
        }
    }
}
