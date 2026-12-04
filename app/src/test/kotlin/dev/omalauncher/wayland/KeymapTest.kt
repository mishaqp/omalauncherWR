package dev.omalauncher.wayland

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class KeymapTest {
    @get:Rule val tmp = TemporaryFolder()

    private val codes = (2..13) + (16..27) + (30..37)

    private val base =
        """
        xkb_keymap {
        xkb_keycodes "(unnamed)" {
        	minimum = 8;
        	maximum = 255;
        KEYS
        };

        xkb_types "(unnamed)" {
        };

        xkb_symbols "(unnamed)" {
            key <K2> { [ 1, exclam ] };
            key <K30> { [ a, A ] };
        };

        };
        """.trimIndent().replace("KEYS", codes.joinToString("\n") { "\t<K$it> = ${it + 8};" })

    private val dir by lazy { File(tmp.root, "keymaps") }

    private fun Keymap.text() = file.readText()

    @Test fun startsWithTheBaseKeymap() {
        val keymap = Keymap(base, dir)
        assertEquals(base + "\u0000", keymap.text())
    }

    @Test fun bindsCyrillicToAStandardKeyInTheSecondGroup() {
        val keymap = Keymap(base, dir)
        assertEquals(2 to true, keymap.slotFor('Ё'.code))
        val text = keymap.text()
        assertTrue(text.endsWith("\u0000"))
        assertEquals(base.substringBefore("xkb_types"), text.substringBefore("xkb_types"))
        val symbols = text.substringAfter("xkb_symbols")
        assertTrue(symbols.contains("key <K2> { [ 1, exclam ] };"))
        assertTrue(symbols.contains("override key <K2> { type[Group2] = \"ONE_LEVEL\", symbols[Group2] = [ U0401 ] };"))
    }

    @Test fun reusesASlotWithoutANewKeymap() {
        val keymap = Keymap(base, dir)
        keymap.slotFor('你'.code)
        val file = keymap.file
        assertEquals(2 to false, keymap.slotFor('你'.code))
        assertEquals(file, keymap.file)
    }

    @Test fun bindsCharactersBeyondTheBmp() {
        val keymap = Keymap(base, dir)
        keymap.slotFor(0x1F600)
        assertTrue(keymap.text().contains("[ U1F600 ]"))
    }

    @Test fun remapsAnImeCharacterWhileItsPhysicalKeyIsHeld() {
        val keymap = Keymap(base, dir)
        assertEquals(2 to true, keymap.slotFor('Ё'.code))
        assertEquals(3 to true, keymap.slotFor('Ё'.code, setOf(2)))
        assertFalse(keymap.text().contains("override key <K2>"))
        assertEquals(3 to false, keymap.slotFor('Ё'.code))
    }

    @Test fun doesNotBorrowKeysThatAreAllHeld() {
        val keymap = Keymap(base, dir)
        assertNull(keymap.slotFor('Ё'.code, codes.toSet()))
        assertEquals(base + "\u0000", keymap.text())
    }

    @Test fun evictsTheLeastRecentlyUsedSlot() {
        val keymap = Keymap(base, dir)
        for (i in 0 until 32) keymap.slotFor(0x4E00 + i)
        keymap.slotFor(0x4E00)
        assertEquals(3 to true, keymap.slotFor(0x5000))
        val text = keymap.text()
        assertTrue(text.contains("key <K3> { type[Group2] = \"ONE_LEVEL\", symbols[Group2] = [ U5000 ] };"))
        assertFalse(text.contains("U4E01"))
        assertTrue(text.contains("U4E00"))
    }

    @Test fun keepsOnlyTheCurrentFile() {
        val keymap = Keymap(base, dir)
        for (c in "æøå") keymap.slotFor(c.code)
        assertEquals(setOf("keymap-3.xkb"), dir.list()!!.toSet())
    }
}
