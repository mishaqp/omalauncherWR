// Copyright © 2026 Mangi-11 and contributors. SPDX-License-Identifier: GPL-3.0-only
// Adapted for Omalauncher from https://github.com/Mangi-11/Eta/blob/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatBody.kt#L141-L225
// https://github.com/Mangi-11/Eta/blob/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/ChatMessageItem.kt#L380-L556
// https://github.com/Mangi-11/Eta/blob/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatInputBar.kt#L336-L547
package dev.omalauncher.eta

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.ui.Palette

@Composable
internal fun EtaAgentChatBody(model: EtaChatModel, onConfigure: () -> Unit, modifier: Modifier = Modifier) {
    val visibleMessages = remember(model.messages) {
        model.messages.filter { (it.role == "user" || it.role == "assistant") && it.text.isNotBlank() }
    }
    val waiting = model.running && model.streamed.isEmpty() && model.cards.none { it.status == EtaToolStatus.Running }
    val loading = model.loading
    val configured = model.config != null
    if (visibleMessages.isEmpty() && !model.running && model.streamed.isEmpty() && model.cards.isEmpty()) {
        Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                EtaText(stringResource(R.string.eta_chat_assistant), size = 32, strong = true)
                val message = when {
                    loading -> R.string.settings_checking
                    !configured -> R.string.eta_chat_setup
                    else -> R.string.eta_chat_empty
                }
                EtaText(stringResource(message), color = Palette.muted)
                if (!configured && !loading) EtaPill(stringResource(R.string.eta_chat_open_settings), primary = true, onClick = onConfigure)
            }
        }
        return
    }
    val state = rememberLazyListState()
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
    LazyColumn(
        modifier.fillMaxWidth(),
        state = state,
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        items(preceding) { EtaTimelineMessage(it) }
        items(model.cards) { EtaToolActivity(it) }
        if (waiting) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    EtaTypingIndicator()
                    EtaText(stringResource(R.string.eta_chat_running), size = 13, color = Palette.muted)
                }
            }
        }
        if (model.streamed.isNotEmpty()) item { EtaTimelineMessage(EtaMessage("assistant", model.streamed)) }
        trailing?.let { message -> item { EtaTimelineMessage(message) } }
        item(key = "chat-bottom") { Spacer(Modifier.height(1.dp)) }
    }
}

@Composable
private fun EtaTimelineMessage(message: EtaMessage) {
    if (message.role == "user") {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            val shape = RoundedCornerShape(topStart = 21.dp, topEnd = 21.dp, bottomStart = 21.dp, bottomEnd = 7.dp)
            Box(Modifier.widthIn(max = 440.dp).fillMaxWidth(.83f).background(Palette.surface, shape).padding(horizontal = 14.dp, vertical = 10.dp)) {
                SelectionContainer { EtaText(message.text, size = 16) }
            }
        }
    } else {
        Box(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
            SelectionContainer { EtaText(message.text, size = 16) }
        }
    }
}

@Composable
private fun EtaToolActivity(tool: EtaToolCard) {
    val color = when (tool.status) {
        EtaToolStatus.Running -> Palette.accent
        EtaToolStatus.Failed -> Palette.red
        else -> Palette.muted
    }
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier.fillMaxWidth().background(Palette.surface.copy(alpha = .7f), shape)
            .border(1.dp, Palette.border, shape).padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (tool.status == EtaToolStatus.Running) EtaTypingIndicator()
            val label = if (tool.status == EtaToolStatus.PackageMayContinue) stringResource(tool.status.label()) else stringResource(tool.status.label(), tool.name)
            EtaText(label, size = 13, color = color, strong = true)
        }
        tool.text?.let { text -> SelectionContainer { EtaText(text, size = 12, color = Palette.muted) } }
    }
}

@Composable
internal fun EtaAgentChatInputBar(model: EtaChatModel, target: String?, modifier: Modifier = Modifier) {
    val configured = model.config != null
    val canInput = configured && !model.loading && !model.saving
    val shape = RoundedCornerShape(23.dp)
    Column(
        modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 10.dp, top = 4.dp)
            .background(Palette.surface, shape).border(1.dp, Palette.border, shape).padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        EtaField(
            value = model.draft,
            onChange = { if (it.length <= ETA_PROMPT_LIMIT) model.draft = it },
            placeholder = stringResource(R.string.eta_chat_prompt),
            enabled = canInput,
            multiline = true,
            enclosure = false,
        )
        Row(Modifier.fillMaxWidth().padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            val label = target?.let { stringResource(R.string.eta_chat_target, it) } ?: model.config?.provider?.label.orEmpty()
            EtaText(label, Modifier.weight(1f).padding(end = 4.dp), size = 12, color = Palette.muted, maxLines = 1)
            if (model.running) {
                EtaIconButton(EtaIcon.Stop, stringResource(R.string.voice_stop), primary = true, onClick = model::cancel)
            } else {
                EtaIconButton(EtaIcon.Send, stringResource(R.string.voice_send), canInput && model.draft.isNotBlank(), primary = true, onClick = model::send)
            }
        }
    }
}
