package dev.omalauncher.ui.home

import dev.omalauncher.linux.LinuxApp
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.lang.OwlKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class StudioAppsTest {
    @Test fun anAliasChangeMustKeepTheOriginalProfile() {
        assertEquals("com.example/.Old" to null, studioAndroidTarget("com.example/.Old"))
        assertEquals("com.example/.Old" to 123L, studioAndroidTarget("com.example/.Old@123"))
        for (invalid in listOf("", "com.example", "com.example/", "/.Old", "com.example/#0#chat",
            "com.example/.Old@", "com.example/.Old@work", "com.example/.Old@-1", "com.example/.Old@0@1",
            "com.example/.Old@9223372036854775808")) {
            assertNull(invalid, studioAndroidTarget(invalid))
        }
    }

    @Test fun searchPreservesKeysAndDistinguishesNamesSharedByDifferentApps() {
        val linux = AppHit.Linux(LinuxApp("Заметки", "notes", false, "local.notes", null))
        val owl = AppHit.Owl(WidgetSpec(File("preview.owl"), "Заметки", 0, 0, null, kind = OwlKind.App))
        val apps = listOf(linux, owl)
        assertEquals(listOf(linux, owl), studioSearch(apps, "  ЗаМе  "))
        assertEquals(listOf(linux), studioSearch(apps, "local.notes"))
        assertEquals(listOf(owl), studioSearch(apps, "PREVIEW.owl"))
        assertEquals(listOf(linux, owl), studioSearch(apps, " "))
        assertEquals(emptyList<AppHit>(), studioSearch(apps, "clock"))
    }
}
