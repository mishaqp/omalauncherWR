package dev.omalauncher.appwidgets

import dev.omalauncher.widgets.AndroidWidgetItem
import java.io.File
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WidgetBindingsTest {
    @get:Rule val folder = TemporaryFolder()
    private val file get() = File(folder.root, "ids.json")
    private val clock = AndroidWidgetItem(
        "native:29850cec-5c0c-4134-9112-fa365a720bc0", "org.example/.Clock", 4_294_967_296L, -2, 4 to 3, 2 to 1,
    )
    private val calendar = clock.copy(key = "native:29850cec-5c0c-4134-9112-fa365a720bc1", provider = "org.example/.Calendar")
    private fun reload() = WidgetBindings(file)

    @Test fun plannedBindingNeverFallsThroughToManualPlacement() {
        val bind = reload().begin(clock, 41, planned = true)
        assertTrue(reload().awaiting(bind.request)!!.planned)
        val configure = reload().configure()
        assertTrue(reload().awaiting(configure.request)!!.planned)
        reload().finish()
        assertNull(reload().pending)
        assertNull(reload().ready)
        assertEquals(41, reload().id(clock))
        assertTrue(runCatching { reload().begin(clock, 42, planned = true) }.isFailure)
        assertNull(reload().discard(bind.binding.copy(id = 43)))
        assertEquals(41, reload().discard(bind.binding))
        assertNull(reload().id(clock))
    }

    @Test fun cancellingPlannedSetupDoesNotAffectManualWidgets() {
        val store = reload()
        store.begin(clock, 10)
        store.finish()
        store.consume()
        store.begin(calendar, 11, planned = true)
        store.configure()
        assertEquals(11, reload().cancel())
        assertNull(reload().id(calendar))
        assertEquals(10, reload().id(clock))
    }

    @Test fun resultResumesOnlyItsOwnStepAfterRecreation() {
        val bind = reload().begin(clock, 41)
        assertTrue(bind.request in 12001..65534)
        val rotated = reload()
        assertNull(rotated.awaiting(1))
        assertEquals(bind, rotated.awaiting(bind.request))
        assertNull(rotated.ready)
        val configure = rotated.configure()
        val restored = reload()
        assertNull(restored.awaiting(bind.request))
        assertEquals(configure, restored.awaiting(configure.request))
        assertEquals(BindingStage.Configure, configure.stage)
        assertTrue(configure.accepts(null))
        assertTrue(configure.accepts(41))
        assertFalse(configure.accepts(0))
        assertFalse(configure.accepts(42))
        assertEquals(setOf(41), restored.ids)
        assertNull(restored.id(clock))
        assertNull(restored.finish())
        assertNull(restored.awaiting(configure.request))
        assertEquals(clock, reload().ready)
        assertTrue(reload().retain(emptySet()).isEmpty())
        assertNull(reload().cancel())
        assertEquals(41, reload().id(clock))
        reload().consume()
        assertNull(reload().pending)
        assertNull(reload().ready)
        assertEquals(41, reload().id(clock))
    }

    @Test fun cancellationDuringBindOrConfigurationLeavesPreviousBindingUntouched() {
        val store = reload()
        store.begin(clock, 1)
        store.finish()
        store.consume()
        val canceled = store.begin(clock, 2)
        assertEquals(2, store.cancel())
        assertNull(store.cancel())
        val retry = store.begin(clock, 3)
        assertNotEquals(canceled.request, retry.request)
        store.configure()
        assertEquals(3, reload().cancel())
        assertEquals(setOf(1), reload().ids)
        assertEquals(1, reload().id(clock))
        assertNull(reload().pending)
    }

    @Test fun replacingProviderReleasesOnlyThePreviousLocalIdAfterSuccess() {
        val store = reload()
        store.begin(clock, 12)
        store.finish()
        store.consume()
        val changed = clock.copy(provider = calendar.provider)
        assertNull(store.id(changed))
        assertNull(store.id(clock.copy(profile = 0)))
        assertNull(store.id(clock.copy(key = calendar.key)))
        assertEquals(12, store.id(clock.copy(page = 2, size = 1 to 1)))
        store.begin(changed, 15)
        assertEquals(12, store.finish())
        assertNull(store.id(clock))
        assertEquals(15, reload().id(changed))
        assertEquals(setOf(15), reload().ids)
    }

    @Test fun reconciliationDropsObsoleteIdsWithoutDisturbingPendingAndRefusesDuplicates() {
        val store = reload()
        store.begin(clock, 42)
        assertThrows(IllegalStateException::class.java) { store.begin(calendar, 43) }
        store.finish()
        store.consume()
        assertThrows(IllegalStateException::class.java) { store.begin(calendar, 42) }
        store.begin(calendar, 43)
        assertFalse(store.hasUnusedBindings(setOf(clock.key)))
        assertTrue(store.hasUnusedBindings(emptySet()))
        assertEquals(setOf(42), store.retain(emptySet()))
        assertFalse(store.hasUnusedBindings(emptySet()))
        assertEquals(setOf(43), reload().ids)
        assertEquals(calendar, reload().pending?.item)
        assertTrue(reload().retain(setOf(calendar.key)).isEmpty())
    }

    @Test fun malformedOrDuplicatedEntriesDisableDestructiveCleanup() {
        val store = reload()
        store.begin(clock, 17)
        store.finish()
        store.consume()
        val saved = JSONObject(file.readText())
        val rows = saved.getJSONObject("data").getJSONArray("bindings")
        rows.put(rows.getJSONObject(0))
        file.writeText(saved.toString())
        val broken = reload()
        assertFalse(broken.readable)
        assertTrue(broken.retain(emptySet()).isEmpty())
        assertThrows(IllegalStateException::class.java) { broken.begin(calendar, 18) }
        assertEquals(saved.toString(), file.readText())
    }
}
