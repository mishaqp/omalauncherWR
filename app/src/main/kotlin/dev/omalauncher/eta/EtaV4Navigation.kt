// Copyright © 2026 Mangi-11 and contributors. SPDX-License-Identifier: GPL-3.0-only
// Adapted for Omalauncher from https://github.com/Mangi-11/Eta/blob/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/ui/components/AgentModelPicker.kt#L110-L150
// https://github.com/Mangi-11/Eta/blob/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/ui/components/AgentModelPicker.kt#L649-L756
// https://github.com/Mangi-11/Eta/blob/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/ui/components/pane/ConversationPanePanel.kt#L112-L235
package dev.omalauncher.eta

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.omalauncher.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

internal enum class EtaIcon {
    Menu, Close, Collapse, Chevron, Expand, Send, Stop, Check, Plus, Search, Settings, Trash, Terminal, Chat, Frame, File, Theme, More,
    Pin, Unpin, Star, Clock, Alert, Info, Crop, ChatMenu, NewChat,
}

@Composable
internal fun EtaIconButton(
    icon: EtaIcon,
    description: String,
    enabled: Boolean = true,
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = etaUi
    val shape = CircleShape
    val fill = if (primary && enabled) colors.accent else colors.raised
    val ink = when {
        !enabled -> colors.secondary
        primary -> colors.onAccent
        else -> colors.text
    }
    Box(
        Modifier.size(48.dp).clip(shape).semantics { contentDescription = description }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (primary) {
            Box(Modifier.size(31.dp).background(fill, shape), contentAlignment = Alignment.Center) {
                EtaMark(icon, ink, Modifier.size(17.dp))
            }
        } else {
            EtaMark(icon, ink, Modifier.size(20.dp))
        }
    }
}

