package dev.omalauncher.ui.home

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import dev.omalauncher.App
import dev.omalauncher.bar.BarButton
import dev.omalauncher.bar.BarDesign
import dev.omalauncher.ui.settings.PromptBarSection
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [37], qualifiers = "fr-rFR-w320dp-h520dp-normal-port-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BarStudioUiTest {
    @get:Rule val compose = createEmptyComposeRule()
    private lateinit var host: ActivityController<ComponentActivity>

    @Before fun launch() {
        RuntimeEnvironment.setFontScale(1.3f)
        host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    }

    @After fun close() {
        host.close()
    }

    private fun reopen() = PromptBarSettings(host.get().getSharedPreferences("studio", 0))

    private fun studio() {
        val settings = reopen()
        host.get().setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                PromptBarSection(settings)
            }
        }
        tap("bar_edit")
    }

    private fun tap(tag: String) {
        val node = compose.onNodeWithTag(tag, useUnmergedTree = true)
        if (hasAnyAncestor(hasScrollAction()).matches(node.fetchSemanticsNode())) node.performScrollTo()
        node.assertIsDisplayed().assertIsEnabled().performTouchInput { click() }
    }

    @Test fun previewAndReviewStayLocalUntilApplied() {
        studio()
        tap("bar_height_more")
        compose.onNodeWithTag("prompt_bar_sample", useUnmergedTree = true).assertHeightIsAtLeast(49.dp)
        compose.onNodeWithTag("bar_apply").assertDoesNotExist()
        tap("bar_review")
        compose.onNodeWithTag("bar_apply").assertIsEnabled()
        compose.runOnIdle { assertNull(reopen().custom) }
        tap("bar_cancel")
        compose.onNodeWithTag("prompt_bar_sample", useUnmergedTree = true).assertDoesNotExist()
        compose.runOnIdle { assertNull(reopen().custom) }

        tap("bar_edit")
        tap("bar_height_more")
        tap("bar_review")
        tap("bar_apply")
        compose.runOnIdle { assertEquals(49, reopen().custom?.design?.height) }
        compose.onNodeWithTag("prompt_bar_sample", useUnmergedTree = true).assertHeightIsAtLeast(49.dp)
    }

    @Test fun unreadableColorsPreventReviewAndSavingUntilCorrected() {
        studio()
        tap("bar_colors")
        tap("bar_hex")
        val hex = compose.onNode(hasSetTextAction())
        hex.performTextReplacement("#FFFFFF")
        hex.performImeAction()
        compose.onNodeWithTag("bar_review").assertDoesNotExist()
        tap("bar_presets")
        compose.onNodeWithTag("bar_save_preset").assertDoesNotExist()
        tap("bar_colors")
        tap("bar_palette_2")
        tap("bar_review")
        compose.onNodeWithTag("bar_apply").assertIsEnabled()
        compose.runOnIdle { assertNull(reopen().custom) }
    }

    @Test fun aSavedPresetRestoresCustomButtonsWithoutChangingTheBarUntilApplied() {
        studio()
        tap("bar_buttons")
        tap("bar_add_left")
        tap("bar_icon")
        tap("bar_pick_heart")
        tap("bar_tap")
        tap("bar_pick_drawer")
        tap("bar_hold")
        tap("bar_pick_settings")
        tap("bar_icon_size_more")
        tap("bar_move_right")
        tap("bar_presets")
        tap("bar_save_preset")
        val name = compose.onNode(hasSetTextAction())
        name.performTextInput("Matin")
        name.performImeAction()
        val saved = compose.runOnIdle {
            assertNull(reopen().custom)
            reopen().presets.getValue("Matin").design
        }
        assertTrue(saved.left.isEmpty())
        val button = saved.right.single()
        assertEquals("heart", button.icon)
        assertEquals("drawer", button.tap)
        assertEquals("settings", button.hold)
        assertEquals(25, button.size)

        tap("bar_cancel")
        tap("bar_edit")
        tap("bar_presets")
        tap("bar_load_Matin")
        tap("bar_review")
        compose.runOnIdle { assertNull(reopen().custom) }
        tap("bar_apply")
        compose.runOnIdle { assertEquals(saved, reopen().custom?.design) }
    }

    @Test fun anImportedImageEntersTheLibraryAndRendersOnTheSavedBar() {
        studio()
        tap("bar_background_image")
        tap("bar_import")
        val activity = host.get()
        val request = shadowOf(activity).nextStartedActivityForResult
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, request.intent.action)
        val uri = Uri.parse("content://picker/background")
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 6"><rect width="24" height="6" fill="#189A75"/></svg>"""
        shadowOf(activity.contentResolver).registerInputStream(uri, svg.byteInputStream())
        compose.runOnIdle {
            activity.activityResultRegistry.dispatchResult(request.requestCode, Activity.RESULT_OK, Intent().setData(uri))
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("bar_blur", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodesWithTag("bar_review").fetchSemanticsNodes().isNotEmpty()
        }
        val id = compose.runOnIdle {
            assertNull(reopen().custom)
            reopen().images.single()
        }
        tap("bar_review")
        tap("bar_apply")
        compose.runOnIdle { assertEquals(id, reopen().custom?.design?.image) }
        val sample = compose.onNodeWithTag("prompt_bar_sample", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        val bounds = sample.fetchSemanticsNode().boundsInWindow
        val pixel = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        try {
            compose.waitUntil(10_000) {
                val canvas = Canvas(pixel)
                canvas.translate(-bounds.center.x, -bounds.top - 10f)
                activity.window.decorView.draw(canvas)
                pixel.getPixel(0, 0) == 0xff189a75.toInt()
            }
        } finally {
            pixel.recycle()
        }
    }

    @Test
    @Config(application = App::class)
    fun longPressAndOverflowDispatchSeparatelyAndSearchStaysEditable() {
        val app = host.get().application as App
        app.applicationInfo.nativeLibraryDir = File(app.filesDir, "lib").path
        val runtime = app.runtime
        val state = LauncherState { runtime.promptBar.enabled }
        val design = BarDesign(
            agent = false, mic = false, eta = false,
            left = listOf(BarButton("star", "drawer", "settings")),
            right = listOf("camera", "eta", "search", "heart", "settings").map { BarButton(it, "settings") },
        )
        runtime.promptBar.applyStyle(requireNotNull(PromptBarStyle.parse(design.encode())))
        var settingsOpened = 0
        state.onSettings = { _, _ -> settingsOpened++ }
        host.get().setContent {
            state.BindScope()
            PromptBar(runtime, state)
        }

        val button = compose.onNodeWithTag("bar_left_0")
        button.assertIsDisplayed().assertHeightIsAtLeast(44.dp)
        compose.runOnIdle {
            assertEquals(0, settingsOpened)
            assertTrue(state.drawerClosed)
        }
        button.performTouchInput { longClick() }
        compose.runOnIdle {
            assertEquals(1, settingsOpened)
            assertTrue(state.drawerClosed)
        }
        compose.onNodeWithTag("bar_right_4").assertDoesNotExist()
        tap("bar_overflow")
        tap("bar_right_4")
        compose.onNodeWithTag("bar_right_4").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(2, settingsOpened)
            assertTrue(state.drawerClosed)
        }
        button.performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(2, settingsOpened)
            assertFalse(state.drawerClosed)
        }
        compose.onNode(hasSetTextAction()).performTextInput("abc")
        compose.runOnIdle { assertEquals("abc", state.query) }
    }
}
