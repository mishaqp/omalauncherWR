// Copyright © 2026 Mangi-11 and contributors. SPDX-License-Identifier: GPL-3.0-only
// Adapted for Omalauncher from https://github.com/Mangi-11/Eta/blob/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatBody.kt#L141-L225
// https://github.com/Mangi-11/Eta/blob/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/ChatMessageItem.kt#L380-L556
// https://github.com/Mangi-11/Eta/blob/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatInputBar.kt#L336-L547
package dev.omalauncher.eta

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import kotlinx.coroutines.launch

@Composable
internal fun EtaAgentChatBody(model: EtaChatModel, onConfigure: () -> Unit, modifier: Modifier = Modifier, target: String? = null) {
    val colors = etaUi
    val visibleMessages = remember(model.messages) {
        model.messages.filter { row ->
            when (row.role) {
                "user" -> row.text.isNotBlank() || row.attachmentNames.isNotEmpty()
                "assistant" -> row.text.isNotBlank()
                else -> false
            }
        }
    }
    val waiting = model.running && model.streamed.isEmpty() && model.cards.none { it.status == EtaToolStatus.Running }
    if (visibleMessages.isEmpty() && !model.running && model.streamed.isEmpty() && model.cards.isEmpty()) {
        EtaEmptyChat(model, target, onConfigure, modifier)
        return
    }
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val dragging by state.interactionSource.collectIsDraggedAsState()
    var followBottom by remember { mutableStateOf(true) }
    LaunchedEffect(dragging, state.canScrollForward) {
        if (dragging || !state.canScrollForward) followBottom = !state.canScrollForward
    }
    val trailing = visibleMessages.lastOrNull()?.takeIf { it.role == "assistant" && !model.running && model.cards.isNotEmpty() }
    val preceding = if (trailing == null) visibleMessages else visibleMessages.dropLast(1)
    val count = visibleMessages.size + model.cards.size + (if (waiting) 1 else 0) + (if (model.streamed.isEmpty()) 0 else 1)
    LaunchedEffect(count, model.streamed.length) {
        if (count > 0 && followBottom && !dragging) state.scrollToItem(count)
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val gutter = if (maxWidth < 360.dp) 12.dp else 22.dp
        LazyColumn(
            Modifier.fillMaxSize(),
            state = state,
            contentPadding = PaddingValues(start = gutter, end = gutter, top = 18.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            items(preceding) { EtaTimelineMessage(it) }
            items(model.cards) { EtaToolActivity(it) }
            if (waiting) {
                item {
                    Row(
                        Modifier.clip(RoundedCornerShape(18.dp)).background(colors.raised).padding(horizontal = 13.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        EtaTypingIndicator()
                        EtaText(stringResource(R.string.eta_chat_running), size = 13, color = colors.secondary)
                    }
                }
            }
            if (model.streamed.isNotEmpty()) item { EtaTimelineMessage(EtaMessage("assistant", model.streamed)) }
            trailing?.let { message -> item { EtaTimelineMessage(message) } }
            item(key = "chat-bottom") { Spacer(Modifier.height(1.dp)) }
        }
        if (!followBottom && !dragging && state.canScrollForward) {
            EtaPill(
                stringResource(R.string.eta_chat_latest), primary = true,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = gutter, bottom = 7.dp),
            ) { scope.launch { state.scrollToItem(count) } }
        }
    }
}

@Composable
private fun EtaEmptyChat(model: EtaChatModel, target: String?, onConfigure: () -> Unit, modifier: Modifier) {
    val colors = etaUi
    val configured = model.config != null
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 440.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 56.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val message = when {
                model.loading -> R.string.settings_checking
                !configured -> R.string.eta_chat_setup
                else -> R.string.eta_chat_empty
            }
            BasicText(
                stringResource(message),
                Modifier.semantics { heading() },
                style = TextStyle(color = colors.text, fontSize = 22.sp, lineHeight = 28.sp,
                    fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center),
            )
            if (!configured && !model.loading) {
                Spacer(Modifier.height(20.dp))
                EtaPill(stringResource(R.string.eta_chat_open_settings), primary = true, enabled = !model.saving, onClick = onConfigure)
            } else if (configured && !model.loading && !model.saving && !model.importingAttachment && model.draft.isBlank() && model.attachments.isEmpty()) {
                Spacer(Modifier.height(26.dp))
                val suggestions = if (target == null) listOf(
                    R.string.eta_chat_prompt_owl to EtaIcon.Plus,
                    R.string.eta_chat_prompt_kwgt to EtaIcon.Settings,
                    R.string.eta_chat_prompt_arch_status to EtaIcon.Check,
                    R.string.eta_chat_prompt_linux_apps to EtaIcon.Search,
                ) else listOf(R.string.eta_chat_prompt_widget_review to EtaIcon.Search)
                val shape = RoundedCornerShape(15.dp)
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (pair in suggestions.chunked(2)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            for ((id, icon) in pair) {
                                val prompt = stringResource(id)
                                Row(
                                    Modifier.weight(1f).clip(shape).background(colors.surface)
                                        .border(1.dp, colors.outline.copy(alpha = .46f), shape)
                                        .clickable(role = Role.Button) { model.draft = prompt }
                                        .heightIn(min = 60.dp).padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Box(Modifier.size(28.dp).background(colors.accentSoft, CircleShape), contentAlignment = Alignment.Center) {
                                        EtaMark(icon, colors.accent, Modifier.size(15.dp))
                                    }
                                    EtaText(prompt, Modifier.weight(1f), color = colors.text, size = 14)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EtaAssistantBadge(side: Dp) {
    val colors = etaUi
    val shape = RoundedCornerShape(side * .32f)
    Canvas(
        Modifier.size(side).clip(shape).background(Brush.linearGradient(listOf(colors.accentSoft, colors.raised)))
            .border(1.dp, colors.accent.copy(alpha = .44f), shape),
    ) {
        val icon = Path().apply {
            moveTo(size.width * .50f, size.height * .18f)
            lineTo(size.width * .60f, size.height * .40f)
            lineTo(size.width * .82f, size.height * .50f)
            lineTo(size.width * .60f, size.height * .60f)
            lineTo(size.width * .50f, size.height * .82f)
            lineTo(size.width * .40f, size.height * .60f)
            lineTo(size.width * .18f, size.height * .50f)
            lineTo(size.width * .40f, size.height * .40f)
            close()
        }
        drawPath(icon, colors.accent)
    }
}

@Composable
private fun EtaTimelineMessage(message: EtaMessage) {
    val colors = etaUi
    if (message.role == "user") {
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            val shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp)
            Column(
                Modifier.widthIn(max = minOf(maxWidth * .86f, 520.dp)).background(colors.bubble, shape)
                    .border(1.dp, colors.accent.copy(alpha = .30f), shape).padding(horizontal = 15.dp, vertical = 11.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                if (message.attachmentNames.isNotEmpty()) EtaSentAttachments(message.attachmentNames)
                if (message.text.isNotBlank()) SelectionContainer { EtaText(message.text, size = 16, color = colors.text) }
            }
        }
    } else {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                EtaAssistantBadge(22.dp)
                EtaText(stringResource(R.string.eta_chat_assistant), color = colors.text, size = 13, strong = true)
            }
            EtaMarkdown(message.text, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun EtaToolActivity(tool: EtaToolCard) {
    val colors = etaUi
    val color = when (tool.status) {
        EtaToolStatus.Running -> colors.accent
        EtaToolStatus.Done -> colors.success
        EtaToolStatus.Failed -> colors.danger
        else -> colors.secondary
    }
    val output = remember(tool.text) { tool.text?.takeIf(String::isNotBlank)?.let(::formatEtaToolOutput) }
    var expanded by rememberSaveable(tool.name) { mutableStateOf(false) }
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(colors.raised).border(1.dp, colors.outline.copy(alpha = .59f), shape),
    ) {
        val action = if (output == null) Modifier else {
            val state = stringResource(if (expanded) R.string.eta_chat_tool_hide_output else R.string.eta_chat_tool_show_output)
            Modifier.semantics { stateDescription = state }.clickable(role = Role.Button) { expanded = !expanded }
        }
        Row(
            Modifier.fillMaxWidth().then(action).heightIn(min = 46.dp).padding(horizontal = 13.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            if (tool.status == EtaToolStatus.Running) EtaTypingIndicator() else Box(Modifier.size(7.dp).background(color, CircleShape))
            val label = if (tool.status == EtaToolStatus.PackageMayContinue) stringResource(tool.status.label()) else stringResource(tool.status.label(), tool.name)
            EtaText(label, Modifier.weight(1f), size = 13, color = colors.text, strong = true)
            if (output != null) {
                EtaText(
                    stringResource(if (expanded) R.string.eta_chat_tool_hide_output else R.string.eta_chat_tool_show_output),
                    size = 12, color = colors.accent, strong = true,
                )
            }
        }
        if (expanded && output != null) {
            Box(Modifier.fillMaxWidth().padding(start = 9.dp, end = 9.dp, bottom = 9.dp).background(colors.background, RoundedCornerShape(10.dp)).padding(11.dp)) {
                SelectionContainer {
                    BasicText(output, style = TextStyle(color = colors.text, fontSize = 13.sp, lineHeight = 19.sp, fontFamily = FontFamily.Monospace))
                }
            }
        }
    }
}

@Composable
internal fun EtaAgentChatInputBar(
    model: EtaChatModel,
    target: String?,
    modifier: Modifier = Modifier,
    onConfigure: (() -> Unit)? = null,
    onAttach: () -> Unit,
) {
    val colors = etaUi
    val configured = model.config != null
    val importing = model.importingAttachment
    val canInput = configured && !model.loading && !model.saving && !importing
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(24.dp)
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val gutter = if (maxWidth < 360.dp) 9.dp else 16.dp
        Column(
            Modifier.fillMaxWidth().padding(start = gutter, end = gutter, bottom = 11.dp, top = 5.dp).clip(shape)
                .background(colors.input).border(if (focused) 2.dp else 1.dp, if (focused) colors.accent else colors.outline, shape)
                .padding(start = 10.dp, end = 7.dp, top = 5.dp, bottom = 6.dp),
        ) {
            if (model.attachments.isNotEmpty()) {
                EtaAttachmentTray(
                    model.attachments, !model.running && !importing, model::removeAttachment,
                    Modifier.padding(start = 4.dp, top = 4.dp, bottom = 5.dp),
                )
            }
            if (importing) {
                Row(
                    Modifier.padding(start = 8.dp, top = 5.dp, bottom = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    EtaTypingIndicator()
                    EtaText(stringResource(R.string.eta_chat_attach_importing), size = 13, color = colors.secondary)
                }
            }
            BasicTextField(
                value = model.draft,
                onValueChange = { if (it.length <= ETA_PROMPT_LIMIT) model.draft = it },
                enabled = canInput,
                modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp),
                textStyle = TextStyle(color = if (canInput) colors.text else colors.secondary, fontSize = 16.sp, lineHeight = 24.sp),
                cursorBrush = SolidColor(colors.accent),
                interactionSource = interaction,
                maxLines = 5,
                decorationBox = { input ->
                    Box(Modifier.fillMaxWidth().padding(start = 7.dp, top = 8.dp, bottom = 7.dp, end = 6.dp), contentAlignment = Alignment.CenterStart) {
                        if (model.draft.isEmpty()) {
                            val placeholder = if (!configured && !model.loading) R.string.eta_chat_open_settings else R.string.eta_chat_prompt
                            EtaText(stringResource(placeholder), size = 16, color = colors.secondary)
                        }
                        input()
                    }
                },
            )
            Row(Modifier.fillMaxWidth().padding(start = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                EtaIconButton(
                    EtaIcon.Plus, stringResource(R.string.eta_chat_attach), canInput && !model.running,
                    onClick = onAttach,
                )
                val label = target?.let { stringResource(R.string.eta_chat_target, it) } ?: model.config?.provider?.label.orEmpty()
                if (label.isBlank()) {
                    Spacer(Modifier.weight(1f))
                } else {
                    EtaText(label, Modifier.weight(1f).padding(end = 7.dp), size = 12, color = colors.secondary, maxLines = 1)
                }
                when {
                    model.running -> EtaIconButton(EtaIcon.Stop, stringResource(R.string.voice_stop), primary = true, onClick = model::cancel)
                    !configured && !model.loading && onConfigure != null -> EtaPill(stringResource(R.string.eta_chat_settings), !model.saving, onClick = onConfigure)
                    else -> EtaIconButton(
                        EtaIcon.Send,
                        stringResource(R.string.voice_send),
                        canInput && (model.draft.isNotBlank() || model.attachments.isNotEmpty()),
                        primary = true,
                        onClick = model::send,
                    )
                }
            }
        }
    }
}
