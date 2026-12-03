// Copyright © 2026 Mangi-11 and contributors. SPDX-License-Identifier: GPL-3.0-only
// Adapted for Omalauncher from https://github.com/Mangi-11/Eta/blob/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/ui/components/AgentModelPicker.kt#L110-L150
// https://github.com/Mangi-11/Eta/blob/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/ui/components/AgentModelPicker.kt#L649-L756
// https://github.com/Mangi-11/Eta/blob/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/ui/components/pane/ConversationPanePanel.kt#L112-L235
package dev.omalauncher.eta

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.omalauncher.R
import dev.omalauncher.ui.Palette
import kotlinx.coroutines.flow.drop

internal enum class EtaIcon { Menu, Close, Chevron, Send, Stop }

@Composable
internal fun EtaIconButton(
    icon: EtaIcon,
    description: String,
    enabled: Boolean = true,
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    val ink = when {
        !enabled -> Palette.muted
        primary -> Palette.background
        else -> Palette.foreground
    }
    Box(
        Modifier.size(44.dp).clip(CircleShape)
            .background(if (primary && enabled) Palette.accent else Palette.surface)
            .semantics { contentDescription = description }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { EtaMark(icon, ink, Modifier.size(17.dp)) }
}

@Composable
private fun EtaMark(icon: EtaIcon, color: Color, modifier: Modifier) {
    Canvas(modifier) {
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(
            color, Offset(size.width * x1, size.height * y1), Offset(size.width * x2, size.height * y2),
            strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round,
        )
        when (icon) {
            EtaIcon.Menu -> {
                line(.13f, .29f, .87f, .29f)
                line(.13f, .69f, .67f, .69f)
            }
            EtaIcon.Close -> {
                line(.25f, .25f, .75f, .75f)
                line(.75f, .25f, .25f, .75f)
            }
            EtaIcon.Chevron -> {
                line(.2f, .36f, .5f, .66f)
                line(.5f, .66f, .8f, .36f)
            }
            EtaIcon.Send -> {
                line(.5f, .84f, .5f, .18f)
                line(.25f, .43f, .5f, .18f)
                line(.5f, .18f, .75f, .43f)
            }
            EtaIcon.Stop -> drawRect(color, Offset(size.width * .2f, size.height * .2f), Size(size.width * .6f, size.height * .6f))
        }
    }
}

@Composable
internal fun EtaTopBarChatHeader(
    conversationTitle: String?,
    config: EtaConfig?,
    canChange: Boolean,
    onHistory: () -> Unit,
    onModels: () -> Unit,
    onClose: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        EtaIconButton(EtaIcon.Menu, stringResource(R.string.eta_chat_history), onClick = onHistory)
        Column(
            Modifier.weight(1f).clip(RoundedCornerShape(18.dp))
                .clickable(enabled = canChange, role = Role.Button, onClick = onModels)
                .padding(horizontal = 9.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            EtaText(conversationTitle ?: stringResource(R.string.eta_chat_title), size = 17, strong = true, maxLines = 1)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                EtaText(
                    config?.model ?: stringResource(R.string.eta_chat_select_model),
                    Modifier.weight(1f, fill = false), size = 12, color = Palette.muted, maxLines = 1,
                )
                EtaMark(EtaIcon.Chevron, Palette.muted, Modifier.size(11.dp))
            }
        }
        EtaIconButton(EtaIcon.Close, stringResource(R.string.eta_chat_back), onClick = onClose)
    }
}

