package dev.omalauncher.eta

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [37], qualifiers = "fr-rFR-w320dp-h400dp-normal-port-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EtaComposeUiTest {
    @get:Rule val compose = createEmptyComposeRule()

    private lateinit var host: ActivityController<ComponentActivity>

    @Before fun launch() {
        RuntimeEnvironment.setFontScale(1.8f)
        host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    }

    @After fun close() {
        host.close()
    }

    private fun show(content: @Composable () -> Unit) {
        host.get().setContent {
            EtaChatColors(EtaChatAppearance(EtaChatTheme.Dark), systemDark = true, content)
        }
    }

    @Test fun compactHistoryHidesPreviewsWithoutLosingTheSavedPreference() {
        var preview by mutableStateOf(true)
        var compact by mutableStateOf(false)
        show {
            EtaHistoryOptions(canNavigate = true, canEdit = true, preview = preview, compact = compact,
                changePreview = { preview = it }, changeCompact = { compact = it },
                onWorkshop = null, onAgents = {}, onChatActions = {}, onClear = null, onClose = {})
        }
        val previews = compose.onNodeWithTag("eta_history_preview")
        val mode = compose.onNodeWithTag("eta_history_compact")
        previews.assertIsDisplayed().assertIsEnabled().assertIsOn()
        mode.performScrollTo().assertIsDisplayed().assertIsOff().performTouchInput { click() }
        mode.assertIsOn()
        previews.assertIsNotEnabled().assertIsOff()
        mode.performTouchInput { click() }
        previews.assertIsEnabled().assertIsOn()
    }

    @Test fun workshopSaveStaysReachableWithALongWarning() {
        val save = RuntimeEnvironment.getApplication().getString(R.string.eta_chat_save)
        val warning = "Version conflict. ".repeat(30)
        var saved = false
        show {
            EtaWorkshopEditorConfirm("old", "new", save, warning, onClose = {}, onSave = { saved = true })
        }
        compose.onNodeWithText(warning).assertIsDisplayed()
        compose.onNodeWithText(save).assertIsDisplayed().assertHeightIsAtLeast(46.dp).performTouchInput { click() }
        compose.runOnIdle { assertTrue(saved) }
    }
}
