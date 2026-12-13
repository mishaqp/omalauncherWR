package dev.omalauncher.appwidgets

import android.app.ActivityOptions
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentSender
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.util.SizeF
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.annotation.RequiresApi
import kotlin.math.max

internal fun AppWidgetProviderInfo.dimensions(context: Context): WidgetDimensions {
    val padding = runCatching { AppWidgetHostView.getDefaultPaddingForWidget(context, provider, null) }.getOrNull()
    val modern = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    return WidgetDimensions(
        minWidth, minHeight, minResizeWidth, minResizeHeight,
        if (modern) maxResizeWidth else 0, if (modern) maxResizeHeight else 0,
        if (modern) targetCellWidth else 0, if (modern) targetCellHeight else 0,
        resizeMode and AppWidgetProviderInfo.RESIZE_HORIZONTAL != 0,
        resizeMode and AppWidgetProviderInfo.RESIZE_VERTICAL != 0,
    ).withPadding(padding?.let { it.left + it.right } ?: 0, padding?.let { it.top + it.bottom } ?: 0)
}

internal class AndroidTileView(context: Context) : AppWidgetHostView(WidgetClickContext(context)) {
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var x = 0f
    private var y = 0f
    private var downTime = 0L
    private var axis = DragAxis.Pending
    private var active = false

    init {
        (this.context as WidgetClickContext).visible = { isShown && windowVisibility == VISIBLE && hasWindowFocus() }
    }

    fun observe(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                x = event.rawX
                y = event.rawY
                axis = DragAxis.Pending
                downTime = event.downTime
            }
            MotionEvent.ACTION_MOVE -> if (axis == DragAxis.Pending) {
                axis = dragAxis(event.rawX - x, event.rawY - y, slop)
                if (axis == DragAxis.Vertical) parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_POINTER_DOWN -> cancelChild()
        }
    }

    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        super.requestDisallowInterceptTouchEvent(disallowIntercept && axis == DragAxis.Vertical)
    }

    fun cancelChild() {
        if (active) {
            active = false
            val cancel = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
            try {
                super.dispatchTouchEvent(cancel)
            } finally {
                cancel.recycle()
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) active = true
        if (!active) return false
        if (event.actionMasked == MotionEvent.ACTION_UP && axis == DragAxis.Pending &&
            event.eventTime - downTime >= ViewConfiguration.getLongPressTimeout()
        ) {
            cancelChild()
            return true
        }
        val handled = super.dispatchTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            active = false
            parent?.requestDisallowInterceptTouchEvent(false)
        }
        return handled
    }

    @Suppress("DEPRECATION")
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        val width = max(1f, w / resources.displayMetrics.density)
        val height = max(1f, h / resources.displayMetrics.density)
        runCatching {
            if (Build.VERSION.SDK_INT >= 31) {
                updateAppWidgetSize(Bundle(), listOf(SizeF(width, height)))
            } else {
                updateAppWidgetSize(Bundle(), width.toInt(), height.toInt(), width.toInt(), height.toInt())
            }
        }.onFailure { Log.w("widgets", "Unable to update widget dimensions", it) }
    }
}

private class WidgetClickContext(base: Context) : ContextWrapper(base) {
    var visible: () -> Boolean = { false }

    override fun startIntentSender(intent: IntentSender, fillInIntent: Intent?, flagsMask: Int, flagsValues: Int, extraFlags: Int) =
        startIntentSender(intent, fillInIntent, flagsMask, flagsValues, extraFlags, null)

    override fun startIntentSender(
        intent: IntentSender,
        fillInIntent: Intent?,
        flagsMask: Int,
        flagsValues: Int,
        extraFlags: Int,
        options: Bundle?,
    ) {
        val opts = if (Build.VERSION.SDK_INT >= 34 && visible()) forVisibleWidget(options) else options
        super.startIntentSender(intent, fillInIntent, flagsMask, flagsValues, extraFlags, opts)
    }

    @RequiresApi(34)
    @Suppress("DEPRECATION")
    private fun forVisibleWidget(options: Bundle?): Bundle {
        val mode = if (Build.VERSION.SDK_INT >= 36) ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE
            else ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
        val unchanged = ActivityOptions.makeBasic().toBundle()
        val widget = ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(mode).toBundle()
        for (key in unchanged.keySet()) if (unchanged.get(key) == widget.get(key)) widget.remove(key)
        return Bundle(options ?: Bundle.EMPTY).apply { putAll(widget) }
    }
}