@Composable
internal fun EtaMark(icon: EtaIcon, color: Color, modifier: Modifier) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(modifier) {
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(
            color, Offset(size.width * x1, size.height * y1), Offset(size.width * x2, size.height * y2),
            strokeWidth = 1.8.dp.toPx(), cap = StrokeCap.Round,
        )
        when (icon) {
            EtaIcon.ChatMenu -> {
                line(.15f, .29f, .85f, .29f)
                line(.15f, .50f, .76f, .50f)
                line(.15f, .71f, .59f, .71f)
            }
            EtaIcon.NewChat -> {
                line(.19f, .83f, .27f, .57f)
                line(.27f, .57f, .70f, .14f)
                line(.70f, .14f, .86f, .30f)
                line(.86f, .30f, .43f, .74f)
                line(.43f, .74f, .19f, .83f)
                line(.53f, .83f, .85f, .83f)
            }
            EtaIcon.Menu -> {
                drawRoundRect(color, Offset(size.width * .08f, size.height * .18f), Size(size.width * .84f, size.height * .64f),
                    CornerRadius(2.dp.toPx()), style = Stroke(1.7.dp.toPx()))
                val x = if (rtl) .64f else .36f
                line(x, .22f, x, .78f)
            }
            EtaIcon.Close -> {
                line(.25f, .25f, .75f, .75f)
                line(.75f, .25f, .25f, .75f)
            }
            EtaIcon.Collapse -> {
                val start = if (rtl) .77f else .23f
                val end = 1f - start
                line(.51f, .23f, start, .5f)
                line(start, .5f, .51f, .77f)
                line(start, .5f, end, .5f)
            }
            EtaIcon.Chevron -> {
                line(.2f, .36f, .5f, .66f)
                line(.5f, .66f, .8f, .36f)
            }
            EtaIcon.Expand -> {
                line(.2f, .64f, .5f, .34f)
                line(.5f, .34f, .8f, .64f)
            }
            EtaIcon.Send -> {
                line(.5f, .84f, .5f, .18f)
                line(.25f, .43f, .5f, .18f)
                line(.5f, .18f, .75f, .43f)
            }
            EtaIcon.Stop -> drawRect(color, Offset(size.width * .23f, size.height * .23f), Size(size.width * .54f, size.height * .54f))
            EtaIcon.Check -> {
                line(.16f, .51f, .39f, .72f)
                line(.39f, .72f, .83f, .26f)
            }
            EtaIcon.Plus -> {
                line(.17f, .5f, .83f, .5f)
                line(.5f, .17f, .5f, .83f)
            }
            EtaIcon.Search -> {
                drawCircle(color, size.minDimension * .27f, Offset(size.width * .42f, size.height * .42f), style = Stroke(1.65.dp.toPx()))
                line(.63f, .63f, .86f, .86f)
            }
            EtaIcon.Settings -> {
                line(.12f, .32f, .88f, .32f)
                line(.12f, .68f, .88f, .68f)
                line(.34f, .19f, .34f, .45f)
                line(.67f, .55f, .67f, .81f)
            }
            EtaIcon.Trash -> {
                line(.18f, .28f, .82f, .28f)
                line(.40f, .15f, .60f, .15f)
                line(.28f, .32f, .32f, .82f)
                line(.32f, .82f, .68f, .82f)
                line(.68f, .82f, .72f, .32f)
            }
            EtaIcon.Terminal -> {
                drawRoundRect(color, Offset(size.width * .08f, size.height * .17f), Size(size.width * .84f, size.height * .66f),
                    CornerRadius(2.dp.toPx()), style = Stroke(1.7.dp.toPx()))
                line(.25f, .37f, .40f, .50f)
                line(.40f, .50f, .25f, .63f)
                line(.51f, .64f, .72f, .64f)
            }
            EtaIcon.Chat -> {
                drawRoundRect(color, Offset(size.width * .12f, size.height * .12f), Size(size.width * .76f, size.height * .59f),
                    CornerRadius(3.dp.toPx()), style = Stroke(1.55.dp.toPx()))
                line(.31f, .72f, .25f, .89f)
                line(.25f, .89f, .47f, .73f)
                line(.32f, .35f, .68f, .35f)
                line(.32f, .49f, .58f, .49f)
            }
            EtaIcon.Frame -> {
                drawRoundRect(color, Offset(size.width * .12f, size.height * .15f), Size(size.width * .76f, size.height * .70f),
                    CornerRadius(2.dp.toPx()), style = Stroke(1.7.dp.toPx()))
                drawCircle(color, size.minDimension * .14f, center, style = Stroke(1.6.dp.toPx()))
            }
            EtaIcon.File -> {
                line(.25f, .18f, .57f, .18f)
                line(.57f, .18f, .75f, .37f)
                line(.75f, .37f, .75f, .82f)
                line(.75f, .82f, .25f, .82f)
                line(.25f, .82f, .25f, .18f)
                line(.37f, .53f, .62f, .53f)
                line(.37f, .66f, .62f, .66f)
            }
            EtaIcon.Theme -> {
                drawCircle(color, size.minDimension * .32f, center, style = Stroke(1.6.dp.toPx()))
                drawArc(color, 90f, 180f, true, Offset(size.width * .18f, size.height * .18f), Size(size.width * .64f, size.height * .64f))
            }
            EtaIcon.More -> for (x in listOf(.24f, .50f, .76f)) {
                drawCircle(color, 1.35.dp.toPx(), Offset(size.width * x, size.height * .5f))
            }
            EtaIcon.Pin, EtaIcon.Unpin -> {
                val pin = Path().apply {
                    moveTo(size.width * .35f, size.height * .16f)
                    lineTo(size.width * .65f, size.height * .16f)
                    lineTo(size.width * .63f, size.height * .41f)
                    lineTo(size.width * .78f, size.height * .61f)
                    lineTo(size.width * .22f, size.height * .61f)
                    lineTo(size.width * .37f, size.height * .41f)
                    close()
                }
                if (icon == EtaIcon.Pin) drawPath(pin, color, style = Stroke(1.7.dp.toPx())) else drawPath(pin, color)
                line(.5f, .62f, .5f, .89f)
            }
            EtaIcon.Star -> {
                val star = Path()
                for (i in 0 until 10) {
                    val angle = -Math.PI / 2 + i * Math.PI / 5
                    val radius = size.minDimension * if (i % 2 == 0) .42f else .20f
                    val x = center.x + radius * kotlin.math.cos(angle).toFloat()
                    val y = center.y + radius * kotlin.math.sin(angle).toFloat()
                    if (i == 0) star.moveTo(x, y) else star.lineTo(x, y)
                }
                star.close()
                drawPath(star, color, style = Stroke(1.5.dp.toPx()))
            }
            EtaIcon.Clock -> {
                drawCircle(color, size.minDimension * .39f, style = Stroke(1.6.dp.toPx()))
                line(.5f, .25f, .5f, .53f)
                line(.5f, .53f, .66f, .62f)
            }
            EtaIcon.Alert -> {
                drawCircle(color, size.minDimension * .39f, style = Stroke(1.6.dp.toPx()))
                line(.5f, .29f, .5f, .54f)
                drawCircle(color, .9.dp.toPx(), Offset(center.x, size.height * .70f))
            }
            EtaIcon.Info -> {
                drawCircle(color, size.minDimension * .39f, style = Stroke(1.6.dp.toPx()))
                line(.5f, .47f, .5f, .72f)
                drawCircle(color, .9.dp.toPx(), Offset(center.x, size.height * .32f))
            }
            EtaIcon.Crop -> {
                line(.31f, .13f, .31f, .69f)
                line(.31f, .69f, .87f, .69f)
                line(.13f, .31f, .69f, .31f)
                line(.69f, .31f, .69f, .87f)
            }
        }
    }
}

internal enum class EtaArchConnection(val label: Int) {
    Ready(R.string.eta_chat_arch_connected),
    Connecting(R.string.eta_chat_arch_connecting),
    Starting(R.string.eta_codex_starting),
    Reconnecting(R.string.eta_queue_waiting_network),
    Offline(R.string.eta_codex_wait_to_continue),
    Disconnected(R.string.eta_chat_arch_disconnected),
}

private val etaChatHeaderButtonSize = 44.dp
private val etaChatHeaderVerticalPadding = 8.dp
internal val etaChatHeaderHeight = etaChatHeaderButtonSize + etaChatHeaderVerticalPadding * 2

