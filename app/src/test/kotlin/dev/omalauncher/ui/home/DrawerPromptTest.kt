package dev.omalauncher.ui.home

import androidx.compose.ui.text.input.ImeAction
import org.junit.Assert.assertEquals
import org.junit.Test

class DrawerPromptTest {
    @Test
    fun physicalKeyboardGetsFocusWithoutOpeningTheIme() {
        val options = promptKeyboardOptions(searchOnly = true, drawerKeyboard = false, keyboardRequested = false)
        val actions = mutableListOf<String>()
        options.focusDrawerPrompt({ actions += "focus" }, { actions += "show IME" })

        assertEquals(listOf("focus"), actions)
        assertEquals(false, options.showKeyboardOnFocus)
        assertEquals(ImeAction.Search, options.imeAction)
    }

    @Test
    fun userCanStillExplicitlyRequestTheImeForAKeyboardlessDrawer() {
        val options = promptKeyboardOptions(searchOnly = true, drawerKeyboard = false, keyboardRequested = true)
        val actions = mutableListOf<String>()
        options.focusDrawerPrompt({ actions += "focus" }, { actions += "show IME" })

        assertEquals(listOf("focus", "show IME"), actions)
        assertEquals(true, options.showKeyboardOnFocus)
    }

    @Test
    fun ordinaryAgentPromptStillUsesSendAndShowsTheImeByDefault() {
        val options = promptKeyboardOptions(searchOnly = false, drawerKeyboard = null, keyboardRequested = false)
        assertEquals(true, options.showKeyboardOnFocus)
        assertEquals(ImeAction.Send, options.imeAction)
    }
}
