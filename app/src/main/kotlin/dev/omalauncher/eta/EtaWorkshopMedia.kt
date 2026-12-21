package dev.omalauncher.eta

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.graphics.scale
import dev.omalauncher.widgets.lang.sha256Hex
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal const val ETA_WORKSHOP_IMAGE_BYTES = 480 * 1024
internal const val ETA_WORKSHOP_ASSET_LIMIT = 12
internal const val ETA_WORKSHOP_REVISIONS = 24
internal const val ETA_WORKSHOP_INSTALL_LIMIT = 9 * 1024 * 1024
internal const val ETA_WORKSHOP_IMAGE_SYMBOL = "workshop_image_"

internal data class EtaWorkshopImageRef(val id: String, val name: String) {
    val symbol get() = ETA_WORKSHOP_IMAGE_SYMBOL + id
    fun encode(): JSONObject = JSONObject().put("id", id).put("name", name)
}

internal class EtaWorkshopImage private constructor(val ref: EtaWorkshopImageRef, val bytes: ByteArray) {
    fun withStoredRef(stored: EtaWorkshopImageRef): EtaWorkshopImage {
        require(stored.id == ref.id)
        return if (stored == ref) this else EtaWorkshopImage(stored, bytes)
    }

    companion object {
        fun imported(name: String, bytes: ByteArray): EtaWorkshopImage {
            require(bytes.size in 1..ETA_WORKSHOP_IMAGE_BYTES)
            val label = name.substringAfterLast('/').substringAfterLast('\\').filterNot(Char::isISOControl).trim().etaTextPrefix(128)
            return EtaWorkshopImage(EtaWorkshopImageRef(sha256Hex(bytes), label.ifBlank { "image" }), bytes)
        }
    }
}

internal fun etaWorkshopImageRefs(rows: JSONArray?, max: Int): List<EtaWorkshopImageRef> =
    (0 until minOf(rows?.length() ?: 0, max)).mapNotNull { i ->
        val row = rows?.optJSONObject(i) ?: return@mapNotNull null
        val id = row.optString("id").takeIf(::etaWorkshopImageId) ?: return@mapNotNull null
        val name = row.optionLabel("name", 128) ?: return@mapNotNull null
        EtaWorkshopImageRef(id, name)
    }

internal fun etaWorkshopImageId(id: String) = id.length == 64 && id.all { it in '0'..'9' || it in 'a'..'f' }

internal suspend fun loadEtaWorkshopAsset(context: Context, uri: Uri): EtaWorkshopImage = withContext(Dispatchers.IO) {
    require(uri.scheme == ContentResolver.SCHEME_CONTENT && !uri.authority.isNullOrBlank())
    val resolver = context.contentResolver
    val mime = resolver.getType(uri)
    require(mime == null || mime.startsWith("image/"))
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
        val size = info.size
        require(size.width in 1..16000 && size.height in 1..16000)
        val factor = minOf(1f, 960f / maxOf(size.width, size.height))
        decoder.setTargetSize((size.width * factor).toInt().coerceAtLeast(1), (size.height * factor).toInt().coerceAtLeast(1))
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }
    var frame = bitmap
    try {
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
        val alpha = bitmap.hasAlpha()
        val format = if (alpha) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        repeat(5) {
            val encoded = ByteArrayOutputStream()
            check(frame.compress(format, 88, encoded))
            if (encoded.size() <= ETA_WORKSHOP_IMAGE_BYTES) {
                return@withContext EtaWorkshopImage.imported(name ?: if (alpha) "image.png" else "image.jpg", encoded.toByteArray())
            }
            val smaller = frame.scale((frame.width * .72f).toInt().coerceAtLeast(1),
                (frame.height * .72f).toInt().coerceAtLeast(1), true)
            if (smaller !== frame) {
                frame.recycle()
                frame = smaller
            }
        }
        throw IllegalArgumentException("The selected picture is too large.")
    } finally { frame.recycle() }
}
