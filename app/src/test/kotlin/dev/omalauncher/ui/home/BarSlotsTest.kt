package dev.omalauncher.ui.home

import androidx.compose.ui.unit.dp
import dev.omalauncher.bar.BarButton
import dev.omalauncher.bar.BarDesign
import org.junit.Assert.*
import org.junit.Test

class BarSlotsTest {
    @Test fun noLostOrReorderedActionsAsAvailableSpaceChanges() {
        for (total in 0..6) for (split in 0..total) {
            val buttons = List(total) { BarButton("star", "settings", "search", 16 + it * 4) }
            val design = BarDesign(left = buttons.take(split), right = buttons.drop(split))
            val allTags = barSlots(design, 600).let { it.left + it.right }.map { it.tag }
            assertEquals(total, allTags.distinct().size)
            for (width in -20..450) {
                val slots = barSlots(design, width)
                val visible = slots.left + slots.right
                val flat = visible + slots.more
                assertEquals(total, flat.size)
                assertEquals(allTags.toSet(), flat.map { it.tag }.toSet())
                assertEquals(design.left.take(slots.left.size), slots.left.map { it.button })
                assertEquals(design.right.take(slots.right.size), slots.right.map { it.button })
                assertEquals(total * BAR_CELL > maxOf(BAR_CELL, width), slots.more.isNotEmpty())
                val count = visible.size + if (slots.more.isEmpty()) 0 else 1
                assertTrue(count * BAR_CELL <= maxOf(BAR_CELL, width))
            }
        }
    }

    @Test fun aSingleButtonUsesTheLastSlotDirectlyOnEitherSide() {
        val buttons = listOf(BarButton("heart", "drawer", "settings"))
        for (width in listOf(-20, 0, BAR_CELL - 1, BAR_CELL, BAR_CELL + 1)) {
            val left = barSlots(BarDesign(left = buttons), width)
            val right = barSlots(BarDesign(right = buttons), width)
            assertEquals(buttons.single(), left.left.single().button)
            assertEquals(buttons.single(), right.right.single().button)
            assertTrue(left.more.isEmpty() && right.more.isEmpty())
        }
    }

    @Test fun togglesAndTypingAllocateSpaceForTheTextField() {
        val width = 72.dp
        val plain = barOccupied(false, false, false, width)
        assertTrue(plain >= 64)
        val all = barOccupied(true, true, true, width)
        assertEquals(plain + 72 + 40 + 48, all)
        assertEquals(all + 32 + 72, barOccupied(true, true, true, width, true, width))
    }

    @Test fun narrowBarsKeepSpaceForTypingAndRestoreAllActionsWhenCleared() {
        val design = BarDesign(left = List(3) { BarButton("eta", "eta") }, right = List(3) { BarButton("search", "search") })
        val free = 300 - barOccupied(true, true, true, 56.dp, true, 67.dp)
        assertEquals(NoButtons, barSlots(design, free, typing = true))
        assertEquals(6, barSlots(design, free).more.size)
        assertEquals(6, barSlots(design, BAR_CELL, typing = true).more.size)
    }

    @Test fun pendingImagesAndAppsAreNeverResolvedFromAnEmptyCatalog() {
        val picture = "f".repeat(64)
        val design = BarDesign(image = picture,
            left = listOf(BarButton("image:$picture", "app:org.example/.Main@4", "app:org.example")))
        val apps = setOf("app:org.example/.Main@4", "app:org.example")
        assertEquals(apps + "image:$picture", missingBarRefs(design, emptyList(), emptySet()))
        assertEquals(apps, missingBarRefs(design, emptyList(), setOf(picture)))
    }
}
