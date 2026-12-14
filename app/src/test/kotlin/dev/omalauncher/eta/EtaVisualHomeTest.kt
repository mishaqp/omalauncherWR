package dev.omalauncher.eta

import dev.omalauncher.widgets.BuildLimits
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class EtaVisualHomeTest {
    @Test fun homeCaptureWaitsForThePickerToDismissAndStopsIfTheChatCloses() = runBlocking {
        var attempts = 0
        assertTrue(awaitEtaCaptureFocus({ true }, { ++attempts == 2 }))
        assertEquals(2, attempts)
        var visible = true
        assertFalse(awaitEtaCaptureFocus({ visible }, { visible = false; false }))
        assertFalse(awaitEtaCaptureFocus({ false }, { error("Do not capture from another chat") }))
    }

    @Test fun visualToolsAreReportedAsPreviewsRatherThanWrites() {
        assertEquals(EtaToolCategory.Preview, etaApiToolCategory("widget_gallery").category)
        assertEquals(EtaToolCategory.Preview, etaApiToolCategory("home_capture").category)
    }

    @Test fun assistantKnowsWhatIsVisibleAndHowToRespectAndroidOnly() {
        for (text in listOf("widget_gallery", "home_capture", "android_only", "wallpaper_image")) {
            assertTrue(text, etaApiSystemPrompt(BuildLimits(readsTexts = false, readsCallLog = false)).contains(text))
        }
    }
}
