package dev.omalauncher

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Process
import android.util.Log
import android.widget.Toast
import dev.omalauncher.system.AppLanguage
import androidx.activity.ComponentActivity
import dev.omalauncher.widgets.Screen
import java.util.UUID

class AddWidgetActivity : ComponentActivity() {
    private val runtime get() = (application as App).runtime
    private val catalog get() = runtime.appWidgets
    private var request: String? = null
    private var component: ComponentName? = null
    private var id = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        AppLanguage.applyTo(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (application !is App) return finish()
        runtime.start()
        val token = intent.getStringExtra(REQUEST)?.takeIf { runCatching { UUID.fromString(it).toString() == it }.getOrDefault(false) } ?: return finish()
        request = token
        @Suppress("DEPRECATION")
        val provider = intent.getParcelableExtra<ComponentName>(PROVIDER) ?: return finish()
        component = provider
        try {
            id = catalog.reserved(token) ?: AppWidgetManager.INVALID_APPWIDGET_ID
            if (id > 0 && runtime.widgets.androidWidgets.items.any { it.id == id && it.provider == provider }) {
                catalog.finishRequest(token, id, placed = true)
                id = AppWidgetManager.INVALID_APPWIDGET_ID
                return finish()
            }
            if (savedInstanceState?.containsKey(ALLOCATED) == true) {
                if (savedInstanceState.getInt(ALLOCATED) != id || id <= 0) finish()
                return
            }
            val info = catalog.resolve(provider) ?: return fail()
            id = catalog.reserve(token)
            if (id <= 0) return fail()
            if (catalog.bind(id, info) || bound() != null) {
                configureOrAdd(info)
            } else {
                val consent = catalog.bindIntent(id, info) ?: return fail()
                @Suppress("DEPRECATION")
                startActivityForResult(consent, BIND)
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "cannot bind $provider", e)
            fail()
        } catch (e: java.io.IOException) {
            Log.w(TAG, "cannot reserve a widget id", e)
            fail()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (id > 0) outState.putInt(ALLOCATED, id)
    }

    @Deprecated("AppWidgetHost starts configuration for a result through the activity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != BIND && requestCode != CONFIGURE) return
        if (resultCode != RESULT_OK) return finish()
        val info = bound() ?: return fail()
        if (requestCode == BIND) configureOrAdd(info) else add(info)
    }

    private fun bound(): AppWidgetProviderInfo? = catalog.info(id)?.takeIf { it.provider == component && it.profile == Process.myUserHandle() }

    private fun configureOrAdd(info: AppWidgetProviderInfo) {
        if (!catalog.needsConfiguring(info)) return add(info)
        if (!catalog.configure(this, id, CONFIGURE)) fail()
    }

    private fun add(info: AppWidgetProviderInfo) {
        val token = request ?: return finish()
        if (runCatching { catalog.reserved(token) }.getOrNull() != id || bound() == null) return fail()
        val widgets = runtime.widgets
        val page = intent.getIntExtra(PAGE, 1).coerceAtLeast(1)
        val screen = Screen.entries.firstOrNull { it.key == intent.getStringExtra(SCREEN) } ?: widgets.layout.screen
        val item = catalog.item(id, info, page, widgets.layout, screen)
        val key = intent.getStringExtra(REPLACING)
        val store = widgets.androidWidgets
        val saved = if (key == null) {
            store.add(item, screen)
        } else {
            val old = store.items.firstOrNull { it.key == key && it.provider == info.provider } ?: return fail()
            store.replace(old, item)
        }
        if (!saved) return fail()
        catalog.finishRequest(token, id, placed = true)
        id = AppWidgetManager.INVALID_APPWIDGET_ID
        finish()
    }

    private fun fail() {
        Toast.makeText(this, R.string.android_widgets_add_failed, Toast.LENGTH_SHORT).show()
        finish()
    }

    override fun onDestroy() {
        if (isFinishing && id > 0) {
            request?.let { catalog.finishRequest(it, id, placed = id in runtime.widgets.androidWidgets.ids) }
        }
        super.onDestroy()
    }

    companion object {
        private const val TAG = "AddWidget"
        private const val PROVIDER = "provider"
        private const val PAGE = "page"
        private const val SCREEN = "screen"
        private const val REQUEST = "request"
        private const val ALLOCATED = "allocated"
        private const val REPLACING = "replacing"
        private const val BIND = 1
        private const val CONFIGURE = 2

        fun start(context: Context, provider: ComponentName, page: Int, replacing: String? = null, screen: Screen? = null) = context.startActivity(
            Intent(context, AddWidgetActivity::class.java)
                .putExtra(PROVIDER, provider)
                .putExtra(PAGE, page)
                .putExtra(SCREEN, screen?.key)
                .putExtra(REPLACING, replacing)
                .putExtra(REQUEST, UUID.randomUUID().toString())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK),
        )
    }
}