@Composable
internal fun EtaTopBarChatHeader(
    conversationTitle: String?,
    focusLabel: String?,
    connection: EtaArchConnection,
    canNavigate: Boolean,
    onHistory: () -> Unit,
    onNew: () -> Unit,
    onMore: () -> Unit,
    onFocus: (() -> Unit)?,
    moreMenu: @Composable () -> Unit,
) {
    val colors = etaUi
    val shape = RoundedCornerShape(14.dp)
    val panel = Modifier.height(etaChatHeaderButtonSize).clip(shape).background(colors.surface)
        .border(1.dp, colors.outline.copy(alpha = .8f), shape)
    val dot = when (connection) {
        EtaArchConnection.Ready -> Color(0xff42c977)
        EtaArchConnection.Connecting, EtaArchConnection.Starting, EtaArchConnection.Reconnecting -> Color(0xffe9a43c)
        EtaArchConnection.Disconnected, EtaArchConnection.Offline -> Color(0xffef6a69)
    }
    val connectionLabel = stringResource(connection.label)
    val focusAction = stringResource(R.string.eta_chat_focus_title)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = etaChatHeaderVerticalPadding)) {
        Row(panel.align(Alignment.CenterStart).padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            EtaChatHeaderButton(EtaIcon.ChatMenu, stringResource(R.string.eta_chat_history), onClick = onHistory)
            EtaChatHeaderButton(EtaIcon.NewChat, stringResource(R.string.eta_chat_new), canNavigate, onNew)
        }
        val centre = if (onFocus != null) Modifier.clickable(role = Role.Button, onClickLabel = focusAction, onClick = onFocus)
            else Modifier
        Row(
            panel.align(Alignment.Center).widthIn(max = (maxWidth - 196.dp).coerceAtLeast(74.dp))
                .then(centre).semantics {
                    stateDescription = listOfNotNull(conversationTitle, focusLabel, connectionLabel).joinToString(", ")
                    heading()
                }.padding(horizontal = 15.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            EtaText(stringResource(R.string.eta_chat_wordmark), Modifier.weight(1f, fill = false), size = 17, strong = true, maxLines = 1)
            Box(Modifier.size(9.dp).background(dot, CircleShape))
        }
        Box(Modifier.align(Alignment.CenterEnd)) {
            Box(panel) {
                EtaChatHeaderButton(EtaIcon.More, stringResource(R.string.eta_chat_actions), onClick = onMore)
            }
            moreMenu()
        }
    }
}

@Composable
private fun EtaChatHeaderButton(icon: EtaIcon, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = etaUi
    Box(
        Modifier.size(etaChatHeaderButtonSize).semantics { contentDescription = label }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        EtaMark(icon, if (enabled) colors.text else colors.secondary, Modifier.size(20.dp))
    }
}

@Composable
internal fun EtaModelControl(model: EtaChatModel, modifier: Modifier = Modifier, onModels: () -> Unit) {
    val colors = etaUi
    val console = model.consoleAgent
    val config = model.config
    val localModel = model.consoleSettings.model ?: model.consoleDefaultModel
    val label = when {
        console != null -> console.label
        config != null -> config.modelLabel
        else -> stringResource(R.string.eta_chat_select_model)
    }
    val action = stringResource(if (console == null) R.string.eta_chat_select_model else R.string.eta_console_options_title)
    val shape = RoundedCornerShape(22.dp)
    Box(
        modifier.heightIn(min = 44.dp).clip(shape)
            .semantics { localModel?.let { stateDescription = it } }
            .clickable(enabled = model.canChooseOptions, role = Role.Button, onClickLabel = action, onClick = onModels),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            Modifier.height(32.dp).background(colors.raised, shape).padding(horizontal = 9.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            if (console != null) EtaConsoleMark(console, 14.dp) else config?.let { EtaProviderMark(it.provider, 14.dp) }
            val modelLabel = if (console == null) label else "$label · ${stringResource(R.string.app_name)}"
            EtaText(modelLabel, Modifier.weight(1f, fill = false), size = 12, maxLines = 1)
            EtaMark(EtaIcon.Chevron, colors.secondary, Modifier.size(9.dp))
        }
    }
}

@Composable
internal fun EtaConsoleMark(agent: EtaConsoleAgent, size: Dp) {
    val filter = if (etaUi.monochrome) ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }) else null
    Image(painterResource(agent.icon), contentDescription = null, modifier = Modifier.size(size).clip(CircleShape), colorFilter = filter)
}

@Composable
private fun EtaProviderMark(provider: EtaProviderId, size: Dp) {
    val colors = etaUi
    val mark = Modifier.size(size).clip(CircleShape)
    if (provider == EtaProviderId.CODEX || provider == EtaProviderId.OPENAI) {
        Image(painterResource(R.drawable.agent_codex), contentDescription = null, modifier = mark)
    } else {
        val tint = if (colors.monochrome) colors.accent else when (provider) {
            EtaProviderId.DEEPSEEK -> Color(0xff3654c8)
            else -> Color(0xff665187)
        }
        Box(mark.background(tint).border(1.dp, colors.outline.copy(alpha = .46f), CircleShape), contentAlignment = Alignment.Center) {
            EtaText(provider.label.take(1), size = (size.value * .52f).toInt(), color = if (colors.monochrome) colors.onAccent else Color.White, strong = true)
        }
    }
}

