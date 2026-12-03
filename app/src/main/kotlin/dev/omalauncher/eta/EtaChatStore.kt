package dev.omalauncher.eta

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import dev.omalauncher.widgets.lang.sha256Hex
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal const val ETA_PROMPT_LIMIT = 4_000
internal const val ETA_REPLY_LIMIT = 16_000
internal const val ETA_MODEL_ID_LIMIT = 180
internal const val ETA_KEY_LIMIT = 512
private const val HISTORY_MESSAGES = 40
private const val HISTORY_CHARACTERS = 64 * 1024
private const val HISTORY_FILE_BYTES = HISTORY_CHARACTERS * 6 + 4096

internal fun retainEtaHistory(messages: List<EtaMessage>): List<EtaMessage> {
    val recent = ArrayList<EtaMessage>(HISTORY_MESSAGES)
    var characters = 0
    for (message in messages.asReversed()) {
        if (message.role !in listOf("user", "assistant") || message.text.isBlank()) continue
        val text = message.text.take(ETA_REPLY_LIMIT)
        if (recent.size == HISTORY_MESSAGES || characters + text.length > HISTORY_CHARACTERS) break
        recent += EtaMessage(message.role, text)
        characters += text.length
    }
    return recent.asReversed().dropWhile { it.role != "user" }
}

internal fun redactEtaKey(text: String, key: String): String =
    if (key.isEmpty()) text else text.replace(key, "[redacted]")

internal class EtaChatStore(context: Context, target: String?) {
    private val directory = File(context.noBackupFilesDir, "eta-chat-v1")
    private val configFile = AtomicFile(File(directory, "config.bin"))
    private val historyName = target?.let { "history-${sha256Hex(it.toByteArray())}.bin" } ?: "history.bin"
    private val historyFile = AtomicFile(File(directory, historyName))

    fun config(): EtaConfig? = read(configFile, 8192)?.let { text ->
        val data = JSONObject(text)
        EtaConfig(apiKey = data.getString("key"), model = data.getString("model"))
    }

    fun saveConfig(config: EtaConfig?) {
        if (config == null) {
            delete(configFile)
        } else {
            write(configFile, JSONObject().put("key", config.apiKey).put("model", config.model).toString())
        }
    }

    fun history(): List<EtaMessage> {
        val data = read(historyFile, HISTORY_FILE_BYTES)?.let(::JSONArray) ?: return emptyList()
        return retainEtaHistory(List(data.length().coerceAtMost(HISTORY_MESSAGES)) { index ->
            val row = data.getJSONObject(index)
            EtaMessage(row.getString("role"), row.getString("text"))
        })
    }

    fun saveHistory(messages: List<EtaMessage>) {
        if (messages.isEmpty()) {
            delete(historyFile)
        } else {
            val data = JSONArray()
            for (message in retainEtaHistory(messages)) {
                data.put(JSONObject().put("role", message.role).put("text", message.text))
            }
            write(historyFile, data.toString())
        }
    }

    private fun read(file: AtomicFile, limit: Int): String? = synchronized(files) {
        val bytes = try {
            file.openRead().use { input ->
                if (input.channel.size() !in (IV_BYTES + 16L)..limit.toLong()) throw IOException("Invalid Eta data length")
                input.readBytes()
            }
        } catch (_: FileNotFoundException) {
            if (file.baseFile.exists()) throw IOException("Eta data could not be opened")
            return@synchronized null
        }
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_BYTES))
        cipher.updateAAD(file.baseFile.name.toByteArray())
        cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES).decodeToString(throwOnInvalidSequence = true)
    }

    private fun write(file: AtomicFile, text: String) = synchronized(files) {
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(file.baseFile.name.toByteArray())
        val bytes = cipher.iv + cipher.doFinal(text.encodeToByteArray(throwOnInvalidSequence = true))
        val output = file.startWrite()
        try {
            output.write(bytes)
            output.fd.sync()
            file.finishWrite(output)
        } catch (failure: Exception) {
            file.failWrite(output)
            throw failure
        }
    }

    private fun delete(file: AtomicFile) = synchronized(files) {
        file.delete()
        if (file.baseFile.exists()) throw IOException("Eta data could not be removed")
    }

    private companion object {
        const val ALIAS = "omalauncher-eta-chat-v1"
        const val CIPHER = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        val files = Any()

        fun key(): SecretKey {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
            val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(spec) }.generateKey()
        }
    }
}
