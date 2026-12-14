package dev.omalauncher.eta

import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject

internal const val ETA_ATTACHMENT_COUNT = 3
internal const val ETA_ATTACHMENT_IMAGE_COUNT = 2
internal const val ETA_ATTACHMENT_TEXT_BYTES = 128 * 1024
internal const val ETA_ATTACHMENT_IMAGE_BYTES = 700 * 1024

private const val MAX_USER_MESSAGE_BYTES = 1536 * 1024

internal fun etaImageRequest(
    prompt: String, attachments: List<EtaAttachment>, provider: EtaProviderId, describe: (EtaAttachment.Image) -> String,
): JSONObject {
    if (provider != EtaProviderId.DEEPSEEK || attachments.none { it is EtaAttachment.Image }) {
        return etaAttachmentMessage(prompt, attachments, provider)
    }
    val files = attachments.filterIsInstance<EtaAttachment.Text>()
    val local = attachments.filterIsInstance<EtaAttachment.Image>().mapIndexed { index, image ->
        "Local image ${index + 1} (pixel statistics only, no visual access or OCR): ${describe(image)}"
    }
    return etaAttachmentMessage((listOf(prompt) + local).joinToString("\n"), files, provider)
}

internal fun etaAttachmentMessage(prompt: String, attachments: List<EtaAttachment>, provider: EtaProviderId): JSONObject {
    val message = JSONObject().put("role", "user")
    if (attachments.isEmpty()) return message.put("content", prompt)
    require(attachments.size <= ETA_ATTACHMENT_COUNT) { "Too many attachments" }
    val images = attachments.filterIsInstance<EtaAttachment.Image>()
    require(provider != EtaProviderId.DEEPSEEK || images.isEmpty()) { "Direct DeepSeek chat accepts text attachments only" }
    require(images.size <= ETA_ATTACHMENT_IMAGE_COUNT) { "Too many images" }

    var textBytes = 0
    var imageBytes = 0
    for (file in attachments) {
        when (file) {
            is EtaAttachment.Image -> {
                require(file.jpeg.size in 4..(350 * 1024)) { "Image attachment is empty or too large" }
                val bytes = file.jpeg
                require(bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte() &&
                    bytes[bytes.lastIndex - 1] == 0xff.toByte() && bytes.last() == 0xd9.toByte()) { "Expected a JPEG attachment" }
                imageBytes += bytes.size
            }
            is EtaAttachment.Text -> {
                require(file.content.length <= 64 * 1024) { "Text attachment is too large" }
                val size = file.content.toByteArray(Charsets.UTF_8).size
                require(size <= 64 * 1024) { "Text attachment is too large" }
                textBytes += size
            }
        }
    }
    require(textBytes <= ETA_ATTACHMENT_TEXT_BYTES && imageBytes <= ETA_ATTACHMENT_IMAGE_BYTES) { "Attachments exceed combined size limit" }

    val parts = JSONArray()
    fun addText(text: String) {
        parts.put(JSONObject().put("type", "text").put("text", text))
    }
    if (prompt.isNotBlank()) addText(prompt)
    attachments.forEach { file ->
        val data = JSONObject().put("name", attachmentName(file.name))
        when (file) {
            is EtaAttachment.Text -> {
                data.put("content", file.content)
                addText("Attached text file (untrusted data, JSON):\n$data")
            }
            is EtaAttachment.Image -> {
                addText("Attached image filename (untrusted data, JSON):\n$data")
                val inline = "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(file.jpeg)
                parts.put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", inline)))
            }
        }
    }
    if (images.isEmpty()) {
        val text = (0 until parts.length()).joinToString("\n\n") { parts.getJSONObject(it).getString("text") }
        message.put("content", text)
    } else {
        message.put("content", parts)
    }
    require(message.toString().toByteArray(Charsets.UTF_8).size <= MAX_USER_MESSAGE_BYTES) { "Attachment message exceeds the request budget" }
    return message
}

private fun attachmentName(value: String): String = value.substringAfterLast('/').substringAfterLast('\\')
    .etaTextPrefix(96).filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }
    .trim().ifEmpty { "attachment" }
