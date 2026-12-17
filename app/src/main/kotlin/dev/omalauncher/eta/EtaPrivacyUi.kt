package dev.omalauncher.eta

import android.graphics.BitmapFactory
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.ui.home.title
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val EtaPrivacyProfile.label get() = when (this) {
    EtaPrivacyProfile.Ordinary -> R.string.eta_privacy_ordinary
    EtaPrivacyProfile.Developer -> R.string.eta_privacy_developer
    EtaPrivacyProfile.Custom -> R.string.eta_privacy_custom
}

private fun label(tool: String) = when (tool) {
    ETA_WINDOW_IMAGE -> R.string.eta_privacy_image
    ETA_TERMINAL_TEXT -> R.string.eta_privacy_text
    "workspace_state" -> R.string.eta_activity_launcher
    "workspace_change" -> R.string.eta_privacy_layout
    else -> EtaToolCard(tool, EtaToolStatus.Running).activityLabel()
}

@Composable
private fun Option(
    text: String, tag: String, detail: String? = null, selected: Boolean? = null, enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val ink = if (enabled) etaUi.text else etaUi.secondary
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).testTag("eta_privacy_$tag")
        .background(if (selected == true) etaUi.accentSoft else etaUi.raised, RoundedCornerShape(10.dp))
        .clickable(enabled, role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            EtaText(text, color = ink, size = 14)
            if (detail != null) EtaText(detail, color = etaUi.secondary, size = 12)
        }
        when (selected) {
            null -> EtaMark(EtaIcon.Chevron, ink, Modifier.size(15.dp))
            true -> EtaMark(EtaIcon.Check, etaUi.accent, Modifier.size(15.dp))
            false -> EtaText(stringResource(R.string.style_off), color = etaUi.secondary, size = 12)
        }
    }
}

@Composable
internal fun EtaPrivacySettings(runtime: Runtime, model: EtaChatModel) {
    val context = LocalContext.current
    val key = model.privacyKey()
    var policy by remember(key) { mutableStateOf(EtaPrivacy.load(context, key)) }
    var edit by remember(model, key) { mutableStateOf(false) }
    var share by remember(model, key) { mutableStateOf(false) }
    Option(stringResource(R.string.eta_privacy_tools), "tools", stringResource(policy.profile.label)) { edit = true }
    Option(stringResource(R.string.eta_privacy_share), "share", enabled = model.canEditAttachments) { share = true }
    if (edit) EtaMobileSheet(stringResource(R.string.eta_privacy_tools), { edit = false }, secure = true) {
        fun save(next: EtaPrivacyPolicy) {
            EtaPrivacy.save(context, key, next)
            policy = next
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            EtaText(stringResource(R.string.eta_privacy_notice), size = 13, color = etaUi.secondary)
            for (choice in EtaPrivacyProfile.entries) {
                Option(stringResource(choice.label), choice.name, selected = policy.profile == choice) {
                    save(policy.copy(profile = choice))
                }
            }
            if (policy.profile == EtaPrivacyProfile.Custom) {
                val tools = if (model.consoleAgent == null) model.toolNames else emptyList()
                for (name in (listOf(ETA_WINDOW_IMAGE, ETA_TERMINAL_TEXT) + tools).distinct()) {
                    val off = policy.disabled
                    val blocked = name !in off && !policy.allowed(name)
                    Option(stringResource(label(name)), name, name.takeIf { it in tools },
                        selected = policy.allowed(name), enabled = !blocked) {
                        save(policy.copy(disabled = if (name in off) off - name else off + name))
                    }
                }
            }
        }
    }
    if (share) EtaPrivacyShare(runtime, model, key, policy) { share = false }
}

