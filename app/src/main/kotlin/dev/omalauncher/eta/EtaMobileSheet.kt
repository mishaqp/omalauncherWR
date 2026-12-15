package dev.omalauncher.eta

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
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
    Dialog(
        onDismissRequest = onBack ?: onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false,
            securePolicy = if (secure) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
            Box(Modifier.fillMaxSize().pointerInput(onClose) { detectTapGestures { onClose() } })
            val titleLines = if (maxHeight < 360.dp) 1 else 2
            val shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
            Column(
                Modifier.align(Alignment.BottomCenter).widthIn(max = 540.dp).fillMaxWidth().heightIn(max = maxHeight)
                    .clip(shape).background(colors.surface).border(1.dp, colors.outline, shape)
                    .semantics { paneTitle = title }.pointerInput(Unit) { detectTapGestures {} },
            ) {
                Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp).size(28.dp, 3.dp).background(colors.outline, CircleShape))
                Row(
                    Modifier.fillMaxWidth().padding(start = if (onBack == null) 18.dp else 3.dp, end = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onBack != null) EtaIconButton(EtaIcon.Collapse, stringResource(R.string.eta_chat_back), onClick = onBack)
                    EtaText(title, Modifier.weight(1f).semantics { heading() }, size = 21, strong = true, maxLines = titleLines)
                    EtaIconButton(EtaIcon.Close, stringResource(R.string.home_news_close), onClick = onClose)
                }
                content()
            }
        }
    }
}

@Composable
internal fun EtaActionRow(
    title: String, icon: EtaIcon, detail: String? = null, enabled: Boolean = true, prominent: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = etaUi
    val shape = RoundedCornerShape(15.dp)
    val ink = if (enabled) colors.text else colors.secondary
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(shape).background(if (prominent) colors.accentSoft else colors.raised)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        EtaMark(icon, if (enabled) colors.accent else colors.secondary, Modifier.size(19.dp))
        Column(Modifier.weight(1f)) {
            EtaText(title, size = 15, strong = prominent, color = ink)
            detail?.let { EtaText(it, size = 12, color = colors.secondary, maxLines = 2) }
        }
        EtaMark(EtaIcon.Chevron, colors.secondary, Modifier.size(12.dp))
    }
}
