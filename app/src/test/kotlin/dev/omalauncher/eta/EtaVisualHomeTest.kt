package dev.omalauncher.eta

import dev.omalauncher.widgets.BuildLimits
import org.junit.Assert.*
import org.junit.Test

class EtaVisualHomeTest {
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
