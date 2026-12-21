package dev.omalauncher.ui.home

import android.content.ComponentName
import android.os.Process
import dev.omalauncher.apps.AndroidApp
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class BarAppSelectionTest {
    @Test fun packageNamesNeverFallThroughToOtherProfilesOrRenamedActivities() {
        val app = AndroidApp("Browser", ComponentName("org.example", "org.example.Main"), Process.myUserHandle())
        val work = app.copy(profile = 42)
        val clone = app.copy(profile = 43, clone = true)
        val all = listOf(work, clone, app)
        assertSame(app, resolveBarApp(all, "app:org.example"))
        assertSame(app, resolveBarApp(all, "app:org.example/.Main"))
        assertSame(work, resolveBarApp(all, "app:org.example/.Main@42"))
        assertSame(clone, resolveBarApp(all, "app:org.example/.Main@43"))
        assertNull(resolveBarApp(listOf(work, clone), "app:org.example"))
        assertNull(resolveBarApp(all, "app:org.example/.Main@44"))
        val second = app.copy(component = ComponentName("org.example", "org.example.Other"))
        assertNull(resolveBarApp(all + second, "app:org.example"))
        assertSame(second, resolveBarApp(all + second, "app:org.example/.Other"))
        assertNull(resolveBarApp(all, "app:org.example/.Gone"))
        assertNull(resolveBarApp(all, "app:org.ex"))
        assertNull(resolveBarApp(all, "org.example"))
    }
}
