package dev.omalauncher.androidwindow

import android.content.ComponentName
import android.os.IBinder
import android.os.Parcel

internal data class RecentWindow(val taskId: Int, val component: ComponentName, val uid: Int)

internal object WindowProtocol {
    const val MAX_WINDOWS = 3
    const val MAX_RECENTS = 32
    const val MAX_PREVIEW = 96 * 1024
    const val NAME = "dev.omalauncher.androidwindow.Session.v3"
    const val HELLO = IBinder.FIRST_CALL_TRANSACTION
    const val OPEN = HELLO + 1
    const val ATTACH = HELLO + 2
    const val RESIZE = HELLO + 3
    const val PAUSE = HELLO + 4
    const val MOTION = HELLO + 5
    const val CANCEL = HELLO + 6
    const val BACK = HELLO + 7
    const val RESTORE = HELLO + 8
    const val CLOSE = HELLO + 9

    const val LIST = HELLO + 10
    const val THUMBNAIL = HELLO + 11
    const val CLEAR_LIST = HELLO + 12
    const val RELEASE = HELLO + 13
    const val RECOVER = HELLO + 14

    const val READY = 100
    const val SHOWN = 101
    const val CLOSED = 102
    const val WARNING = 103

    const val RECENTS = 104
    const val PREVIEW = 105
    const val RETURNED = 106
    const val RECOVERED = 107
    const val UPDATE_FAILED = 108

    fun writeRecent(data: Parcel, entry: RecentWindow) {
        data.writeInt(entry.taskId)
        entry.component.writeToParcel(data, 0)
        data.writeInt(entry.uid)
    }

    fun readRecent(data: Parcel) = RecentWindow(data.readInt(), ComponentName.CREATOR.createFromParcel(data), data.readInt())

    fun send(binder: IBinder, code: Int, write: Parcel.() -> Unit = {}): Boolean {
        val data = Parcel.obtain()
        return try {
            data.writeInterfaceToken(NAME)
            data.write()
            binder.transact(code, data, null, IBinder.FLAG_ONEWAY)
        } catch (_: Exception) {
            false
        } finally {
            data.recycle()
        }
    }

    fun writeRaster(data: Parcel, size: AndroidRaster) {
        data.writeInt(size.width)
        data.writeInt(size.height)
        data.writeInt(size.dpi)
        data.writeInt(size.refresh)
    }

    fun raster(width: Int, height: Int, density: Int, refresh: Int): AndroidRaster {
        require(width in 32..4096 && height in 32..4096 && density in 60..960 &&
            refresh in AndroidWindowSettings.rates) { "INVALID_SIZE" }
        return AndroidRaster(width, height, density, refresh)
    }

    fun diagnostic(message: String?, fallback: String) =
        message?.takeIf { it.length in 2..56 && it.all { c -> c in 'A'..'Z' || c in '0'..'9' || c == '_' } } ?: fallback
}
