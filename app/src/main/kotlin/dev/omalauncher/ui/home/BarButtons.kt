package dev.omalauncher.ui.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import dev.omalauncher.R
import dev.omalauncher.bar.BarButton
import dev.omalauncher.bar.BarDesign
import dev.omalauncher.eta.EtaIcon
import dev.omalauncher.eta.EtaMark
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame

internal const val BAR_CELL = 44
internal data class BarSlot(val button: BarButton, val tag: String)
internal data class BarSlots(val left: List<BarSlot>, val right: List<BarSlot>, val more: List<BarSlot>)

internal fun barSlots(design: BarDesign, freeDp: Int, typing: Boolean = false): BarSlots {
    if (typing && freeDp < BAR_CELL) return NoButtons
    val left = design.left.mapIndexed { index, button -> BarSlot(button, "bar_left_$index") }
    val right = design.right.mapIndexed { index, button -> BarSlot(button, "bar_right_$index") }
    val cells = (freeDp / BAR_CELL).coerceAtLeast(1)
    if (left.size + right.size <= cells) return BarSlots(left, right, emptyList())
    val visible = cells - 1
    val l = minOf(left.size, maxOf((visible + 1) / 2, visible - right.size))
    val r = visible - l
    return BarSlots(left.take(l), right.take(r), left.drop(l) + right.drop(r))
}

@Composable
internal fun barMotion(animation: String, active: Boolean, pressed: Boolean = false): Modifier {
    if (animation == "none") return Modifier
    val amount = animateFloatAsState(if (active) 1f else 0f, tween(145), label = "bar")
    return Modifier.graphicsLayer {
        if (animation == "fade") alpha = if (pressed) 1f - .42f * amount.value else .88f + .12f * amount.value
        else {
            scaleX = if (pressed) 1f - .15f * amount.value else .98f + .02f * amount.value
            scaleY = scaleX
        }
    }
}

@Composable
private fun BarSlotView(
    slot: BarSlot,
    tint: Color,
    animation: String,
    dispatch: ((String) -> Unit)?,
    expanded: Boolean = false,
) {
    val button = slot.button
    val label = barLabel(if (button.tap == "none") button.icon else button.tap)
    val hold = button.hold.takeIf { it != "none" }
    val holdLabel = hold?.let { barLabel(it) }
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val base = if (expanded) Modifier.fillMaxWidth() else Modifier.size(BAR_CELL.dp).clip(CircleShape)
    val modifier = base.semantics { contentDescription = label }.testTag(slot.tag)
    val target = when {
        dispatch == null || (button.tap == "none" && hold == null) -> modifier
        else -> modifier.combinedClickable(
            interactionSource = source, indication = androidx.compose.foundation.LocalIndication.current, role = Role.Button,
            onLongClickLabel = holdLabel, onLongClick = hold?.let { action -> { dispatch(action) } },
            onClick = { if (button.tap != "none") dispatch(button.tap) },
        )
    }
    Row(target, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(BAR_CELL.dp).then(barMotion(animation, pressed, pressed = true)), contentAlignment = Alignment.Center) {
            BarSymbol(button.icon, button.size, tint)
        }
        if (expanded) Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            BasicText(label, style = Mono.copy(color = tint))
            if (holdLabel != null) BasicText(stringResource(R.string.bar_hold) + " · " + holdLabel,
                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
        }
    }
}

@Composable
internal fun BarButtons(
    buttons: List<BarSlot>,
    tint: Color,
    animation: String,
    dispatch: ((String) -> Unit)?,
) {
    for (slot in buttons) key(slot) { BarSlotView(slot, tint, animation, dispatch) }
}

@Composable
internal fun BarOverflow(
    buttons: List<BarSlot>,
    tint: Color,
    animation: String,
    dispatch: ((String) -> Unit)?,
) {
    if (buttons.isEmpty()) return
    var open by remember(buttons) { mutableStateOf(false) }
    val title = stringResource(R.string.eta_chat_more)
    Box(Modifier.size(BAR_CELL.dp).testTag("bar_overflow").clip(CircleShape)
        .semantics { contentDescription = title }.clickable(role = Role.Button) { open = true },
        contentAlignment = Alignment.Center) {
        EtaMark(EtaIcon.More, tint, Modifier.size(22.dp))
        if (open) Popup(
            alignment = Alignment.BottomEnd, onDismissRequest = { open = false },
            properties = PopupProperties(focusable = true),
        ) {
            Column(Modifier.width(256.dp).frame(1.dp, Palette.muted, Palette.background)
                .verticalScroll(rememberScrollState()).padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)) {
                for (slot in buttons) key(slot) {
                    BarSlotView(slot, Palette.foreground, animation, dispatch?.let { execute ->
                        { action -> open = false; execute(action) }
                    }, expanded = true)
                }
            }
        }
    }
}
