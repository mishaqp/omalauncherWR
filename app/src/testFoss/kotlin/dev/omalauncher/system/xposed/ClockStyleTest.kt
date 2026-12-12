package dev.omalauncher.system.xposed

import dev.omalauncher.system.XposedBridge
import dev.omalauncher.system.XposedStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test
import java.io.File
import java.util.Properties

class ClockStyleTest {
    @Test fun noFrameworkDoesNotActivateOrSaveClockSettings() = runBlocking {
        assertEquals(XposedStatus.DISCONNECTED, XposedBridge.status())
        assertFalse(XposedBridge.sync())
        assertFalse(XposedBridge.requestClockScope())
    }

    @Test fun disabledOptionsLeaveTheOriginalClockObjectIntact() {
        val original = StringBuilder("10:42 PM")
        assertSame(original, ClockStyle(false, false).format(original))
    }

    @Test fun emptyClockNeverShowsADateByItself() {
        val blank = StringBuilder()
        assertSame(blank, ClockStyle(true, true).format(blank))
    }

    @Test fun scopeIsStaticAndRestrictedToSystemUi() {
        val metadata = File("src/foss/resources/META-INF/xposed")
        assertEquals(listOf("com.android.systemui"), metadata.resolve("scope.list").readLines())
        assertEquals(listOf("dev.omalauncher.system.xposed.ClockEntry"), metadata.resolve("java_init.list").readLines())
        val properties = Properties().apply { metadata.resolve("module.prop").inputStream().use(::load) }
        assertEquals("true", properties.getProperty("staticScope"))
        assertEquals("101", properties.getProperty("minApiVersion"))
        assertEquals("102", properties.getProperty("targetApiVersion"))
    }
}
