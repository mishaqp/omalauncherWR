package dev.omalauncher.eta

import android.app.Application
import android.content.Intent
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [37])
class EtaBarIntentTest {
    @Test fun settingsCreatesAnExplicitNewChatWithNoPromptOrAccountInTheIntent() {
        val context = RuntimeEnvironment.getApplication()
        val first = EtaChatActivity.promptBarIntent(context)
        val second = EtaChatActivity.promptBarIntent(context)
        assertEquals(EtaChatActivity::class.java.name, first.component?.className)
        assertTrue(first.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertEquals(EtaEntryOrigin.Settings.name, first.getStringExtra("eta_origin"))
        assertTrue(first.getBooleanExtra("eta_bar_request", false))
        assertNull(first.getStringExtra("eta_target"))
        val id = requireNotNull(first.getStringExtra("eta_conversation"))
        assertTrue(id != "legacy" && etaConversationIdValid(id))
        assertEquals(id, first.data?.lastPathSegment)
        assertNotEquals(id, second.getStringExtra("eta_conversation"))
        assertFalse(first.filterEquals(second))
        assertEquals(setOf("eta_origin", "eta_target", "eta_screen", "eta_conversation", "eta_bar_request"),
            requireNotNull(first.extras).keySet())
    }
}
