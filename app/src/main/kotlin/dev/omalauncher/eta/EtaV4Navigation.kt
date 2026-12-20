// Copyright © 2026 Mangi-11 and contributors. SPDX-License-Identifier: GPL-3.0-only
// Adapted for Omalauncher from https://github.com/Mangi-11/Eta/blob/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/ui/components/AgentModelPicker.kt#L110-L150
// https://github.com/Mangi-11/Eta/blob/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/ui/components/AgentModelPicker.kt#L649-L756
// https://github.com/Mangi-11/Eta/blob/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/ui/components/pane/ConversationPanePanel.kt#L112-L235
package dev.omalauncher.eta

import androidx.activity.compose.BackHandler
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.combinedClickable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.rotate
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
import androidx.compose.ui.graphics.StrokeJoin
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import dev.omalauncher.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

internal enum class EtaIcon {
    Menu, Close, Collapse, Chevron, Expand, Send, Stop, Pause, Resume, Check, Plus, Search, Settings, Trash, Terminal, Chat, Frame, File, Theme, More,
    Pin, Unpin, Star, Clock, Alert, Info, Crop, ChatMenu, NewChat, Copy, Retry, Workspace, Fullscreen, Globe, Shield, Preferences, MessagePlus, Models,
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
        val stroke = Stroke(1.5.dp.toPx())
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(
            color, Offset(size.width * x1, size.height * y1), Offset(size.width * x2, size.height * y2),
            strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round,
        )
        when (icon) {
            EtaIcon.Pause -> {
                line(.34f, .20f, .34f, .80f)
                line(.66f, .20f, .66f, .80f)
            }
            EtaIcon.Resume -> {
                line(.27f, .17f, .27f, .83f)
                line(.27f, .17f, .80f, .50f)
                line(.27f, .83f, .80f, .50f)
            }
            EtaIcon.Copy -> {
                drawRoundRect(color, Offset(size.width * .32f, size.height * .3f), Size(size.width * .52f, size.height * .57f),
                    CornerRadius(size.minDimension * .09f), style = stroke)
                val rear = Path().apply {
                    moveTo(size.width * .19f, size.height * .66f)
                    quadraticTo(size.width * .14f, size.height * .65f, size.width * .14f, size.height * .57f)
                    lineTo(size.width * .14f, size.height * .23f)
                    quadraticTo(size.width * .14f, size.height * .12f, size.width * .26f, size.height * .12f)
                    lineTo(size.width * .58f, size.height * .12f)
                    quadraticTo(size.width * .65f, size.height * .12f, size.width * .66f, size.height * .17f)
                }
                drawPath(rear, color, style = stroke)
            }
            EtaIcon.Retry -> {
                drawArc(color, 178f, -312f, false, Offset(size.width * .15f, size.height * .15f),
                    Size(size.width * .70f, size.height * .70f), style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round))
                line(.10f, .29f, .15f, .51f)
                line(.15f, .51f, .35f, .43f)
            }
            EtaIcon.Fullscreen -> {
                line(.17f, .42f, .17f, .17f)
                line(.17f, .17f, .42f, .17f)
                line(.58f, .17f, .83f, .17f)
                line(.83f, .17f, .83f, .42f)
                line(.83f, .58f, .83f, .83f)
                line(.83f, .83f, .58f, .83f)
                line(.42f, .83f, .17f, .83f)
                line(.17f, .83f, .17f, .58f)
            }
            EtaIcon.Workspace -> {
                drawRoundRect(color, Offset(size.width * .11f, size.height * .15f), Size(size.width * .78f, size.height * .70f),
                    CornerRadius(size.minDimension * .115f), style = Stroke(1.55.dp.toPx()))
                line(.45f, .16f, .45f, .84f)
                line(.45f, .5f, .88f, .5f)
            }
            EtaIcon.ChatMenu -> {
                drawRoundRect(color, Offset(size.width * .1f, size.height * .13f), Size(size.width * .8f, size.height * .74f),
                    CornerRadius(size.minDimension * .13f), style = stroke)
                val rail = if (rtl) .57f else .43f
                line(rail, .16f, rail, .84f)
                for (y in listOf(.34f, .5f, .66f)) {
                    if (rtl) line(.69f, y, .79f, y) else line(.21f, y, .31f, y)
                }
            }
            EtaIcon.Globe -> {
                drawCircle(color, size.minDimension * .41f, style = stroke)
                drawOval(color, Offset(size.width * .32f, size.height * .09f),
                    Size(size.width * .36f, size.height * .82f), style = stroke)
                line(.11f, .5f, .89f, .5f)
            }
            EtaIcon.Shield, EtaIcon.Preferences, EtaIcon.MessagePlus -> {
                val w = size.width
                val h = size.height
                val outline = Path().apply {
                    when (icon) {
                        EtaIcon.Shield -> {
                            moveTo(w * .5f, h * .06f)
                            lineTo(w * .9f, h * .22f)
                            cubicTo(w * .9f, h * .58f, w * .81f, h * .78f, w * .5f, h * .94f)
                            cubicTo(w * .19f, h * .78f, w * .1f, h * .58f, w * .1f, h * .22f)
                        }
                        EtaIcon.Preferences -> {
                            moveTo(w * .50f, h * .06f)
                            lineTo(w * .88f, h * .28f)
                            lineTo(w * .88f, h * .72f)
                            lineTo(w * .50f, h * .94f)
                            lineTo(w * .12f, h * .72f)
                            lineTo(w * .12f, h * .28f)
                        }
                        else -> {
                            moveTo(w * .24f, h * .72f)
                            cubicTo(-w * .13f, h * .48f, w * .14f, h * .08f, w * .50f, h * .08f)
                            cubicTo(w * 1.04f, h * .08f, w * 1.06f, h * .8f, w * .51f, h * .8f)
                            lineTo(w * .2f, h * .92f)
                        }
                    }
                    close()
                }
                drawPath(outline, color, style = Stroke(1.35.dp.toPx(), join = StrokeJoin.Round))
                when (icon) {
                    EtaIcon.Shield -> {
                        line(.34f, .48f, .45f, .59f)
                        line(.45f, .59f, .67f, .34f)
                    }
                    EtaIcon.Preferences -> drawCircle(color, size.minDimension * .155f, style = stroke)
                    else -> {
                        line(.37f, .44f, .63f, .44f)
                        line(.5f, .31f, .5f, .57f)
                    }
                }
            }
            EtaIcon.Models -> {
                drawRoundRect(color, Offset(size.width * .19f, size.height * .19f), Size(size.width * .62f, size.height * .62f),
                    CornerRadius(size.minDimension * .14f), style = Stroke(1.25.dp.toPx()))
                for (i in 1..2) {
                    val mark = .41f + .18f * (i - 1)
                    line(mark, .07f, mark, .18f)
                    line(mark, .82f, mark, .93f)
                    line(.07f, mark, .18f, mark)
                    line(.82f, mark, .93f, mark)
                }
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
                val plane = Path().apply {
                    moveTo(size.width * .15f, size.height * .43f)
                    lineTo(size.width * .83f, size.height * .13f)
                    quadraticTo(size.width * .9f, size.height * .1f, size.width * .88f, size.height * .2f)
                    lineTo(size.width * .71f, size.height * .85f)
                    lineTo(size.width * .45f, size.height * .62f)
                    lineTo(size.width * .16f, size.height * .5f)
                    close()
                }
                drawPath(plane, color, style = Stroke(1.25.dp.toPx(), join = StrokeJoin.Round))
                line(.45f, .62f, .65f, .4f)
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

private val etaChatHeaderButtonSize = 46.dp
private val etaChatHeaderVerticalPadding = 3.dp
internal val etaChatHeaderHeight = etaChatHeaderButtonSize + etaChatHeaderVerticalPadding * 2

@Composable
internal fun EtaTopBarChatHeader(
    model: EtaChatModel,
    conversationTitle: String?,
    focusLabel: String?,
    connection: EtaArchConnection,
    onHistory: () -> Unit,
    onNew: () -> Unit,
    onMore: () -> Unit,
    onModels: () -> Unit,
    onSelect: (EtaConfig) -> Unit,
    onAgents: () -> Unit,
    moreMenu: @Composable () -> Unit,
) {
    val state = listOfNotNull(conversationTitle, focusLabel, stringResource(connection.label)).joinToString(", ")
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val scale = LocalDensity.current.fontScale
        val showNew = etaHeaderShowsNewChat(maxWidth.value, scale)
        val balance = (maxWidth - 164.dp - 146.dp * scale).coerceIn(0.dp, etaChatHeaderButtonSize)
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = etaChatHeaderVerticalPadding),
            verticalAlignment = Alignment.CenterVertically) {
            EtaChatHeaderButton(EtaIcon.ChatMenu, stringResource(R.string.eta_chat_history), onClick = onHistory)
            if (showNew) Spacer(Modifier.width(balance))
            Box(Modifier.weight(1f).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
                EtaModelChip(model, state, onModels, onSelect, onAgents)
            }
            if (showNew) EtaChatHeaderButton(EtaIcon.NewChat, stringResource(R.string.eta_chat_new), !model.loading, onNew)
            Box {
                EtaChatHeaderButton(EtaIcon.More, stringResource(R.string.eta_chat_actions), onClick = onMore)
                moreMenu()
            }
        }
    }
}

