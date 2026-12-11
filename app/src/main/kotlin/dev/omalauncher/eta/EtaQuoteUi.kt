package dev.omalauncher.eta

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.omalauncher.R

@Composable
internal fun Modifier.etaQuoteLongPress(onQuote: () -> Unit): Modifier {
    val action by rememberUpdatedState(onQuote)
    val label = stringResource(R.string.eta_quote_reply)
    return semantics { onLongClick(label) { action(); true } }.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown()
            val held = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
            held.consume()
            action()
        }
    }
}

@Composable
internal fun EtaQuotePreview(quote: EtaQuote, onRemove: () -> Unit, modifier: Modifier = Modifier) {
    val colors = etaUi
    Row(
        modifier.fillMaxWidth().padding(horizontal = 8.dp).clip(RoundedCornerShape(8.dp)).background(colors.raised),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EtaQuoteExcerpt(quote, Modifier.weight(1f))
        EtaIconButton(EtaIcon.Close, stringResource(R.string.eta_quote_remove), onClick = onRemove)
    }
}

@Composable
internal fun EtaQuoteExcerpt(quote: EtaQuote, modifier: Modifier = Modifier, onJump: (() -> Unit)? = null) {
    val colors = etaUi
    val action = if (onJump == null) Modifier else {
        val label = stringResource(R.string.eta_quote_jump)
        Modifier.clickable(role = Role.Button, onClickLabel = label, onClick = onJump).heightIn(min = 48.dp)
    }
    Row(
        modifier.clip(RoundedCornerShape(5.dp)).background(colors.raised).then(action).drawBehind {
            val width = 3.dp.toPx()
            val left = if (layoutDirection == LayoutDirection.Rtl) size.width - width else 0f
            drawRect(colors.accent, Offset(left, 0f), Size(width, size.height))
        }.padding(start = 9.dp, end = 7.dp, top = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        EtaText(quote.excerpt, Modifier.weight(1f, fill = false), size = 12, color = colors.secondary, maxLines = 2)
        if (onJump != null) EtaMark(EtaIcon.Collapse, colors.accent, Modifier.size(11.dp))
    }
}