@Composable
internal fun EtaModelPickerSheetContent(
    model: EtaChatModel,
    onNew: (EtaChatSeed) -> Unit,
    onSelect: (EtaConfig) -> Unit,
    onSelectConsole: (EtaConsoleAgent) -> Unit,
    onWorkspace: () -> Unit,
    onAdd: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = etaUi
    val title = stringResource(R.string.eta_chat_drawer_agents)
    val back = stringResource(R.string.eta_chat_back)
    val consoleTitle = stringResource(R.string.eta_console_title)
    val consoleLabels = EtaConsoleAgent.entries.map { it to stringResource(it.title) }
    val profiles = model.profiles
    val selected = model.config
    val selectedConsole = model.consoleAgent
    val close: () -> Unit = { if (!model.saving || model.cancelFavoriteLookup()) onDismiss() }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
            Box(Modifier.fillMaxSize().semantics { contentDescription = back }.clickable(role = Role.Button, onClick = close))
            var query by rememberSaveable { mutableStateOf("") }
            var providerFilter by rememberSaveable { mutableStateOf<EtaProviderId?>(null) }
            var filter by rememberSaveable { mutableStateOf(EtaModelFilter.All) }
            val providers = remember(profiles) { profiles.map(EtaConfig::provider).distinct() }
            val provider = providerFilter?.takeIf { it in providers }
            val matches = remember(profiles, query, provider, filter, consoleLabels, consoleTitle, model.consoleFavorites) {
                etaModelMatches(query, filter, provider, profiles, consoleLabels, consoleTitle, model.consoleFavorites)
            }
            val listState = rememberLazyListState()
            LaunchedEffect(query, provider, filter) { listState.scrollToItem(0) }
            val shape = RoundedCornerShape(topStart = 25.dp, topEnd = 25.dp)
            Column(
                Modifier.align(Alignment.BottomCenter).widthIn(max = 560.dp).fillMaxWidth().heightIn(max = maxHeight * .9f)
                    .clip(shape).background(colors.surface).border(1.dp, colors.outline, shape)
                    .semantics { paneTitle = title }.pointerInput(Unit) { detectTapGestures {} },
            ) {
                Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp, top = 5.dp, bottom = 5.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    EtaText(title, Modifier.weight(1f).semantics { heading() }, size = 22, strong = true)
                    EtaIconButton(EtaIcon.Close, back, onClick = close)
                }
                EtaRule()
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f, fill = false).selectableGroup(), state = listState,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    item(key = "model-search") {
                        EtaField(query, { query = it.etaTextPrefix(128) }, stringResource(R.string.eta_chat_search_models),
                            enabled = !model.saving, icon = EtaIcon.Search)
                    }
                    item {
                        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for ((option, label) in listOf(
                                EtaModelFilter.All to R.string.eta_chat_filter_all, EtaModelFilter.Arch to R.string.eta_workspace_arch,
                                EtaModelFilter.Api to R.string.eta_chat_filter_api,
                            )) {
                                EtaPill(stringResource(label), enabled = !model.saving, selected = filter == option, modifier = Modifier.weight(1f)) {
                                    filter = option
                                    providerFilter = null
                                }
                            }
                        }
                    }
                    if (providers.size > 1 && filter == EtaModelFilter.Api) item {
                        LazyRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            item { EtaPill(stringResource(R.string.eta_chat_filter_all), selected = provider == null) { providerFilter = null } }
                            items(providers) { option ->
                                EtaPill(option.label, selected = provider == option) { providerFilter = option.takeUnless { it == provider } }
                            }
                        }
                    }
                    if (matches.favorites.isNotEmpty()) item(key = "console-favorites") {
                        EtaConsoleFavorites(model, onNew, onDismiss, matches.favorites)
                    }
                    if (matches.agents.isNotEmpty()) {
                        item { EtaText(consoleTitle, Modifier.padding(start = 4.dp, top = 8.dp).semantics { heading() },
                            size = 13, color = colors.secondary, strong = true) }
                        items(matches.agents, key = { (agent, _) -> agent.bin }) { (agent, name) ->
                            val shape = RoundedCornerShape(14.dp)
                            val current = selectedConsole == agent
                            Row(
                                Modifier.fillMaxWidth().clip(shape).background(if (current) colors.accentSoft else colors.raised)
                                    .border(1.dp, if (current) colors.accent else colors.outline, shape)
                                    .clickable(enabled = model.canChooseOptions, role = Role.Button, onClick = { onSelectConsole(agent) }).heightIn(min = 52.dp)
                                    .padding(horizontal = 11.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp),
                            ) {
                                EtaConsoleMark(agent, 23.dp)
                                Column(Modifier.weight(1f)) {
                                    EtaText(name, size = 15, strong = true)
                                    EtaText(stringResource(if (current) R.string.eta_console_options_title else R.string.eta_chat_new),
                                        color = colors.secondary, size = 12)
                                }
                                EtaMark(if (current) EtaIcon.Check else EtaIcon.Plus, if (current) colors.accent else colors.secondary,
                                    Modifier.size(16.dp))
                            }
                        }
                    }
                    if (filter != EtaModelFilter.Arch) item {
                        EtaPill(stringResource(R.string.eta_chat_settings), enabled = model.canChooseOptions, icon = EtaIcon.Settings, onClick = onAdd)
                    }
                    if (query.isBlank()) item {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            EtaPill(stringResource(R.string.eta_workspace_title), enabled = model.canChangeWorkspace,
                                modifier = Modifier.weight(1f, fill = false), icon = EtaIcon.File, onClick = onWorkspace)
                            EtaReasoningControl(model, compact = false)
                        }
                    }
                    if (matches.isEmpty) item {
                        EtaText(stringResource(if (profiles.isEmpty() && filter == EtaModelFilter.Api) R.string.eta_chat_setup else R.string.eta_chat_no_matches),
                            Modifier.padding(horizontal = 3.dp, vertical = 12.dp), color = colors.secondary)
                    }
                    matches.profiles.forEach { (source, models) ->
                        item { EtaText(source.label, Modifier.padding(start = 4.dp, top = 8.dp).semantics { heading() }, size = 13, color = colors.secondary, strong = true) }
                        items(models, key = EtaConfig::profileKey) { config ->
                            val label = config.modelLabel
                            EtaChoice(label, config.model.takeUnless { it.equals(label, ignoreCase = true) },
                                selectedConsole == null && config.profileKey == selected?.profileKey, enabled = model.canChooseOptions) { onSelect(config) }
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
    readConversations: () -> List<EtaConversationSummary>,
    selected: String?,
    canNavigate: Boolean,
    canEditSettings: Boolean,
    showClear: Boolean,
    canClear: Boolean,
    canPin: (String) -> Boolean,
    captureDisplayName: (String) -> String?,
    historyStatus: (String) -> EtaHistoryStatus?,
    searchHistory: suspend (String) -> List<EtaHistoryHit>,
    historicalSearchMessages: suspend (EtaHistoryHit) -> EtaHistoricalSearchTranscript?,
    onSearchHit: (EtaHistoryHit) -> Unit,
    onPin: (String, Boolean) -> Unit,
    onSelect: (String) -> Unit,
    onNew: () -> Unit,
    onAgents: () -> Unit,
    onChatActions: () -> Unit,
    onSettings: () -> Unit,
    onAskClear: () -> Unit,
    onDismiss: () -> Unit,
    scopeTarget: String? = null,
    onWorkshop: (() -> Unit)? = null,
) {
    val colors = etaUi
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val scopeName = remember(scopeTarget) { etaHistoryName(scopeTarget) }
    var query by remember(scopeName) { mutableStateOf("") }
    var archiveHit by remember(scopeName) { mutableStateOf<EtaHistoryHit?>(null) }
    val needle = etaHistoryQuery(query)
    val search by rememberUpdatedState(searchHistory)
    var results by remember(visible, scopeName, needle) { mutableStateOf<List<EtaHistoryHit>?>(null) }
    var searchFailed by remember(visible, scopeName, needle) { mutableStateOf(false) }
    LaunchedEffect(visible, scopeName, needle) {
        if (!visible) {
            query = ""
            archiveHit = null
        } else if (needle.isNotEmpty()) {
            delay(220)
            results = try {
                search(needle)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                searchFailed = true
                emptyList()
            }
        }
    }
    BackHandler(enabled = visible && archiveHit == null && query.isNotEmpty()) {
        query = ""
        focus.clearFocus()
        keyboard?.hide()
    }
    BackHandler(enabled = visible && archiveHit != null) { archiveHit = null }
    val conversationsList = rememberLazyListState()
    val title = stringResource(R.string.eta_chat_title)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = (maxWidth * .74f).coerceIn(minOf(maxWidth, 232.dp), minOf(maxWidth, 332.dp))
        val pinFooter = maxHeight > 350.dp * LocalDensity.current.fontScale
        AnimatedVisibility(visible, enter = fadeIn(), exit = fadeOut()) {
            val dismiss = stringResource(R.string.eta_chat_back)
            Box(Modifier.fillMaxSize().background(colors.scrim).semantics { contentDescription = dismiss }
                .clickable(role = Role.Button, onClick = onDismiss))
        }
        AnimatedVisibility(
            visible, enter = slideInHorizontally { if (rtl) it else -it },
            exit = slideOutHorizontally { if (rtl) it else -it },
        ) {
            Column(
                Modifier.width(width).fillMaxHeight().background(colors.surface)
                    .semantics { paneTitle = title }.pointerInput(Unit) { detectTapGestures {} },
            ) {
                val historical = archiveHit
                if (historical != null) {
                    EtaHistoricalSearchDetail(historical, captureDisplayName, historicalSearchMessages, onBack = { archiveHit = null })
                    return@Column
                }
                Row(
                    Modifier.fillMaxWidth().padding(start = 13.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Box(Modifier.size(25.dp).background(colors.accent, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
                        EtaMark(EtaIcon.Chat, colors.onAccent, Modifier.size(16.dp))
                    }
                    EtaText(title, Modifier.weight(1f).semantics { heading() }, size = 15, strong = true, maxLines = 1)
                    EtaIconButton(EtaIcon.Menu, stringResource(R.string.eta_chat_back), onClick = onDismiss)
                }
                EtaField(query, { query = it.etaTextPrefix(ETA_HISTORY_QUERY_LIMIT) }, stringResource(R.string.eta_chat_search_history),
                    Modifier.padding(start = 12.dp, end = 12.dp, bottom = 5.dp), icon = EtaIcon.Search)
                val conversations = readConversations()
                if (needle.isNotEmpty()) {
                    val found = results
                    val summaries = buildList {
                        for (row in etaHistorySummaryCandidates(conversations, scopeName, found)) {
                            val label = etaConversationTitle(row.title, captureDisplayName)
                            if (etaHistorySummaryMatches(row, label, needle)) add(EtaHistorySummaryMatch(row, label))
                            if (size >= 12) break
                        }
                    }
                    key(needle) {
                        EtaHistorySearchResults(found, searchFailed, canNavigate, captureDisplayName, summaries,
                            summaryRow = { (row, label) ->
                                EtaConversationRow(row, label, selected == row.id, canNavigate, canPin(row.id),
                                    historyStatus(row.id), {
                                        focus.clearFocus(force = true)
                                        keyboard?.hide()
                                        onSelect(row.id)
                                    }, { onPin(row.id, !row.pinned) })
                            },
                            onSelect = { hit ->
                                focus.clearFocus(force = true)
                                keyboard?.hide()
                                if (hit.historicalOnly) archiveHit = hit else onSearchHit(hit)
                            })
                    }
                    return@Column
                }
                val (pinned, recent) = remember(conversations) { conversations.partition(EtaConversationSummary::pinned) }
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f).selectableGroup(),
                    state = conversationsList,
                    contentPadding = PaddingValues(start = 9.dp, end = 9.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    item {
                        EtaDrawerRow(stringResource(R.string.eta_chat_new), EtaIcon.Plus, canNavigate, onClick = onNew)
                    }
                    if (onWorkshop != null) item {
                        EtaDrawerRow(stringResource(R.string.eta_workshop_title), EtaIcon.File, canNavigate, onClick = onWorkshop)
                    }
                    item { EtaDrawerRow(stringResource(R.string.eta_chat_drawer_agents), EtaIcon.Terminal, canEditSettings, onClick = onAgents) }
                    item { EtaDrawerRow(stringResource(R.string.eta_chat_actions), EtaIcon.More, canNavigate, onClick = onChatActions) }
                    if (!pinFooter) item { EtaConversationActions(showClear, canClear, onSettings, onAskClear) }
                    if (conversations.isEmpty()) item {
                        EtaText(stringResource(R.string.eta_chat_history_empty),
                            Modifier.padding(horizontal = 5.dp, vertical = 10.dp), size = 13, color = colors.secondary)
                    }
                    for ((section, rows) in listOf(R.string.eta_chat_drawer_pinned to pinned, R.string.eta_chat_drawer_recent to recent)) {
                        if (rows.isEmpty()) continue
                        item {
                            Column(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 3.dp)) {
                                EtaRule()
                                EtaText(stringResource(section), Modifier.padding(top = 7.dp).semantics { heading() },
                                    size = 13, color = colors.secondary)
                            }
                        }
                        items(rows, key = EtaConversationSummary::id) { conversation ->
                            EtaConversationRow(
                                conversation, etaConversationTitle(conversation.title, captureDisplayName),
                                selected == conversation.id, canNavigate, canPin(conversation.id),
                                historyStatus(conversation.id), { onSelect(conversation.id) }, { onPin(conversation.id, !conversation.pinned) },
                            )
                        }
                    }
                }
                if (pinFooter) {
                    EtaRule()
                    Box(Modifier.padding(horizontal = 9.dp, vertical = 5.dp)) { EtaConversationActions(showClear, canClear, onSettings, onAskClear) }
                }
            }
        }
    }
}

