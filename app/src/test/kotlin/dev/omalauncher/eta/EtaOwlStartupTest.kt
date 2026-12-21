package dev.omalauncher.eta

import org.junit.Assert.*
import org.junit.Test

class EtaOwlStartupTest {
    @Test fun startupUsesTheCompiledCandidateAtEachSizeWithoutClaimingToRenderIt() {
        val checked = etaCheckWorkshopSource(ETA_BATTERY, kind = EtaWorkshopKind.Widget)
        val result = etaOwlStartupReport(etaWorkshopProbe(checked))
        assertEquals("passed", result.getString("status"))
        assertEquals("isolated_sample", result.getString("mode"))
        val sizes = result.getJSONArray("sizes")
        assertEquals(3, sizes.length())
        assertEquals(320, sizes.getJSONObject(0).getInt("width"))
        assertEquals(431, sizes.getJSONObject(2).getInt("height"))
        assertFalse(result.has("rendered"))
    }

    @Test fun missingChecksAndRuntimeErrorsHaveDifferentReceiptsWithoutCopyingSource() {
        val scenario = EtaWorkshopProbeScenario(320, 568, null)
        val partial = scenario.copy(inconclusive = true, diagnostic = "limit")
        val error = scenario.copy(diagnostic = "private source")
        assertEquals("not_checked", etaOwlStartupReport(null).getString("status"))
        assertEquals("inconclusive", etaOwlStartupReport(EtaWorkshopProbeReport(listOf(scenario, partial))).getString("status"))
        val failed = etaOwlStartupReport(EtaWorkshopProbeReport(listOf(partial, error)))
        assertEquals("failed", failed.getString("status"))
        assertFalse(failed.toString().contains("private source"))
    }
}
