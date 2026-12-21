package dev.omalauncher.eta

import androidx.compose.foundation.background
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.omalauncher.R

@Composable
internal fun EtaMobileSheet(
    title: String,
    onClose: () -> Unit,
    onBack: (() -> Unit)? = null,
    secure: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = etaUi
    val dismiss = stringResource(R.string.eta_ws_dismiss)
    Dialog(
        onDismissRequest = onBack ?: onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false,
            securePolicy = if (secure) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
            Box(Modifier.fillMaxSize().semantics { contentDescription = dismiss }.clickable(role = Role.Button, onClick = onClose))
            val shape = EtaShapes.panel
            val reveal = remember { Animatable(0f) }
            LaunchedEffect(reveal) { reveal.animateTo(1f, tween(180)) }
            Column(
                Modifier.align(Alignment.BottomCenter).widthIn(max = 568.dp).fillMaxWidth().heightIn(max = maxHeight)
                    .padding(horizontal = 6.dp, vertical = 4.dp)
                    .graphicsLayer {
                        translationY = (1f - reveal.value) * 24.dp.toPx()
                        alpha = .6f + .4f * reveal.value
                    }
                    .clip(shape).background(colors.surface).border(.5.dp, colors.outline.copy(alpha = .64f), shape)
                    .semantics { paneTitle = title }.pointerInput(Unit) { detectTapGestures {} },
            ) {
                Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp).size(32.dp, 3.dp).background(colors.secondary.copy(alpha = .44f), CircleShape))
                Row(
                    Modifier.fillMaxWidth().padding(start = if (onBack == null) 18.dp else 3.dp, end = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onBack != null) EtaIconButton(EtaIcon.Collapse, stringResource(R.string.eta_chat_back), onClick = onBack)
                    EtaText(title, Modifier.weight(1f).semantics { heading() }, size = 19, strong = true, maxLines = 2)
                    EtaIconButton(EtaIcon.Close, dismiss, onClick = onClose)
                }
                content()
            }
        }
    }
}

@Composable
internal fun EtaActionRow(
    title: String, icon: EtaIcon, detail: String? = null, enabled: Boolean = true, prominent: Boolean = false,
    modifier: Modifier = Modifier,
    detailMaxLines: Int = 2,
    onClick: () -> Unit,
) {
    val colors = etaUi
    val shape = EtaShapes.row
    val ink = if (enabled) colors.text else colors.secondary
    Row(
        modifier.fillMaxWidth().heightIn(min = 46.dp).clip(shape)
            .background(if (prominent) colors.accentSoft else Color.Transparent)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        EtaMark(icon, if (enabled) ink else ink.copy(alpha = .6f), Modifier.size(19.dp))
        Column(Modifier.weight(1f)) {
            EtaText(title, size = 15, strong = prominent, color = ink)
            detail?.let { EtaText(it, size = 12, color = colors.secondary, maxLines = detailMaxLines) }
        }
        val rotation = if (LocalLayoutDirection.current == LayoutDirection.Rtl) 90f else -90f
        EtaMark(EtaIcon.Chevron, if (enabled) colors.secondary else colors.secondary.copy(alpha = .4f),
            Modifier.size(14.dp).rotate(rotation))
    }
}

@Composable
internal fun EtaOptionHeading(title: Int, first: Boolean = false) {
    val colors = etaUi
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
        if (!first) Box(Modifier.fillMaxWidth().padding(vertical = 6.dp).height(.5.dp).background(colors.outline.copy(alpha = .56f)))
        EtaText(stringResource(title), Modifier.padding(top = 2.dp, bottom = 1.dp).semantics { heading() },
            size = 13, color = colors.secondary, strong = true)
    }
}