private data class EtaHistorySummaryMatch(val conversation: EtaConversationSummary, val label: String)

@Composable
private fun EtaHistorySearchResults(
    results: List<EtaHistoryHit>?, failed: Boolean, canNavigate: Boolean, captureDisplayName: (String) -> String?,
    summaries: List<EtaHistorySummaryMatch>, summaryRow: @Composable (EtaHistorySummaryMatch) -> Unit,
    onSelect: (EtaHistoryHit) -> Unit,
) {
    LazyColumn(
        Modifier.fillMaxSize().selectableGroup(),
        contentPadding = PaddingValues(start = 9.dp, end = 9.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        if (results == null || failed || (results.isEmpty() && summaries.isEmpty())) item {
            EtaSearchNote(when {
                results == null -> R.string.eta_chat_searching_history
                failed -> R.string.eta_chat_storage_error
                else -> R.string.eta_chat_no_matches
            })
        }
        items(results.orEmpty(), key = { "${it.scopeName}:${it.conversationId}:${it.messageIndex}" }) { hit ->
            EtaHistorySearchRow(hit, canNavigate || hit.historicalOnly, captureDisplayName, onSelect = { onSelect(hit) })
        }
        if (summaries.isNotEmpty()) {
            item {
                Column(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 3.dp)) {
                    EtaRule()
                    EtaText(stringResource(R.string.eta_chat_drawer_conversations),
                        Modifier.padding(top = 7.dp).semantics { heading() }, size = 13, color = etaUi.secondary)
                }
            }
            items(summaries, key = { "summary:${it.conversation.id}" }) { summaryRow(it) }
        }
    }
}

