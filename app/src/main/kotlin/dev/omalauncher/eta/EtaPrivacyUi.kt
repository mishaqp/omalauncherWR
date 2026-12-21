package dev.omalauncher.eta

import android.graphics.BitmapFactory
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.ScreenAgent
import dev.omalauncher.linux.EtaRootCheck
import kotlinx.coroutines.runInterruptible
import dev.omalauncher.ui.home.LauncherState
import dev.omalauncher.widgets.HomeItem
import dev.omalauncher.widgets.WidgetItem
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
        .clip(EtaShapes.row).background(if (selected == true) etaUi.raised else etaUi.surface)
        .clickable(enabled, role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            EtaText(text, color = ink, size = 14)
            if (detail != null) EtaText(detail, color = etaUi.secondary, size = 13)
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
    val snapshot = remember(key, EtaPrivacy.revision) { EtaPrivacySnapshot(key, EtaPrivacy.load(context, key)) }
    val policy = snapshot.policy
    var edit by remember(model, key) { mutableStateOf(false) }
    var share by remember(model, snapshot) { mutableStateOf(false) }
    EtaSettingsLink(R.string.eta_privacy_tools, "eta_privacy_tools", stringResource(policy.profile.label)) { edit = true }
    EtaSettingsLink(R.string.eta_privacy_share, "eta_privacy_share", enabled = model.canEditAttachments) { share = true }
    if (model.consoleAgent == null && ANDROID_READ in model.toolNames) EtaAppPermissions(runtime, key)
    if (model.androidAccessSupported || EtaConsoleAgent.entries.any(runtime.etaDeviceAccess::root) ||
        runtime.etaDeviceAccess.apiOwners.isNotEmpty()) EtaRootPermissions(runtime, model, policy)
    if (edit) EtaMobileSheet(stringResource(R.string.eta_privacy_tools), { edit = false }, secure = true) {
        fun save(next: EtaPrivacyPolicy) {
            if (!snapshot.isCurrent(context, model)) return
            if (!next.allowed(ANDROID_ROOT_RUN)) runtime.etaDeviceAccess.setApiRoot(key, false)
            EtaPrivacy.save(context, key, next)
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            EtaText(stringResource(R.string.eta_privacy_notice), size = 13, color = etaUi.secondary)
            for (choice in EtaPrivacyProfile.entries) {
                Option(stringResource(choice.label), choice.name, selected = policy.profile == choice) {
                    save(policy.copy(profile = choice))
                }
            }
            if (policy.profile == EtaPrivacyProfile.Custom) {
                val tools = if (model.consoleAgent == null) model.toolNames - ANDROID_ROOT_RUN else emptyList()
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
    if (share) EtaPrivacyShare(runtime, model, snapshot) { share = false }
}

@Composable
private fun EtaAppPermissions(runtime: Runtime, owner: String) {
    val context = LocalContext.current
    val access = runtime.etaDeviceAccess
    var open by remember(owner) { mutableStateOf(false) }
    val apps = remember(owner, access.revision) { access.packages(owner) }
    val status = stringResource(if (ScreenAgent.on) R.string.style_on else R.string.style_off)
    EtaSettingsLink(R.string.eta_device_trusted, "eta_privacy_trusted", detail = stringResource(R.string.eta_screen_control) + " · " + status,
        value = apps.size.toString()) { open = true }
    if (open) EtaMobileSheet(stringResource(R.string.eta_device_trusted), { open = false }, secure = true) {
        var unavailable by remember { mutableStateOf(false) }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Option(stringResource(R.string.eta_screen_control) + " · " + status, "screen_service") {
                unavailable = runCatching { context.startActivity(ScreenAgent.settings()) }.isFailure
            }
            if (unavailable) EtaText(stringResource(R.string.eta_privacy_unavailable), size = 13, color = etaUi.danger)
            EtaText(stringResource(R.string.eta_device_explain), size = 13, color = etaUi.secondary)
            for (pkg in apps) {
                val label = runtime.androidApps.apps.firstOrNull { it.component.packageName == pkg }?.label
                Option(label ?: pkg, "forget_$pkg", listOfNotNull(pkg.takeIf { label != null },
                    stringResource(R.string.eta_access_revoke)).joinToString(" · ")) {
                    access.revoke(owner, pkg)
                }
            }
        }
    }
}

@Composable
private fun EtaRootPermissions(runtime: Runtime, model: EtaChatModel, policy: EtaPrivacyPolicy) {
    val context = LocalContext.current
    val access = runtime.etaDeviceAccess
    val owner = model.apiRootOwner()
    var open by remember(model, owner) { mutableStateOf(false) }
    val active = buildList {
        if (access.apiOwners.isNotEmpty()) add("API · " + access.apiOwners.size)
        addAll(EtaConsoleAgent.entries.filter(access::root).map { it.label })
    }.joinToString()
    EtaSettingsLink(R.string.eta_device_root, "eta_privacy_root", active.ifEmpty { stringResource(R.string.style_off) }) { open = true }
    if (open) EtaMobileSheet(stringResource(R.string.eta_device_root), { open = false }, secure = true) {
        val scope = rememberCoroutineScope()
        var checking by remember { mutableStateOf<String?>(null) }
        var error by remember { mutableStateOf(false) }
        val allowed = policy.allowed(ANDROID_ROOT_RUN)
        fun change(id: String, enabled: Boolean, agent: EtaConsoleAgent? = null) {
            if (checking != null) return
            error = false
            if (enabled) {
                if (agent != null) access.setRoot(agent, false) else access.setApiRoot(id, false)
                return
            }
            checking = id
            scope.launch {
                try {
                    val result = if (runtime.linuxRunning) runInterruptible(Dispatchers.IO) {
                        etaReadChatPart { runtime.proot.checkEtaRoot() }.getOrDefault(EtaRootCheck.Failed)
                    } else EtaRootCheck.LinuxStopped
                    EtaDiagnostics.rootChecked(agent, result)
                    when {
                        result != EtaRootCheck.Ready || !runtime.linuxRunning -> error = true
                        agent != null -> access.setRoot(agent, true)
                        model.apiRootOwner() == id && EtaPrivacy.load(context, id).allowed(ANDROID_ROOT_RUN) ->
                            access.setApiRoot(id, true)
                        else -> error = true
                    }
                } finally {
                    checking = null
                }
            }
        }
        @Composable
        fun detail(id: String, enabled: Boolean) = stringResource(when {
            checking == id -> R.string.eta_access_checking
            enabled -> R.string.eta_access_revoke
            else -> R.string.eta_access_grant
        })
        Column(Modifier.verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            EtaText(stringResource(R.string.eta_device_root_note), size = 14)
            EtaText(stringResource(R.string.eta_access_android_detail), size = 14, color = etaUi.danger)
            EtaText(stringResource(R.string.eta_access_warning), size = 13, color = etaUi.secondary)
            for (id in (listOfNotNull(owner) + access.apiOwners).distinct()) {
                val enabled = id in access.apiOwners
                val config = if (id == owner) model.config else model.profiles.firstOrNull { it.rootOwner() == id }
                val name = listOfNotNull("API", config?.provider?.label, "#" + id.take(8)).joinToString(" · ")
                val status = if (allowed || enabled) detail(id, enabled) else stringResource(R.string.eta_privacy_tools)
                Option(name, if (id == owner) "root_api" else "root_api_" + id.take(8),
                    listOfNotNull(config?.modelLabel, status).joinToString(" · "), selected = enabled,
                    enabled = checking == null && (enabled || allowed && id == owner && model.androidAccessSupported)) {
                    change(id, enabled)
                }
            }
            for (agent in EtaConsoleAgent.entries) {
                val enabled = access.root(agent)
                Option(agent.label, "root_${agent.bin}", detail(agent.bin, enabled), selected = enabled,
                    enabled = checking == null && (enabled || model.androidAccessSupported)) {
                    change(agent.bin, enabled, agent)
                }
            }
            if (error) EtaText(stringResource(R.string.eta_access_check_failed), size = 13, color = etaUi.danger)
        }
    }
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
        key(request) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val short = maxHeight < 220.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
                val body = if (short) Modifier.verticalScroll(rememberScrollState()) else Modifier
                Column(body.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val details = if (short) Modifier else Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                    Column(details, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        EtaText(stringResource(label(request.tool)), strong = true)
                        EtaText(request.tool, size = 13, color = etaUi.secondary)
                        if (request.tool.startsWith("arch_") && request.tool != "arch_install_package") {
                            EtaText(request.project, size = 13, color = etaUi.secondary)
                        }
                        EtaText(request.detail, size = 13)
                    }
                    Option(stringResource(R.string.eta_console_deny), "deny", onClick = deny)
                    Option(stringResource(R.string.eta_console_allow_once), "allow", selected = true) {
                        request.answer.complete(true)
                    }
                }
            }
        }
    }
}

