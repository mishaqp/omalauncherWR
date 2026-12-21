package dev.omalauncher.eta

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.omalauncher.R

@Composable
internal fun EtaTurnProgressLine(text: String, expanded: Boolean, toggle: () -> Unit) {
    val details = stringResource(R.string.eta_run_details)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .semantics { if (expanded) collapse { toggle(); true } else expand { toggle(); true } }
            .clickable(role = Role.Button, onClickLabel = details, onClick = toggle),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EtaText(text, Modifier.weight(1f), color = etaUi.secondary, size = 12, maxLines = 2)
        EtaMark(EtaIcon.Chevron, etaUi.secondary, Modifier.size(13.dp).rotate(if (expanded) 180f else 0f))
    }
}