@Composable
private fun EtaSearchNote(label: Int) = EtaText(stringResource(label), Modifier.padding(horizontal = 11.dp, vertical = 10.dp),
    size = 13, color = etaUi.secondary)

@Composable
private fun EtaHistorySearchRow(hit: EtaHistoryHit, enabled: Boolean, captureDisplayName: (String) -> String?, onSelect: () -> Unit) {
    val colors = etaUi
    val target = when {
        hit.historicalOnly -> stringResource(R.string.eta_chat_search_read_only)
        else -> hit.target?.let { captureDisplayName(it) ?: it.removeSuffix(".owl") }
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onSelect)
            .heightIn(min = 52.dp).padding(horizontal = 8.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        EtaMark(when (hit.kind) {
            EtaHistoryMatch.Message, EtaHistoryMatch.Title -> EtaIcon.Chat
            EtaHistoryMatch.Attachment -> EtaIcon.File
            EtaHistoryMatch.Tool -> EtaIcon.Terminal
        }, colors.secondary, Modifier.size(16.dp))
        Column(Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                EtaText(etaConversationTitle(hit.title, captureDisplayName), Modifier.weight(1f), size = 14, maxLines = 1)
                if (target != null) EtaText(target, Modifier.widthIn(max = 90.dp), size = 11, color = colors.secondary, maxLines = 1)
            }
            EtaHistorySnippet(hit)
        }
    }
}