@Composable
internal fun EtaModelPickerSheetContent(
    profiles: List<EtaConfig>,
    selected: EtaConfig?,
    onSelect: (EtaConfig) -> Unit,
    onAdd: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val dismiss = stringResource(R.string.eta_chat_back)
            Box(Modifier.fillMaxSize().semantics { contentDescription = dismiss }.clickable(onClick = onDismiss))
            var query by remember { mutableStateOf("") }
            var providerFilter by remember { mutableStateOf<EtaProviderId?>(null) }
            val groups = profiles.groupBy(EtaConfig::provider)
            val entries = remember(profiles, query, providerFilter) {
                groups.filterKeys { providerFilter == null || it == providerFilter }.mapValues { (provider, configs) ->
                    configs.filter { it.model.contains(query.trim(), ignoreCase = true) || provider.label.contains(query.trim(), ignoreCase = true) }
                }.filterValues { it.isNotEmpty() }
            }
            val listState = rememberLazyListState()
            LaunchedEffect(listState) {
                snapshotFlow { query to providerFilter }.drop(1).collect { listState.scrollToItem(0) }
            }
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = maxHeight * 0.78f)
                    .background(Palette.surface, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                    .pointerInput(Unit) { detectTapGestures {} }
                    .navigationBarsPadding().imePadding().padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    EtaText(stringResource(R.string.eta_chat_models), Modifier.weight(1f), size = 21, strong = true)
                    EtaPill(stringResource(R.string.eta_chat_add_model), onClick = onAdd)
                }
                if (profiles.isNotEmpty()) {
                    EtaField(query, { query = it.take(128) }, stringResource(R.string.eta_chat_search_models))
                    if (groups.size > 1) {
                        LazyRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            item { EtaPill(stringResource(R.string.eta_chat_filter_all), selected = providerFilter == null) { providerFilter = null } }
                            items(groups.keys.toList()) { provider ->
                                EtaPill(provider.label, selected = providerFilter == provider) { providerFilter = provider.takeUnless { it == providerFilter } }
                            }
                        }
                    }
                }
                if (entries.isEmpty()) {
                    EtaText(
                        stringResource(if (profiles.isEmpty()) R.string.eta_chat_setup else R.string.eta_chat_no_matches),
                        Modifier.padding(vertical = 10.dp), color = Palette.muted,
                    )
                } else {
                    LazyColumn(Modifier.weight(1f, fill = false).selectableGroup(), state = listState) {
                        entries.forEach { (provider, models) ->
                            item { EtaText(provider.label, Modifier.padding(top = 8.dp, bottom = 4.dp), size = 13, color = Palette.muted, strong = true) }
                            items(models) { config ->
                                val active = config.profileKey == selected?.profileKey
                                Row(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                        .background(if (active) Palette.accent.copy(alpha = .14f) else Color.Transparent)
                                        .selectable(active, role = Role.RadioButton) { onSelect(config) }
                                        .heightIn(min = 45.dp).padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) { EtaText(config.model, color = if (active) Palette.accent else Palette.foreground, strong = active) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun EtaConversationPanePanel(
    visible: Boolean,
    conversations: List<EtaConversationSummary>,
    selected: String?,
    canChange: Boolean,
    canClear: Boolean,
    onSelect: (String) -> Unit,
    onNew: () -> Unit,
    onProviders: () -> Unit,
    onAskClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var query by remember { mutableStateOf("") }
    val needle = query.trim()
    val matching = remember(conversations, needle) {
        conversations.filter { row -> row.title.contains(needle, ignoreCase = true) || row.preview.contains(needle, ignoreCase = true) }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        AnimatedVisibility(visible, enter = fadeIn(), exit = fadeOut()) {
            val dismiss = stringResource(R.string.eta_chat_back)
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .45f))
                .semantics { contentDescription = dismiss }.clickable(onClick = onDismiss))
        }
        AnimatedVisibility(
            visible,
            enter = slideInHorizontally { if (rtl) it else -it },
            exit = slideOutHorizontally { if (rtl) it else -it },
        ) {
            Column(
                Modifier.width(minOf(maxWidth * .86f, 355.dp)).fillMaxHeight()
                    .background(Palette.surface, RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp))
                    .pointerInput(Unit) { detectTapGestures {} }.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    EtaText(stringResource(R.string.eta_chat_history), Modifier.weight(1f), size = 21, strong = true)
                    EtaIconButton(EtaIcon.Close, stringResource(R.string.eta_chat_back), onClick = onDismiss)
                }
                EtaField(query, { query = it.take(128) }, stringResource(R.string.eta_chat_search_history))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    EtaPill(stringResource(R.string.eta_chat_new), canChange, modifier = Modifier.weight(1f), onClick = onNew)
                    EtaPill(stringResource(R.string.eta_chat_settings), canChange, modifier = Modifier.weight(1f), onClick = onProviders)
                }
                LazyColumn(Modifier.weight(1f).selectableGroup(), contentPadding = PaddingValues(bottom = 8.dp)) {
                    if (matching.isEmpty()) {
                        item {
                            EtaText(stringResource(if (needle.isEmpty()) R.string.eta_chat_history_empty else R.string.eta_chat_no_matches), color = Palette.muted)
                        }
                    }
                    items(matching, key = EtaConversationSummary::id) { conversation ->
                        val active = conversation.id == selected
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                .background(if (active) Palette.accent.copy(alpha = .14f) else Color.Transparent)
                                .selectable(active, enabled = canChange, role = Role.RadioButton) { onSelect(conversation.id) }
                                .padding(horizontal = 10.dp, vertical = 9.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            EtaText(conversation.title, strong = true, maxLines = 1)
                            if (conversation.preview.isNotBlank()) EtaText(conversation.preview, size = 12, color = Palette.muted, maxLines = 1)
                        }
                    }
                }
                if (canClear) EtaPill(stringResource(R.string.eta_chat_clear), canChange, onClick = onAskClear)
            }
        }
    }
}