@Composable
private fun EtaChatHeaderButton(icon: EtaIcon, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = etaUi
    val tag = when (icon) {
        EtaIcon.ChatMenu -> "eta_history_button"
        EtaIcon.Workspace -> "eta_workspace_button"
        EtaIcon.MessagePlus -> "eta_new_button"
        EtaIcon.NewChat -> "eta_header_new"
        EtaIcon.Preferences -> "eta_history_settings"
        EtaIcon.Shield -> "eta_history_access"
        EtaIcon.Close -> "eta_history_close"
        else -> "eta_actions_button"
    }
    Box(
        Modifier.size(etaChatHeaderButtonSize).clip(CircleShape).testTag(tag).semantics { contentDescription = label }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        val ink = if (enabled) colors.text else colors.secondary
        if (icon == EtaIcon.ChatMenu || icon == EtaIcon.NewChat || icon == EtaIcon.More) {
            EtaMark(icon, ink, Modifier.size(21.dp).rotate(if (icon == EtaIcon.More) 90f else 0f))
        } else Box(Modifier.size(36.dp).background(colors.raised, CircleShape)
            .border(.5.dp, colors.outline.copy(alpha = .65f), CircleShape), contentAlignment = Alignment.Center) {
            EtaMark(icon, ink, Modifier.size(20.dp))
        }
    }
}