@Composable
private fun EtaHistorySnippet(hit: EtaHistoryHit) {
    val colors = etaUi
    val text = remember(hit, colors) {
        buildAnnotatedString {
            append(hit.snippet)
            addStyle(SpanStyle(color = colors.text, fontWeight = FontWeight.SemiBold), hit.snippetMatch.first, hit.snippetMatch.last + 1)
        }
    }
    BasicText(text, style = TextStyle(color = colors.secondary, fontSize = 12.sp, lineHeight = 18.sp),
        maxLines = 2, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun EtaHistoricalSearchDetail(
    hit: EtaHistoryHit, captureDisplayName: (String) -> String?,
    read: suspend (EtaHistoryHit) -> EtaHistoricalSearchTranscript?, onBack: () -> Unit,
) {
    val colors = etaUi
    var loading by remember(hit) { mutableStateOf(true) }
    var transcript by remember(hit) { mutableStateOf<EtaHistoricalSearchTranscript?>(null) }
    val readCurrent by rememberUpdatedState(read)
    LaunchedEffect(hit) {
        transcript = try {
            readCurrent(hit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        loading = false
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            EtaText(etaConversationTitle(hit.title, captureDisplayName), Modifier.semantics { heading() },
                size = 15, strong = true, maxLines = 1)
            EtaText(stringResource(R.string.eta_chat_search_read_only), size = 12, color = colors.secondary)
        }
        EtaIconButton(EtaIcon.Close, stringResource(R.string.eta_chat_search_back), onClick = onBack)
    }
    EtaRule()
    val saved = transcript
    when {
        loading -> EtaSearchNote(R.string.eta_chat_searching_history)
        saved == null -> EtaSearchNote(R.string.eta_chat_search_saved_unavailable)
        else -> {
            val state = rememberLazyListState(initialFirstVisibleItemIndex = saved.messageIndex)
            LazyColumn(
                Modifier.fillMaxSize(), state = state,
                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                itemsIndexed(saved.messages) { index, message ->
                    val selected = hit.takeIf { index == saved.messageIndex }
                    SelectionContainer { EtaHistoricalSearchMessage(message, selected) }
                }
            }
        }
    }
}

@Composable
private fun EtaHistoricalSearchMessage(message: EtaMessage, selected: EtaHistoryHit?) {
    val colors = etaUi
    Column(
        Modifier.fillMaxWidth().background(if (selected != null) colors.accentSoft else colors.raised, RoundedCornerShape(9.dp))
            .padding(horizontal = 9.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        val label = when (message.role) {
            "user" -> R.string.eta_chat_user
            "activity" -> R.string.eta_chat_activity_log
            else -> R.string.eta_chat_assistant
        }
        EtaText(stringResource(label), size = 13, strong = true)
        if (selected != null) EtaHistorySnippet(selected)
        for (name in message.attachmentNames) EtaText(name, size = 13, color = colors.secondary)
        if (message.text.isNotBlank()) EtaText(message.text, size = 14)
        for (tool in message.journal) {
            EtaText(tool.name, size = 13, strong = true)
            tool.text?.takeIf(String::isNotBlank)?.let { EtaText(it, size = 13, color = colors.secondary) }
        }
    }
}

@Composable
internal fun etaConversationTitle(title: String, captureDisplayName: (String) -> String?): String {
    val target = etaCaptureConversationTarget(title) ?: return title.ifBlank { stringResource(R.string.eta_chat_new) }
    val name = captureDisplayName(target)
    return when {
        !name.isNullOrBlank() -> stringResource(R.string.eta_chat_capture_named_title, name)
        target.toIntOrNull()?.let { it > 0 } == true -> stringResource(R.string.eta_chat_capture_widget_title, target.toInt())
        else -> stringResource(R.string.eta_chat_capture_title)
    }
}

@Composable
private fun EtaConversationActions(showClear: Boolean, canClear: Boolean, onSettings: () -> Unit, onAskClear: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        EtaDrawerRow(stringResource(R.string.eta_chat_drawer_settings), EtaIcon.Settings, true, modifier = Modifier.weight(1f), onClick = onSettings)
        if (showClear) EtaIconButton(EtaIcon.Trash, stringResource(R.string.eta_chat_clear), canClear, onClick = onAskClear)
    }
}

@Composable
private fun EtaDrawerRow(
    label: String, icon: EtaIcon, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    val colors = etaUi
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(9.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        EtaMark(icon, colors.secondary, Modifier.size(17.dp))
        EtaText(label, Modifier.weight(1f), size = 14, color = if (enabled) colors.text else colors.secondary, maxLines = 1)
    }
}

@Composable
private fun EtaConversationRow(
    conversation: EtaConversationSummary, label: String, selected: Boolean, canNavigate: Boolean, canPin: Boolean,
    status: EtaHistoryStatus?, onSelect: () -> Unit, onPin: () -> Unit,
) {
    val colors = etaUi
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(if (selected) colors.accentSoft else Color.Transparent),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).selectable(selected, enabled = canNavigate || selected, role = Role.Tab, onClick = onSelect)
                .heightIn(min = 56.dp).padding(start = 8.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            EtaMark(EtaIcon.Chat, colors.secondary, Modifier.size(16.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    EtaText(label, Modifier.weight(1f), size = 14, strong = selected, maxLines = 1)
                    if (status != null) {
                        val badge = stringResource(when (status) {
                            EtaHistoryStatus.Running -> R.string.eta_chat_status_running
                            EtaHistoryStatus.Waiting -> R.string.eta_chat_status_wait_short
                            EtaHistoryStatus.Ready -> R.string.eta_chat_status_ready
                        })
                        EtaText(badge, Modifier.widthIn(max = 74.dp), color = colors.accent, size = 11, maxLines = 1)
                    }
                }
                if (conversation.preview.isNotBlank()) {
                    EtaText(conversation.preview.replace('\n', ' '), size = 12, color = colors.secondary, maxLines = 1)
                }
            }
        }
        EtaIconButton(
            if (conversation.pinned) EtaIcon.Unpin else EtaIcon.Pin,
            stringResource(if (conversation.pinned) R.string.eta_chat_unpin else R.string.eta_chat_pin, label),
            enabled = canPin, onClick = onPin,
        )
    }
}

@Composable
private fun EtaChoice(title: String, preview: String?, active: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = etaUi
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(if (active) colors.accentSoft else colors.raised)
            .border(1.dp, if (active) colors.accent else colors.outline, shape)
            .selectable(active, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 48.dp).padding(horizontal = 13.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            EtaText(title, size = 16, strong = true, maxLines = if (preview == null) 2 else 1)
            if (preview != null) EtaText(preview, size = 14, color = colors.secondary, maxLines = 2)
        }
        if (active) {
            Box(Modifier.size(22.dp).background(colors.accent, CircleShape), contentAlignment = Alignment.Center) {
                EtaMark(EtaIcon.Check, colors.onAccent, Modifier.size(14.dp))
            }
        }
    }
}

