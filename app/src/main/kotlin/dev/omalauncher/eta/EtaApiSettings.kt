package dev.omalauncher.eta

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.ui.LeftToRight
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException

@Composable
internal fun EtaServerAddress(
    address: String,
    saved: List<String>,
    enabled: Boolean,
    onSelect: (String) -> Unit,
    onChange: (String) -> Unit,
) {
    val base = etaNormalizeBaseUrl(address)
    if (saved.isNotEmpty()) {
        EtaText(stringResource(R.string.eta_api_saved_hosts), size = 13, color = etaUi.secondary)
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 112.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(saved, key = { it }) { url ->
                LeftToRight {
                    EtaPill(url, enabled, selected = url == base, modifier = Modifier.fillMaxWidth()) { onSelect(url) }
                }
            }
        }
    }
    val label = stringResource(R.string.eta_api_base_url)
    EtaText(label, size = 13, color = etaUi.secondary)
    LeftToRight {
        EtaField(address, { if (it.length <= ETA_API_URL_LIMIT) onChange(it) }, label, enabled = enabled)
    }
    if (address.isNotBlank() && base == null) {
        EtaText(stringResource(R.string.eta_api_bad_url), size = 13, color = etaUi.danger)
    } else {
        EtaText(stringResource(R.string.eta_api_base_hint), size = 13, color = etaUi.secondary)
    }
}

@Composable
internal fun EtaApiModels(
    provider: EtaProviderId,
    address: String?,
    apiKey: String,
    autoLoad: Boolean,
    enabled: Boolean,
    current: String,
    cache: EtaApiModelCache,
    onPick: (String) -> Unit,
) {
    var request by remember { mutableIntStateOf(if (autoLoad) 1 else 0) }
    var busy by remember { mutableStateOf(false) }
    var models by remember { mutableStateOf(emptyList<String>()) }
    var notice by remember { mutableStateOf<Int?>(null) }
    var search by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf(true) }
    LaunchedEffect(request) {
        if (request == 0) return@LaunchedEffect
        notice = null
        busy = true
        try {
            models = if (autoLoad) cache.load(provider, address, apiKey, refresh = request > 1)
                else etaFetchApiModels(provider, address, apiKey)
            expanded = true
            if (models.size <= 5) search = ""
            if (models.isEmpty()) notice = R.string.eta_api_no_models
        } catch (_: TimeoutCancellationException) {
            notice = R.string.eta_api_models_failed
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: EtaHttpException) {
            notice = when (e.status) {
                401, 403 -> {
                    models = emptyList()
                    R.string.eta_api_models_auth
                }
                429 -> R.string.eta_api_models_limit
                else -> R.string.eta_api_models_failed
            }
        } catch (_: Exception) {
            notice = R.string.eta_api_models_failed
        } finally {
            busy = false
        }
    }
    val title = when {
        busy -> R.string.eta_api_loading_models
        models.isNotEmpty() && !expanded -> R.string.eta_chat_select_model
        models.isNotEmpty() -> R.string.eta_reasoning_refresh
        else -> R.string.eta_api_load_models
    }
    EtaPill(stringResource(title), enabled && !busy, modifier = Modifier.fillMaxWidth()) {
        if (models.isNotEmpty() && !expanded) expanded = true else request++
    }
    notice?.let { EtaText(stringResource(it), size = 13, color = etaUi.secondary) }
    if (expanded && models.isNotEmpty()) {
        val matches = remember(models, search) { etaFilteredApiModels(models, search) }
        val list = rememberLazyListState()
        LaunchedEffect(search) { list.scrollToItem(0) }
        if (models.size > 5) EtaField(search, { search = it.etaTextPrefix(128) }, stringResource(R.string.eta_chat_search_models), icon = EtaIcon.Search)
        if (matches.isEmpty()) EtaText(stringResource(R.string.eta_chat_no_matches), size = 13, color = etaUi.secondary)
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 228.dp), state = list, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(matches, key = { it }) { id ->
                LeftToRight {
                    EtaPill(id, enabled && !busy, selected = id == current, modifier = Modifier.fillMaxWidth()) {
                        onPick(id)
                        expanded = false
                    }
                }
            }
        }
    }
}