@Composable
internal fun EtaConsoleMark(agent: EtaConsoleAgent, size: Dp) {
    val filter = remember { ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }) }
    Image(painterResource(agent.icon), contentDescription = null, modifier = Modifier.size(size).clip(CircleShape), colorFilter = filter)
}

@Composable
internal fun EtaProviderMark(provider: EtaProviderId, size: Dp) {
    val colors = etaUi
    val shape = RoundedCornerShape(8.dp)
    Box(Modifier.size(size).background(colors.input, shape).border(.5.dp, colors.outline.copy(alpha = .64f), shape),
        contentAlignment = Alignment.Center) {
        if (provider == EtaProviderId.CUSTOM) EtaMark(EtaIcon.Terminal, colors.text, Modifier.size(size * .66f))
        else EtaText(provider.label.take(1), size = (size.value * .52f).toInt(), color = colors.text, strong = true, maxLines = 1)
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
    val consoleTitle = stringResource(R.string.eta_console_title)
    val consoleLabels = EtaConsoleAgent.entries.map { it to stringResource(it.title) }
    val profiles = model.profiles
    val selected = model.config
    val selectedConsole = model.consoleAgent
    val close: () -> Unit = { if (!model.saving || model.cancelFavoriteLookup()) onDismiss() }
    EtaMobileSheet(title, close) {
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
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f, fill = false).testTag("eta_model_picker"), state = listState,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            item(key = "model-search") {
                EtaField(query, { query = it.etaTextPrefix(128) }, stringResource(R.string.eta_chat_search_models),
                    enabled = !model.saving, icon = EtaIcon.Search)
            }
            item {
                Row(Modifier.fillMaxWidth().padding(top = 4.dp).clip(EtaShapes.control)
                    .background(colors.background.copy(alpha = .62f)).padding(4.dp).selectableGroup()) {
                    for ((option, label) in listOf(
                        EtaModelFilter.All to R.string.eta_chat_filter_all, EtaModelFilter.Arch to R.string.eta_workspace_arch,
                        EtaModelFilter.Api to R.string.eta_chat_filter_api,
                    )) {
                        val active = filter == option
                        val fill by animateColorAsState(if (active) colors.raised else Color.Transparent, tween(150))
                        Box(
                            Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(fill)
                                .selectable(active, enabled = !model.saving, role = Role.Tab) {
                                    filter = option
                                    providerFilter = null
                                }
                                .heightIn(min = 40.dp).padding(horizontal = 4.dp, vertical = 3.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            EtaText(stringResource(label), size = 14, strong = active, maxLines = 2,
                                color = if (active) colors.text else colors.secondary)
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
            matches.profiles.forEach { (source, models) ->
                item {
                    Row(Modifier.padding(start = 9.dp, top = 7.dp, bottom = 1.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        EtaProviderMark(source, 22.dp)
                        EtaText(source.label, Modifier.weight(1f).semantics { heading() }, size = 13, color = colors.secondary, strong = true)
                    }
                }
                items(models, key = EtaConfig::profileKey) { config ->
                    val (name, detail) = etaProfileCaption(config)
                    EtaChoice(name, detail, selectedConsole == null && config.profileKey == selected?.profileKey,
                        enabled = model.canChooseOptions) { onSelect(config) }
                }
            }
            if (matches.agents.isNotEmpty()) {
                item { EtaOptionHeading(R.string.eta_console_title, first = matches.profiles.isEmpty()) }
                items(matches.agents, key = { (agent, _) -> agent.bin }) { (agent, name) ->
                    val current = selectedConsole == agent
                    Row(
                        Modifier.fillMaxWidth().clip(EtaShapes.row).background(if (current) colors.raised else Color.Transparent)
                            .clickable(enabled = model.canChooseOptions, role = Role.Button, onClick = { onSelectConsole(agent) })
                            .heightIn(min = 48.dp).padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        EtaConsoleMark(agent, 22.dp)
                        Column(Modifier.weight(1f)) {
                            EtaText(name, size = 15, strong = current)
                            if (current) EtaText(stringResource(R.string.eta_console_options_title), color = colors.secondary, size = 12)
                        }
                        EtaMark(if (current) EtaIcon.Check else EtaIcon.Plus, if (current) colors.accent else colors.secondary,
                            Modifier.size(17.dp))
                    }
                }
            }
            if (matches.isEmpty) item {
                EtaText(stringResource(if (profiles.isEmpty() && filter == EtaModelFilter.Api) R.string.eta_chat_setup else R.string.eta_chat_no_matches),
                    Modifier.padding(horizontal = 9.dp, vertical = 10.dp), color = colors.secondary)
            }
            if (filter != EtaModelFilter.Arch || query.isBlank()) item {
                Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp).height(.5.dp)
                    .background(colors.outline.copy(alpha = .56f)))
            }
            if (filter != EtaModelFilter.Arch) item {
                EtaActionRow(stringResource(R.string.eta_chat_settings), EtaIcon.Settings, enabled = model.canChooseOptions, onClick = onAdd)
            }
            if (query.isBlank()) item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    EtaActionRow(stringResource(R.string.eta_workspace_title), EtaIcon.File, enabled = model.canChangeWorkspace,
                        modifier = Modifier.weight(1f), onClick = onWorkspace)
                    EtaReasoningControl(model, compact = false)
                }
            }
        }
    }
}

@Composable
internal fun EtaConversationPanePanel(
    model: EtaChatModel,
    onDelete: (String) -> Unit,
    visible: Boolean,
    conversations: List<EtaConversationSummary>,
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
    onTasks: () -> Unit,
    onAccess: () -> Unit,
    onDesk: () -> Unit,
    onProject: () -> Unit,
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
    BackHandler(enabled = visible && archiveHit != null) { archiveHit = null }
    val conversationsList = rememberLazyListState()
    val title = stringResource(R.string.eta_chat_assistant)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = etaPaneWidth(maxWidth, LocalDensity.current.fontScale)
        val showDismiss = width >= maxWidth - 24.dp
        val footerActions = maxHeight >= 185.dp && width >= 226.dp
        AnimatedVisibility(visible, enter = fadeIn(), exit = fadeOut()) {
            val dismiss = stringResource(R.string.eta_chat_back)
            Box(Modifier.fillMaxSize().background(colors.scrim.copy(alpha = .52f)).semantics { contentDescription = dismiss }
                .clickable(role = Role.Button, onClick = onDismiss))
        }
        AnimatedVisibility(
            visible, enter = slideInHorizontally(tween(210)) { if (rtl) it else -it },
            exit = slideOutHorizontally(tween(210)) { if (rtl) it else -it },
        ) {
            val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
            val prefs = remember(context) { context.etaAppearancePreferences() }
            var preview by remember(prefs) { mutableStateOf(prefs.getBoolean("history.preview", true)) }
            var compact by remember(prefs) { mutableStateOf(prefs.getBoolean("history.compact", false)) }
            var options by remember(scopeName) { mutableStateOf(false) }
            var actionId by remember(scopeName) { mutableStateOf<String?>(null) }
            val action = actionId?.let { id -> conversations.find { it.id == id } }
            val zone = java.time.ZoneId.systemDefault()
            val today = java.time.LocalDate.now(zone)
            val groups = remember(conversations, zone, today) {
                conversations.groupBy { etaHistoryGroup(it, today, zone) }
            }
            if (options && visible) EtaHistoryOptions(
                canNavigate, canEditSettings, preview, compact,
                changePreview = { preview = it; prefs.edit { putBoolean("history.preview", it) } },
                changeCompact = { compact = it; prefs.edit { putBoolean("history.compact", it) } },
                onWorkshop, onAgents, onChatActions, if (showClear && canClear) onAskClear else null,
                onClose = { options = false },
            )
            if (action != null && visible) {
                val status = historyStatus(action.id)
                val allowDelete = if (selected == action.id) canClear else canNavigate &&
                    status != EtaHistoryStatus.Waiting && status != EtaHistoryStatus.Running
                EtaHistoryItemActions(action, etaDrawerLabel(action, captureDisplayName), canPin(action.id), allowDelete,
                    onPin = { onPin(action.id, !action.pinned) },
                    onRename = { model.renameConversation(action.id, it) }, onDelete = { onDelete(action.id) },
                    onClose = { actionId = null })
            }
            Column(
                Modifier.width(width).fillMaxHeight().testTag("eta_history_drawer").background(colors.surface)
                    .semantics { paneTitle = title }.pointerInput(Unit) { detectTapGestures {} },
            ) {
                val historical = archiveHit
                if (historical != null) {
                    EtaHistoricalSearchDetail(historical, captureDisplayName, historicalSearchMessages, onBack = { archiveHit = null })
                    return@Column
                }
                Row(
                    Modifier.fillMaxWidth().padding(start = 11.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                        val gray = remember { ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }) }
                        Image(painterResource(R.drawable.ic_eta_mascot), null, Modifier.requiredSize(48.dp),
                            colorFilter = gray.takeIf { colors.monochrome })
                    }
                    EtaText(title, Modifier.weight(1f).padding(start = 5.dp).semantics { heading() }, size = 19, strong = true, maxLines = 1)
                    EtaChatHeaderButton(EtaIcon.MessagePlus, stringResource(R.string.eta_chat_new), canNavigate, onNew)
                    Box(Modifier.testTag("eta_history_options")) {
                        EtaChatHeaderButton(EtaIcon.More, stringResource(R.string.eta_chat_more), onClick = { options = true })
                    }
                    if (showDismiss) EtaChatHeaderButton(EtaIcon.Close, stringResource(R.string.eta_chat_back), onClick = onDismiss)
                }
                val bar: @Composable () -> Unit = {
                    val searching = needle.isNotEmpty()
                    Row(Modifier.fillMaxWidth().testTag("eta_history_search_bar").padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        EtaField(query, { query = it.etaTextPrefix(ETA_HISTORY_QUERY_LIMIT) }, stringResource(R.string.eta_chat_search_history),
                            Modifier.weight(1f).clip(CircleShape).background(colors.raised),
                            enclosure = false, icon = EtaIcon.Search, small = true)
                        if (searching) {
                            EtaIconButton(EtaIcon.Close, stringResource(R.string.eta_chat_back)) { query = "" }
                        } else {
                            if (footerActions) EtaChatHeaderButton(EtaIcon.Shield, stringResource(R.string.eta_ws_privacy), onClick = onAccess)
                            EtaChatHeaderButton(EtaIcon.Preferences, stringResource(R.string.eta_chat_drawer_settings), onClick = onSettings)
                        }
                    }
                }
                val rowContent: @Composable (EtaConversationSummary, String) -> Unit = { row, label ->
                    EtaConversationRow(row, label, selected == row.id, canNavigate,
                        historyStatus(row.id), preview, compact, onSelect = {
                            focus.clearFocus(force = true)
                            keyboard?.hide()
                            onSelect(row.id)
                        }, onActions = { actionId = row.id })
                }
                if (needle.isNotEmpty()) {
                    val found = results
                    val summaries = buildList {
                        for (row in etaHistorySummaryCandidates(conversations, scopeName, found)) {
                            val label = etaDrawerLabel(row, captureDisplayName)
                            if (etaHistorySummaryMatches(row, label, needle)) add(EtaHistorySummaryMatch(row, label))
                            if (size >= 12) break
                        }
                    }
                    key(needle) {
                        EtaHistorySearchResults(found, searchFailed, canNavigate, captureDisplayName, summaries,
                            summaryRow = { (row, label) -> rowContent(row, label) },
                            onSelect = { hit ->
                                focus.clearFocus(force = true)
                                keyboard?.hide()
                                if (hit.historicalOnly) archiveHit = hit else onSearchHit(hit)
                            })
                    }
                    bar()
                    return@Column
                }
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f).selectableGroup(),
                    state = conversationsList,
                    contentPadding = PaddingValues(start = 9.dp, end = 9.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    item("eta-places") {
                        EtaDrawerLinks(model, canEditSettings, onAgents, onTasks, onDesk, onProject,
                            onAccess.takeUnless { footerActions })
                    }
                    if (conversations.isEmpty()) item {
                        EtaText(stringResource(R.string.eta_chat_history_empty),
                            Modifier.padding(horizontal = 10.dp, vertical = 16.dp), size = 14, color = colors.secondary)
                    }
                    for (group in EtaHistoryGroup.entries) {
                        val rows = groups[group] ?: continue
                        item(key = group.name) {
                            EtaText(stringResource(group.label), Modifier.padding(start = 10.dp, top = 13.dp, bottom = 4.dp)
                                .semantics { heading() }, strong = true, size = 13, color = colors.secondary)
                        }
                        items(rows, key = EtaConversationSummary::id) { row ->
                            rowContent(row, etaDrawerLabel(row, captureDisplayName))
                        }
                    }
                }
                bar()
            }
        }
    }
}