@Composable
private fun EtaRule() = Spacer(Modifier.fillMaxWidth().height(1.dp).background(etaUi.outline))

@Composable
internal fun EtaText(
    text: String,
    modifier: Modifier = Modifier,
    size: Int = 15,
    color: Color = etaUi.text,
    strong: Boolean = false,
    maxLines: Int = Int.MAX_VALUE,
) = BasicText(
    text, modifier,
    style = TextStyle(color = color, fontSize = size.sp, lineHeight = (if (size == 16) 23 else size + 6).sp,
        fontWeight = if (strong) FontWeight.SemiBold else FontWeight.Normal),
    maxLines = maxLines, overflow = TextOverflow.Ellipsis,
)

@Composable
internal fun EtaPill(
    text: String,
    enabled: Boolean = true,
    primary: Boolean = false,
    selected: Boolean? = null,
    modifier: Modifier = Modifier,
    icon: EtaIcon? = null,
    onClick: () -> Unit,
) {
    val colors = etaUi
    val shape = RoundedCornerShape(13.dp)
    val fill = when {
        primary && enabled -> colors.accent
        selected == true -> colors.accentSoft
        else -> colors.raised
    }
    val ink = when {
        !enabled -> colors.secondary
        primary -> colors.onAccent
        selected == true -> colors.accent
        else -> colors.text
    }
    val action = if (selected == null) Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        else Modifier.selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
    Row(
        modifier.heightIn(min = 48.dp).clip(shape).background(fill, shape)
            .border(1.dp, if (selected == true || primary && enabled) colors.accent else colors.outline, shape)
            .then(action).padding(horizontal = 12.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) EtaMark(icon, ink, Modifier.size(17.dp))
        EtaText(text, color = ink, size = 14, strong = primary || selected == true)
    }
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
    icon: EtaIcon? = null,
) {
    val colors = etaUi
    val shape = RoundedCornerShape(13.dp)
    val frame = if (enclosure) Modifier.clip(shape).background(colors.input).border(1.dp, colors.outline, shape) else Modifier
    val search = icon == EtaIcon.Search && !password && !multiline
    val canClear = search && value.isNotEmpty()
    val keyboard = LocalSoftwareKeyboardController.current
    BasicTextField(
        value = value, onValueChange = onChange,
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp).then(frame).semantics { contentDescription = placeholder },
        enabled = enabled, textStyle = TextStyle(color = colors.text, fontSize = 16.sp, lineHeight = 23.sp),
        singleLine = !multiline, maxLines = if (multiline) 5 else 1,
        keyboardOptions = when {
            password -> KeyboardOptions(keyboardType = KeyboardType.Password)
            search -> KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false)
            else -> KeyboardOptions.Default
        },
        keyboardActions = if (search) KeyboardActions(onSearch = { keyboard?.hide() }) else KeyboardActions.Default,
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        cursorBrush = SolidColor(colors.accent),
        decorationBox = { input ->
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = if (canClear) 0.dp else 12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                if (icon != null) EtaMark(icon, colors.secondary, Modifier.size(18.dp))
                Box(Modifier.weight(1f).padding(vertical = 9.dp), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) EtaText(placeholder, size = 16, color = colors.secondary, maxLines = if (multiline) 5 else 1)
                    input()
                }
                if (canClear) EtaIconButton(EtaIcon.Close, stringResource(R.string.home_clear_text), enabled) { onChange("") }
            }
        },
    )
}
