package dev.omalauncher

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.util.Log
import dev.omalauncher.system.AppLanguage
import dev.omalauncher.ui.home.DesktopGestures
import dev.omalauncher.widgets.lang.MeshKernels
import dev.omalauncher.widgets.render.NativeMeshKernel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class App : Application() {
    internal var desktopResult: Boolean? = null
        private set

    val runtime by lazy { Runtime(this) }

    override fun onCreate() {
        super.onCreate()
        val swap = DesktopGestures.swap(this)
        desktopResult = swap.start()
        if (desktopResult != null || swap.hasWork) CoroutineScope(Dispatchers.IO).launch {
            try {
                swap.cleanUp()
            } catch (e: Exception) {
                Log.w("desktop", "Cannot remove the retired desktop copy", e)
            }
        }
        MeshKernels.kernel = NativeMeshKernel
        dev.omalauncher.system.SystemIntegration.install(this)
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        AppLanguage.load(this, base)
    }

    override fun getResources(): Resources = AppLanguage.resources(baseContext, super.getResources())

    override fun onConfigurationChanged(newConfig: Configuration) {
        // Android has set the default Locale back to the phone's.
        AppLanguage.applyDefault()
        super.onConfigurationChanged(newConfig)
    }
}
