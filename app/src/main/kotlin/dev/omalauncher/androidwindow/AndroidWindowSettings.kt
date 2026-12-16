package dev.omalauncher.androidwindow

import android.content.Context
import android.os.Build
import androidx.core.content.edit
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.upgrade.Versioned
import org.json.JSONObject
import kotlin.math.roundToInt

private const val KEY = "hyprland.androidWindows"
private const val VERSION = 1

internal enum class AndroidMethod { Auto, Root, Shizuku }

internal data class AndroidRaster(
    val width: Int,
    val height: Int,
    val dpi: Int,
    val refresh: Int,
)

internal data class AndroidWindowSettings(
    val enabled: Boolean = false,
    val method: AndroidMethod = AndroidMethod.Auto,
    val scale: Int = 100,
    val density: Int = 0,
    val refresh: Int = 0,
) {
    fun raster(width: Int, height: Int, hostDpi: Int, api: Int = Build.VERSION.SDK_INT): AndroidRaster {
        val factor = minOf(scale.coerceIn(50, 100) / 100.0, 4096.0 / maxOf(1, width, height))
        val fit = minOf(hostDpi.coerceAtLeast(120), width / 2, (height / 1.5).roundToInt())
        val logicalDpi = density.takeIf { it in 120..640 } ?: fit
        return AndroidRaster(
            (width * factor).roundToInt().coerceIn(32, 4096),
            (height * factor).roundToInt().coerceIn(32, 4096),
            (logicalDpi * factor).roundToInt().coerceIn(60, 960),
            refresh.takeIf { api >= 34 && it in rates } ?: 0,
        )
    }

    fun releasesWindow(next: AndroidWindowSettings) =
        !next.enabled || method != next.method || refresh != next.refresh

    fun encode(): String = Versioned.write(
        VERSION,
        JSONObject().put("enabled", enabled).put("method", method.name)
            .put("scale", scale).put("density", density).put("refresh", refresh),
    )

    companion object {
        val rates = listOf(0, 30, 60, 90, 120)

        fun decode(text: String?): AndroidWindowSettings {
            val obj = Versioned.read(text, VERSION) as? JSONObject ?: return AndroidWindowSettings()
            val method = AndroidMethod.entries.firstOrNull { it.name == obj.optString("method") }
                ?: return AndroidWindowSettings()
            return AndroidWindowSettings(
                enabled = obj.opt("enabled") == true,
                method = method,
                scale = obj.optInt("scale").takeIf { it in 50..100 } ?: 100,
                density = obj.optInt("density").takeIf { it in 120..640 } ?: 0,
                refresh = obj.optInt("refresh").takeIf { it in rates } ?: 0,
            )
        }
    }
}

internal fun loadAndroidWindowSettings(context: Context): AndroidWindowSettings {
    val raw = try {
        LauncherData.prefs(context).getString(KEY, null)
    } catch (_: ClassCastException) {
        null
    }
    return AndroidWindowSettings.decode(raw)
}

internal fun AndroidWindowSettings.save(context: Context) {
    LauncherData.prefs(context).edit { putString(KEY, encode()) }
}
