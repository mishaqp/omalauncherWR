package dev.omalauncher

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.StrictMode
import dev.omalauncher.backup.Backup
import dev.omalauncher.diagnostics.Area
import dev.omalauncher.diagnostics.LauncherDiagnostics
import dev.omalauncher.diagnostics.Signal
import dev.omalauncher.eta.EtaDraftDisplay
import dev.omalauncher.graphics.Thumbnails
import dev.omalauncher.system.AppLanguage
import dev.omalauncher.widgets.lang.MeshKernels
import dev.omalauncher.widgets.render.NativeMeshKernel

class App : Application() {
    val runtime by lazy { Runtime(this) }
    internal val etaDraftDisplay by lazy { EtaDraftDisplay(this) }

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) {
            StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder().detectDiskReads().detectDiskWrites().detectCustomSlowCalls().penaltyLog().build())
        }
        MeshKernels.kernel = NativeMeshKernel
        LauncherDiagnostics.install(this)
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        Backup.applyPending(base)
        AppLanguage.load(this, base)
    }

    override fun getResources(): Resources = AppLanguage.resources(baseContext, super.getResources())

    override fun onTrimMemory(level: Int) {
        LauncherDiagnostics.event(Area.Memory, Signal.Trim, level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) Thumbnails.release()
        super.onTrimMemory(level)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        LauncherDiagnostics.event(Area.App, Signal.Configuration, newConfig.orientation)
        // Android has set the default Locale back to the phone's.
        AppLanguage.applyDefault()
        super.onConfigurationChanged(newConfig)
    }
}