@Composable
internal fun Modifier.etaPrivacyAnchor(runtime: Runtime, item: HomeItem, state: LauncherState): Modifier {
    if (item !is WidgetItem || !EtaPrivacyWindows.capturing) return this
    val view = LocalView.current
    val source = EtaWidgetSource(runtime.widgets.layout.screen, item)
    val anchor = remember(runtime, view, state, source) {
        EtaPrivacyAnchor(runtime, view, source) {
            state.drawerClosed && state.shared == null && state.sharing == null && !state.homeMoving() &&
                !state.homeMenuOpen && state.pulled == null && state.editing == null && !runtime.terminals.typing
        }
    }
    DisposableEffect(anchor) {
        EtaPrivacyWindows.add(anchor)
        onDispose { EtaPrivacyWindows.remove(anchor) }
    }
    return onPlaced { anchor.coords = it }
}

@Composable
private fun EtaPrivacyShare(runtime: Runtime, model: EtaChatModel, snapshot: EtaPrivacySnapshot, close: () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current ?: return
    val policy = snapshot.policy
    val scope = rememberCoroutineScope()
    var preview by remember { mutableStateOf<EtaAttachment?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val images = policy.allowed(ETA_WINDOW_IMAGE) && model.canAttachImages
    val text = policy.allowed(ETA_TERMINAL_TEXT)
    EtaMobileSheet(stringResource(R.string.eta_privacy_share), close, secure = true) {
        val dialog = LocalView.current
        fun collect(read: suspend () -> EtaAttachment?) {
            if (busy || !snapshot.isCurrent(context, model)) return
            busy = true
            failed = false
            scope.launch {
                try {
                    val item = read()
                    if (snapshot.isCurrent(context, model)) preview = item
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
                val engine = runtime.widgets
                val widgets = if (images) engine.itemsOn(engine.activePage).filterIsInstance<WidgetItem>() else emptyList()
                val terminals = if (text) runtime.terminalWindows.sessions() else emptyList()
                EtaText(stringResource(R.string.eta_privacy_pick), size = 13, color = etaUi.secondary)
                for ((index, item) in widgets.withIndex()) {
                    val source = EtaWidgetSource(engine.layout.screen, item)
                    val title = stringResource(R.string.eta_privacy_slot, index + 1, item.spec.name)
                    Option(title, "window_$index", stringResource(R.string.eta_privacy_image), enabled = !busy) {
                        collect { EtaPrivacyWindows.image(runtime, source, index, activity, dialog) }
                    }
                }
                for ((index, window) in terminals.withIndex()) {
                    val title = stringResource(R.string.eta_privacy_slot, index + 1, window.name)
                    Option(title, "terminal_$index", stringResource(R.string.eta_privacy_text), enabled = !busy) {
                        collect { EtaPrivacyWindows.excerpt(runtime, window.id, index, model) }
                    }
                }
                if (terminals.isEmpty() && widgets.isEmpty()) EtaText(stringResource(R.string.eta_privacy_empty))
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
                    if (snapshot.isCurrent(context, model) && model.attachArtifact(attachment)) close() else failed = true
                }
                Option(stringResource(R.string.eta_chat_back), "back") { preview = null; failed = false }
            }
            if (busy) EtaText(stringResource(R.string.eta_chat_attach_importing), size = 13)
            if (failed) EtaText(stringResource(R.string.eta_privacy_unavailable), size = 13, color = etaUi.danger)
        }
    }
}
