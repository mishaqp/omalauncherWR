package dev.omalauncher.eta

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import dev.omalauncher.R
import dev.omalauncher.system.openUrl
import java.io.ByteArrayInputStream
import java.net.URI
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PROFILE = "eta-page-"
private val openTabs = mutableSetOf<String>()

private fun deleteBrowserProfile(name: String) {
    try {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) ProfileStore.getInstance().deleteProfile(name)
    } catch (_: RuntimeException) {
        return
    }
}

private class EtaWebTab {
    private val profile = PROFILE + UUID.randomUUID()
    private var view: WebView? = null
    var external by mutableStateOf(Build.VERSION.SDK_INT < 30 ||
        !runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) }.getOrDefault(false))
    var address by mutableStateOf("")
    var page by mutableStateOf<URI?>(null)
    var canGoBack by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var notice by mutableStateOf<Int?>(null)
    @Volatile private var origin: String? = null

    fun open(uri: URI) {
        view?.stopLoading()
        address = uri.toASCIIString()
        notice = null
        origin = uri.host.lowercase()
        page = uri
        loading = true
        view?.loadUrl(address)
    }

    fun attach(context: Context): FrameLayout {
        val holder = FrameLayout(context)
        if (Build.VERSION.SDK_INT < 30) {
            fallback()
            return holder
        }
        try {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                fallback()
                return holder
            }
            val profiles = ProfileStore.getInstance()
            profiles.allProfileNames.filter { it.startsWith(PROFILE) && it !in openTabs }.forEach(::deleteBrowserProfile)
            val web = WebView(context)
            view = web
            WebViewCompat.setProfile(web, profile)
            openTabs += profile
            web.isSaveEnabled = false
            web.isSaveFromParentEnabled = false
            web.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            web.importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
            web.settings.apply {
                allowFileAccess = false
                allowContentAccess = false
                javaScriptEnabled = false
                domStorageEnabled = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                cacheMode = WebSettings.LOAD_NO_CACHE
                setGeolocationEnabled(false)
                setSupportMultipleWindows(false)
                mediaPlaybackRequiresUserGesture = true
                builtInZoomControls = true
                displayZoomControls = false
            }
            web.setDownloadListener { _, _, _, _, _ -> notice = R.string.eta_browser_blocked }
            web.webViewClient = Client()
            holder.addView(web, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            page?.let { web.loadUrl(it.toASCIIString()) }
        } catch (_: RuntimeException) {
            fallback()
        }
        return holder
    }

    private fun fallback() {
        destroy()
        external = true
        loading = false
        canGoBack = false
    }

    fun active(active: Boolean) {
        val web = view ?: return
        if (active) web.onResume() else {
            web.onPause()
            web.stopLoading()
            loading = false
        }
    }

    fun back() {
        val web = view ?: return
        val history = web.copyBackForwardList()
        if (history.currentIndex < 1) return
        val previous = history.getItemAtIndex(history.currentIndex - 1)?.url ?: return
        origin = etaBrowserUri(previous)?.host?.lowercase() ?: return
        web.goBack()
    }

    fun destroy() {
        val web = view ?: return
        view = null
        origin = null
        (web.parent as? ViewGroup)?.removeView(web)
        web.destroy()
        openTabs.remove(profile)
        deleteBrowserProfile(profile)
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(web: WebView, request: WebResourceRequest): Boolean {
            if (web !== view || !request.isForMainFrame) return true
            val uri = etaBrowserUri(request.url.toString())
            if (uri == null) {
                notice = R.string.eta_browser_blocked
                return true
            }
            if (uri.host.lowercase() == origin) return false
            address = uri.toASCIIString()
            notice = R.string.eta_browser_cross_site
            return true
        }

        override fun shouldInterceptRequest(web: WebView, request: WebResourceRequest): WebResourceResponse? {
            val host = origin
            if (etaBrowserRequest(request.url.toString(), request.method, host) && host == origin) return null
            if (request.isForMainFrame) web.post {
                if (web === view) {
                    notice = R.string.eta_browser_blocked
                    loading = false
                }
            }
            return WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        }

        override fun onPageStarted(web: WebView, url: String?, favicon: Bitmap?) {
            if (web !== view) return
            val uri = etaBrowserUri(url.orEmpty())
            if (uri == null || uri.host.lowercase() != origin) {
                web.stopLoading()
                loading = false
                notice = R.string.eta_browser_blocked
                return
            }
            page = uri
            address = uri.toASCIIString()
            notice = null
            loading = true
        }

        override fun onPageFinished(web: WebView, url: String?) {
            if (web !== view) return
            canGoBack = web.canGoBack()
            loading = false
        }

        override fun onReceivedError(web: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (web === view && request.isForMainFrame) {
                loading = false
                notice = R.string.eta_browser_blocked
            }
        }

        override fun onRenderProcessGone(web: WebView, detail: RenderProcessGoneDetail): Boolean {
            if (web === view) fallback()
            return true
        }
    }
}

