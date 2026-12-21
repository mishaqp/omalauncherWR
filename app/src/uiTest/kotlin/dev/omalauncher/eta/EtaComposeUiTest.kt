package dev.omalauncher.eta

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.ui.home.PromptBarSettings
import dev.omalauncher.ui.settings.PromptBarSection
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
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

    @Test fun promptBarProposalNeedsATapSurvivesReopeningAndRespectsHiding() {
        val context = host.get()
        val prefs = context.getSharedPreferences("bar-test", 0)
        val settings = PromptBarSettings(prefs)
        val sample = etaBarRequestPrompt("", "").substringAfter("font ∈ {mono, sans, serif}").trim()
        show {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                EtaMarkdown(sample, renderBar = { block -> EtaBarProposal(block, settings) })
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("eta_apply_prompt_bar").fetchSemanticsNodes().isNotEmpty()
        }
        val apply = compose.onNodeWithTag("eta_apply_prompt_bar")
        compose.onNodeWithTag("prompt_bar_sample").assertIsDisplayed()
        compose.runOnIdle { assertTrue(settings.enabled && settings.custom == null) }
        apply.performScrollTo().assertIsEnabled().performTouchInput { click() }
        apply.assertIsNotEnabled()
        compose.runOnIdle {
            assertTrue(settings.custom != null && settings.custom?.source == PromptBarSettings(prefs).custom?.source)
            settings.setVisible(false)
        }
        apply.assertDoesNotExist()
        compose.onNodeWithTag("prompt_bar_sample").assertDoesNotExist()
        compose.runOnIdle {
            assertTrue(!PromptBarSettings(prefs).enabled)
            settings.setVisible(true)
        }
        apply.assertIsNotEnabled()
        compose.runOnIdle { settings.applyStyle(null) }
        apply.assertIsEnabled()
        compose.runOnIdle { assertTrue(PromptBarSettings(prefs).custom == null) }
    }

    @Test fun appearanceCanTurnOffThePromptAndRestoreItWithoutEta() {
        val context = host.get()
        val prefs = context.getSharedPreferences("visibility-test", 0)
        val settings = PromptBarSettings(prefs)
        show {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                PromptBarSection(settings)
            }
        }
        fun tap(label: Int, compact: Int) {
            val text = context.getString(label)
            val shown = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
            compose.onNodeWithText(if (shown) text else context.getString(compact))
                .performScrollTo().performTouchInput { click() }
        }
        tap(R.string.prompt_bar_disable, R.string.style_off)
        compose.runOnIdle { assertTrue(!PromptBarSettings(prefs).enabled) }
        tap(R.string.prompt_bar_enable, R.string.style_on)
        compose.runOnIdle { assertTrue(PromptBarSettings(prefs).enabled) }
    }

    @Test fun narrowPlanFollowsReportedProgressWhileReadingAStep() {
        val context = host.get()
        var plan by mutableStateOf<EtaTurnPlan?>(null)
        val control = EtaApiControl(onPlan = { plan = it })
        val change = "Vérifier toutes les données du projet avant de modifier les fichiers."
        control.reportPlan(JSONObject("""{"completed":["Lire"],"in_progress":"$change","pending":["Tester"]}"""))
        show {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                plan?.let { EtaTurnPlanSteps(it, collapsible = true) }
            }
        }
        val header = compose.onNodeWithText(context.getString(R.string.eta_plan_count, 1, 3))
        val step = compose.onNodeWithTag("eta_plan_view_1")
        header.assertIsDisplayed().performTouchInput { click() }
        step.assertDoesNotExist()
        header.performTouchInput { click() }
        step.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).performTouchInput { click() }
        compose.onNodeWithText(context.getString(R.string.eta_chat_plan_now)).assertIsDisplayed()
        compose.runOnIdle {
            control.reportPlan(JSONObject("""{"completed":["Lire","$change"],"in_progress":"Tester"}"""))
        }
        compose.onNodeWithText(context.getString(R.string.eta_chat_plan_done)).assertIsDisplayed()
        compose.onNodeWithTag("eta_plan_current").performScrollTo().assertIsDisplayed().performTouchInput { click() }
        compose.onNodeWithText(context.getString(R.string.eta_plan_position, 3, 3)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.eta_chat_plan_now)).assertIsDisplayed()
        compose.runOnIdle { assertTrue(control.pending == null && plan?.completedCount == 2) }
    }

    @Test fun horizontalRepliesRespectVerticalDragsAndScrollableCode() {
        val replies = mutableListOf<String>()
        val outgoing = EtaMessage("user", "A")
        val incoming = EtaMessage("assistant", "B")
        show {
            Column {
                val row = Modifier.fillMaxWidth().height(80.dp)
                Box(row.testTag("outgoing").etaQuoteGestures(outgoing) { replies.add(outgoing.text) })
                Box(row.testTag("incoming").etaQuoteGestures(incoming) { replies.add(incoming.text) })
                Box(row.testTag("code").etaQuoteGestures(outgoing) { replies.add("code") }) {
                    Box(row.horizontalScroll(rememberScrollState())) { Box(Modifier.width(740.dp).height(80.dp)) }
                }
            }
        }
        compose.onNodeWithTag("outgoing").performTouchInput { swipeUp() }
        compose.onNodeWithTag("code").performTouchInput { swipeLeft() }
        compose.runOnIdle { assertTrue(replies.isEmpty()) }
        compose.onNodeWithTag("outgoing").performTouchInput { swipeLeft() }
        compose.onNodeWithTag("incoming").performTouchInput { swipeRight() }
        compose.runOnIdle { assertEquals(listOf("A", "B"), replies) }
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
