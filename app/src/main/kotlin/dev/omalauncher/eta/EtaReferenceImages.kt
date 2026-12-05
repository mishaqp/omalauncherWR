package dev.omalauncher.eta

import java.io.IOException
import java.util.Base64
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal object EtaReferenceImages {
    const val FILE_LIMIT = 1024 * 1024
    private const val JPEG_LIMIT = 350 * 1024
    private const val IMAGE_LIMIT = 2

    private fun validate(image: EtaAttachment.Image) {
        val name = image.name
        require(name.length in 1..96 && name.isNotBlank() && name == name.trim() && '/' !in name && '\\' !in name &&
            name.codePoints().noneMatch { Character.isISOControl(it) || Character.getType(it) == Character.FORMAT.toInt() } &&
            Charsets.UTF_8.newEncoder().canEncode(name)) { "Invalid reference image name" }
        val bytes = image.jpeg
        require(bytes.size in 4..JPEG_LIMIT && bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte() &&
            bytes[bytes.lastIndex - 1] == 0xff.toByte() && bytes.last() == 0xd9.toByte()) { "Invalid reference JPEG" }
    }

    fun encode(id: String, images: List<EtaAttachment.Image>): String {
        require(images.size in 1..IMAGE_LIMIT)
        val items = JSONArray()
        for (image in images) {
            validate(image)
            items.put(JSONObject().put("name", image.name).put("jpeg", Base64.getUrlEncoder().withoutPadding().encodeToString(image.jpeg)))
        }
        return JSONObject().put("chat", id).put("images", items).toString()
    }

    fun decode(id: String, text: String): List<EtaAttachment.Image> {
        try {
            val root = JSONObject(text)
            require(root.getString("chat") == id)
            val rows = root.getJSONArray("images")
            require(rows.length() in 1..IMAGE_LIMIT)
            return List(rows.length()) { i ->
                val row = rows.getJSONObject(i)
                val encoded = row.getString("jpeg")
                require(encoded.length <= 4 * ((JPEG_LIMIT + 2) / 3))
                EtaAttachment.Image(row.getString("name"), Base64.getUrlDecoder().decode(encoded)).also(::validate)
            }
        } catch (_: IllegalArgumentException) {
            throw IOException("Invalid Eta reference image")
        } catch (_: JSONException) {
            throw IOException("Invalid Eta reference image")
        }
    }
}