@Composable
internal fun EtaBrowsingSheet(model: EtaChatModel, onClose: () -> Unit) =
    key(model, model.sessionId, model.handoffBinding()) {
        val tab = remember { EtaWebTab() }
        val context = LocalContext.current
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val scope = rememberCoroutineScope()
        val suggestions = remember(model.messages, model.credentials) { etaBrowserLinks(model.messages, model.credentials) }
        var checking by remember { mutableStateOf(false) }
        var review by remember { mutableStateOf(false) }
        var excerpt by remember { mutableStateOf("") }
        val returnToPage = { review = false }
        DisposableEffect(tab, lifecycle) {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_PAUSE -> tab.active(false)
                    Lifecycle.Event.ON_RESUME -> tab.active(true)
                    else -> Unit
                }
            }
            lifecycle.addObserver(observer)
            onDispose { lifecycle.removeObserver(observer) }
        }
        val goBack = when {
            review -> returnToPage
            !tab.external && tab.canGoBack -> tab::back
            else -> null
        }
        EtaMobileSheet(stringResource(R.string.eta_browser_title), onClose, goBack, secure = true) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    EtaField(tab.address, { if (it.length <= ETA_BROWSER_URL_LIMIT) tab.address = it },
                        stringResource(R.string.eta_browser_address), Modifier.weight(1f).testTag("eta_browser_address"), enabled = !review && !checking)
                    EtaIconButton(if (tab.external) EtaIcon.Globe else EtaIcon.Chevron,
                        stringResource(R.string.eta_control_browser), !checking && !review && tab.address.isNotBlank(), primary = true) {
                        val target = etaBrowserUri(tab.address.trim())
                        if (target == null || model.credentials.any { it.hasSecretIn(tab.address) }) {
                            tab.notice = R.string.eta_browser_blocked
                        } else {
                            checking = true
                            scope.launch {
                                try {
                                    val safe = withContext(Dispatchers.IO) { etaPublicBrowserHost(target) }
                                    if (!safe || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                        tab.notice = R.string.eta_browser_blocked
                                    } else if (tab.external) {
                                        if (context.openUrl(target.toASCIIString())) onClose()
                                        else tab.notice = R.string.eta_control_no_browser
                                    } else tab.open(target)
                                } finally {
                                    checking = false
                                }
                            }
                        }
                    }
                }
                tab.notice?.let {
                    val message = if (it == R.string.eta_chat_input_limit) stringResource(it, ETA_BROWSER_TEXT_LIMIT)
                        else stringResource(it)
                    EtaText(message, size = 13, color = etaUi.secondary)
                }
                if (checking || tab.loading) EtaText(stringResource(R.string.settings_checking), size = 12, color = etaUi.secondary)
            }
            if (tab.page == null || tab.external) {
                Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    EtaText(stringResource(if (tab.external) R.string.eta_browser_external else R.string.eta_browser_note),
                        color = etaUi.secondary, size = 14)
                    for (url in suggestions) {
                        EtaActionRow(requireNotNull(etaBrowserUri(url)).host, EtaIcon.Globe, detail = url, enabled = !checking) {
                            tab.address = url
                            tab.notice = null
                        }
                    }
                }
            } else {
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    AndroidView(factory = tab::attach, modifier = Modifier.fillMaxSize(), onRelease = { tab.destroy() },
                        update = { it.visibility = if (review) View.INVISIBLE else View.VISIBLE })
                    if (review) {
                        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            EtaText(stringResource(R.string.eta_browser_review), size = 14, color = etaUi.secondary)
                            EtaField(excerpt, {
                                if (it.length <= ETA_BROWSER_TEXT_LIMIT) {
                                    excerpt = it
                                    tab.notice = null
                                } else tab.notice = R.string.eta_chat_input_limit
                            },
                                stringResource(R.string.eta_browser_excerpt), modifier = Modifier.heightIn(min = 110.dp)
                                    .testTag("eta_browser_excerpt"), multiline = true)
                            if (model.credentials.any { it.hasSecretIn(excerpt) }) {
                                EtaText(stringResource(R.string.eta_chat_key_in_message), size = 13, color = etaUi.danger)
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val page = tab.page
                    EtaText(page?.host.orEmpty(), Modifier.weight(1f), size = 13, maxLines = 1)
                    if (review) {
                        val file = remember(excerpt, model.credentials) { etaBrowserAttachment(excerpt, model.credentials) }
                        EtaPill(stringResource(R.string.eta_archive_attach), file != null && model.canEditAttachments, primary = true) {
                            val current = etaBrowserAttachment(excerpt, model.credentials)
                            if (current != null && model.attachArtifact(current)) onClose()
                            else tab.notice = R.string.eta_handoff_unavailable
                        }
                    } else EtaPill(stringResource(R.string.eta_browser_share), icon = EtaIcon.Plus) { review = true }
                }
            }
        }
    }