@Composable
private fun etaDrawerLabel(row: EtaConversationSummary, captureDisplayName: (String) -> String?): String =
    if (row.renamed) row.title else {
        val title = etaConversationTitle(row.title, captureDisplayName)
        remember(title) { etaHistoryShortTitle(title).ifBlank { title } }
    }

private data class EtaHistorySummaryMatch(val conversation: EtaConversationSummary, val label: String)

@Composable
private fun ColumnScope.EtaHistorySearchResults(
    results: List<EtaHistoryHit>?, failed: Boolean, canNavigate: Boolean, captureDisplayName: (String) -> String?,
    summaries: List<EtaHistorySummaryMatch>, summaryRow: @Composable (EtaHistorySummaryMatch) -> Unit,
    onSelect: (EtaHistoryHit) -> Unit,
) {
    LazyColumn(
        Modifier.fillMaxWidth().weight(1f).selectableGroup(),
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
private fun EtaConversationRow(
    conversation: EtaConversationSummary, label: String, selected: Boolean, canNavigate: Boolean,
    status: EtaHistoryStatus?, preview: Boolean, compact: Boolean, onSelect: () -> Unit, onActions: () -> Unit,
) {
    val colors = etaUi
    val details = if (preview && !compact) remember(conversation.preview) { etaHistoryPlainText(conversation.preview) } else ""
    val actionLabel = stringResource(R.string.eta_chat_actions)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp))
            .background(if (selected) colors.raised else Color.Transparent)
            .testTag("eta_history_item").semantics { this.selected = selected }
            .combinedClickable(enabled = canNavigate || selected, role = Role.Tab, onClick = onSelect,
                onLongClickLabel = actionLabel, onLongClick = onActions)
            .heightIn(min = if (compact) 44.dp else 51.dp)
            .padding(horizontal = 10.dp, vertical = if (compact) 5.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        if (conversation.pinned || !compact) {
            EtaMark(if (conversation.pinned) EtaIcon.Pin else EtaIcon.Chat,
                if (selected) colors.text else colors.secondary, Modifier.size(17.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                EtaText(label, Modifier.weight(1f), size = if (compact) 14 else 15, strong = selected, maxLines = 1)
                if (status != null) {
                    val badge = stringResource(when (status) {
                        EtaHistoryStatus.Running -> R.string.eta_chat_status_running
                        EtaHistoryStatus.Waiting -> R.string.eta_chat_status_wait_short
                        EtaHistoryStatus.Ready -> R.string.eta_chat_status_ready
                    })
                    EtaText(badge, Modifier.widthIn(max = 74.dp), color = colors.accent, size = 11, maxLines = 1)
                }
            }
            if (details.isNotBlank() && details != label) EtaText(details, size = 13, color = colors.secondary, maxLines = 1)
        }
    }
}

@Composable
internal fun EtaChoice(title: String, preview: String?, active: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = etaUi
    val shape = EtaShapes.row
    Row(
        Modifier.fillMaxWidth().clip(shape).background(if (active) colors.raised else Color.Transparent)
            .selectable(active, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 46.dp).padding(horizontal = 11.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            EtaText(title, size = 15, strong = active, maxLines = 2)
            if (preview != null) EtaText(preview, size = 13, color = colors.secondary, maxLines = 2)
        }
        if (active) {
            Box(Modifier.size(22.dp).background(colors.accent, CircleShape), contentAlignment = Alignment.Center) {
                EtaMark(EtaIcon.Check, colors.onAccent, Modifier.size(14.dp))
            }
        }
    }
}

@Composable
internal fun EtaRule() = Spacer(Modifier.fillMaxWidth().height(1.dp).background(etaUi.outline))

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
    style = TextStyle(color = color, fontSize = size.sp, lineHeight = (size + if (size >= 16) 6 else 5).sp,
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
    val shape = EtaShapes.control
    val fill = when {
        primary && enabled -> colors.accent
        selected == true -> colors.accentSoft
        selected == false -> Color.Transparent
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
        modifier.heightIn(min = if (primary) 46.dp else 44.dp).clip(shape).background(fill)
            .then(if (selected != null) Modifier.border(.75.dp, if (selected) colors.accent else colors.outline, shape) else Modifier)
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
    small: Boolean = false,
) {
    val colors = etaUi
    val shape = EtaShapes.control
    val frame = if (enclosure) Modifier.clip(shape).background(colors.input).border(.6.dp, colors.outline, shape) else Modifier
    BasicTextField(
        value = value, onValueChange = onChange,
        modifier = modifier.fillMaxWidth().heightIn(min = if (small) 40.dp else 48.dp).then(frame).semantics { contentDescription = placeholder },
        enabled = enabled, textStyle = TextStyle(color = colors.text, fontSize = if (small) 13.sp else 16.sp, lineHeight = if (small) 19.sp else 23.sp),
        singleLine = !multiline, maxLines = if (multiline) 5 else 1,
        keyboardOptions = if (password) KeyboardOptions(keyboardType = KeyboardType.Password) else KeyboardOptions.Default,
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        cursorBrush = SolidColor(colors.accent),
        decorationBox = { input ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                if (icon != null) EtaMark(icon, colors.secondary, Modifier.size(if (small) 15.dp else 18.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) EtaText(placeholder, size = if (small) 12 else 16, color = colors.secondary, maxLines = if (multiline) 5 else 1)
                    input()
                }
            }
        },
    )
}