@Composable
internal fun EtaText(
    text: String,
    modifier: Modifier = Modifier,
    size: Int = 15,
    color: Color = Palette.foreground,
    strong: Boolean = false,
    maxLines: Int = Int.MAX_VALUE,
) = BasicText(
    text, modifier,
    style = TextStyle(color = color, fontSize = size.sp, lineHeight = (size + 6).sp, fontWeight = if (strong) FontWeight.SemiBold else FontWeight.Normal),
    maxLines = maxLines, overflow = TextOverflow.Ellipsis,
)

@Composable
internal fun EtaPill(
    text: String,
    enabled: Boolean = true,
    primary: Boolean = false,
    selected: Boolean? = null,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val ink = when {
        !enabled -> Palette.muted
        primary -> Palette.background
        selected == true -> Palette.accent
        else -> Palette.foreground
    }
    val action = if (selected == null) Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        else Modifier.selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
    Box(
        modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(20.dp))
            .background(if (primary && enabled) Palette.accent else if (selected == true) Palette.accent.copy(alpha = .14f) else Palette.background)
            .then(action).padding(horizontal = 11.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) { EtaText(text, color = ink, size = 13, strong = primary || selected == true) }
}

@Composable
internal fun EtaField(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    multiline: Boolean = false,
    password: Boolean = false,
    enclosure: Boolean = true,
) {
    val shape = RoundedCornerShape(15.dp)
    val frame = if (enclosure) Modifier.clip(shape).background(Palette.background).border(1.dp, Palette.border, shape) else Modifier
    BasicTextField(
        value = value, onValueChange = onChange,
        modifier = modifier.fillMaxWidth().heightIn(min = 44.dp).then(frame),
        enabled = enabled, textStyle = TextStyle(color = Palette.foreground, fontSize = 16.sp, lineHeight = 23.sp),
        singleLine = !multiline, maxLines = if (multiline) 5 else 1,
        keyboardOptions = if (password) KeyboardOptions(keyboardType = KeyboardType.Password) else KeyboardOptions.Default,
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        cursorBrush = SolidColor(Palette.accent),
        decorationBox = { input ->
            Box(Modifier.fillMaxWidth().padding(horizontal = 11.dp, vertical = 9.dp), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) EtaText(placeholder, size = 16, color = Palette.muted)
                input()
            }
        },
    )
}