@Composable
internal fun EtaPrivacyApproval(model: EtaChatModel) {
    val request = EtaPrivacy.request(model) ?: return
    if (request.key != model.privacyKey() || request.project != model.projectWorkspace) {
        LaunchedEffect(request) { request.answer.complete(false) }
        return
    }
    val deny = { request.answer.complete(false); Unit }
    EtaMobileSheet(stringResource(R.string.eta_privacy_approve), deny, secure = true) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            EtaText(stringResource(label(request.tool)), strong = true)
            EtaText(request.tool, size = 13, color = etaUi.secondary)
            if (request.tool.startsWith("arch_") && request.tool != "arch_install_package") {
                EtaText(request.project, size = 13, color = etaUi.secondary, maxLines = 3)
            }
            EtaText(request.detail, Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), size = 13)
            Option(stringResource(R.string.eta_console_deny), "deny", onClick = deny)
            Option(stringResource(R.string.eta_console_allow_once), "allow", selected = true) {
                request.answer.complete(true)
            }
        }
    }
}

@Composable
private fun EtaPrivacyShare(runtime: Runtime, model: EtaChatModel, key: String, policy: EtaPrivacyPolicy, close: () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current ?: return
    val scope = rememberCoroutineScope()
    var preview by remember { mutableStateOf<EtaAttachment?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val images = policy.allowed(ETA_WINDOW_IMAGE) && model.canAttachImages
    val text = policy.allowed(ETA_TERMINAL_TEXT)
    EtaMobileSheet(stringResource(R.string.eta_privacy_share), close, secure = true) {
        val dialog = LocalView.current
        fun collect(target: EtaPrivacyTarget, terminal: Boolean) {
            if (busy) return
            busy = true
            failed = false
            scope.launch {
                try {
                    val item = if (terminal) EtaPrivacyWindows.excerpt(runtime, target, model)
                        else EtaPrivacyWindows.image(runtime, target, activity, dialog)
                    if (model.privacyKey() == key && EtaPrivacy.load(context, key) == policy) preview = item
                    failed = preview == null
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    failed = true
                } finally {
                    busy = false
                }
            }
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val attachment = preview
            if (attachment == null) {
                val targets = EtaPrivacyTarget.list(runtime)
                EtaText(stringResource(R.string.eta_privacy_pick), size = 13, color = etaUi.secondary)
                for (target in targets) {
                    val slot = target.slot.ordinal
                    val title = runtime.androidWindows.tile(target.scene.id, target.slot)?.label
                        ?: stringResource(target.scene.spec(target.slot).content.title)
                    val window = stringResource(R.string.eta_privacy_slot, slot + 1, title)
                    Option(window, "window_$slot", stringResource(R.string.eta_privacy_image), enabled = images && !busy) {
                        collect(target, false)
                    }
                    if (target.terminal) {
                        Option(window, "terminal_$slot", stringResource(R.string.eta_privacy_text), enabled = text && !busy) {
                            collect(target, true)
                        }
                    }
                }
                if (targets.isEmpty()) EtaText(stringResource(R.string.eta_privacy_empty))
            } else {
                val recipient = model.consoleAgent?.label ?: model.config?.modelLabel ?: stringResource(R.string.eta_chat_title)
                EtaText(stringResource(R.string.eta_privacy_review, recipient), size = 13)
                val ready = when (attachment) {
                    is EtaAttachment.Image -> {
                        val image by produceState<ImageBitmap?>(null, attachment) {
                            value = withContext(Dispatchers.Default) {
                                BitmapFactory.decodeByteArray(attachment.jpeg, 0, attachment.jpeg.size)?.asImageBitmap()
                            }
                        }
                        image?.let { Image(it, attachment.name, Modifier.fillMaxWidth().heightIn(max = 440.dp)) }
                        image != null
                    }
                    is EtaAttachment.Text -> {
                        EtaText(attachment.content, size = 13)
                        true
                    }
                }
                Option(stringResource(R.string.eta_privacy_attach), "attach", selected = true, enabled = ready) {
                    if (model.privacyKey() == key && EtaPrivacy.load(context, key) == policy &&
                        model.attachArtifact(attachment)) close() else failed = true
                }
                Option(stringResource(R.string.eta_chat_back), "back") { preview = null; failed = false }
            }
            if (busy) EtaText(stringResource(R.string.eta_chat_attach_importing), size = 13)
            if (failed) EtaText(stringResource(R.string.eta_privacy_unavailable), size = 13, color = etaUi.danger)
        }
    }
}
