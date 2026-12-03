package dev.omalauncher

import android.content.Context
import android.content.Intent
import android.os.Bundle
import dev.omalauncher.ui.WidgetPicker
import dev.omalauncher.widgets.Screen

class AndroidWidgetPickerActivity : InstantActivity() {
    override fun create(savedInstanceState: Bundle?) {
        runtime.start()
        val page = intent.getIntExtra(PAGE, 1).coerceAtLeast(1)
        val screen = Screen.entries.firstOrNull { it.key == intent.getStringExtra(SCREEN) } ?: runtime.widgets.layout.screen
        setInstantContent { WidgetPicker(runtime, page, screen, ::closeInstantly) }
    }

    companion object {
        private const val PAGE = "widgetPage"
        private const val SCREEN = "widgetScreen"

        fun open(context: Context, page: Int, screen: Screen) {
            val intent = Intent(context, AndroidWidgetPickerActivity::class.java)
                .putExtra(PAGE, page)
                .putExtra(SCREEN, screen.key)
                .addFlags(Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
            InstantActivity.startInstantly(context, intent)
        }
    }
}
