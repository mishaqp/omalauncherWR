package dev.omalauncher.eta

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R

@Composable
internal fun EtaWorkshopUsageSummary(usage: EtaWorkshopUsage) {
    if (usage.requests == 0) return
    Column(Modifier.padding(start = 20.dp, end = 16.dp, bottom = 4.dp)) {
        val summary = if (usage.reports == 0) stringResource(R.string.eta_workshop_usage_unknown)
        else stringResource(R.string.eta_workshop_usage, usage.tokens, usage.reports, usage.requests)
        EtaText(summary, size = 12, color = etaUi.secondary)
        usage.breakdown?.let { counts ->
            val input = stringResource(R.string.eta_count_in, counts.input)
            val output = stringResource(R.string.eta_count_out, counts.output)
            val cached = counts.cached?.let { stringResource(R.string.eta_count_cache, it) }
            EtaText(listOfNotNull(input, output, cached).joinToString("    "), size = 12, color = etaUi.secondary)
        }
    }
}
