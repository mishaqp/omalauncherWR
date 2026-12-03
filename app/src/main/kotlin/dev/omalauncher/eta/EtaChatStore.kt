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
private const val TRANSCRIPT_CHARACTERS = 160 * 1024
private const val HISTORY_FILE_BYTES = TRANSCRIPT_CHARACTERS * 6 + 4096
private const val MAX_CONVERSATIONS = 512
private const val MAX_PROFILES = 128

internal data class EtaProfiles(val selected: String?, val profiles: List<EtaConfig>) {
    val active: EtaConfig? get() = profiles.firstOrNull { it.profileKey == selected }
}

internal data class EtaConversationSummary(val id: String, val title: String, val preview: String)

internal fun retainEtaTranscript(messages: List<EtaMessage>): List<EtaMessage> {
    val result = ArrayDeque<EtaMessage>()
    var length = 0
    val starts = messages.indices.filter { messages[it].role == "user" }
    for (group in starts.indices.reversed()) {
        val turn = messages.subList(starts[group], starts.getOrElse(group + 1) { messages.size })
        val count = turn.sumOf { it.text.length + (it.providerMessage?.length ?: 0) }
        val eligible = turn.size <= 100 && count <= TRANSCRIPT_CHARACTERS
        val safeTurn = if (eligible) turn else turn.filter { it.role in setOf("user", "assistant") && it.text.isNotBlank() }
            .map { it.copy(text = it.text.etaTextPrefix(ETA_REPLY_LIMIT), providerMessage = null) }.take(8)
        val added = safeTurn.sumOf { it.text.length + (it.providerMessage?.length ?: 0) }
        if (result.size + safeTurn.size > 140 || length + added > TRANSCRIPT_CHARACTERS) break
        safeTurn.asReversed().forEach(result::addFirst)
        length += added
    }
    return result.toList()
}

internal fun retainEtaHistory(messages: List<EtaMessage>): List<EtaMessage> {
    val recent = ArrayList<EtaMessage>(HISTORY_MESSAGES)
    var characters = 0
    for (message in messages.asReversed()) {
        if (message.role !in listOf("user", "assistant") || message.text.isBlank()) continue
        val text = message.text.etaTextPrefix(ETA_REPLY_LIMIT)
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
    private val profilesFile = AtomicFile(File(directory, "profiles.bin"))
    private val historyName = target?.let { "history-${sha256Hex(it.toByteArray())}.bin" } ?: "history.bin"
    private val historyFile = AtomicFile(File(directory, historyName))
    private val conversationFile = AtomicFile(File(directory, "index-$historyName"))

    private fun legacyConfig(): EtaConfig? = read(configFile, 8192)?.let { text ->
        val data = JSONObject(text)
        EtaConfig(apiKey = data.getString("key"), model = data.getString("model"))
    }

    fun profiles(): EtaProfiles {
        val text = read(profilesFile, 1024 * 1024)
            ?: return legacyConfig().let { config -> EtaProfiles(config?.profileKey, listOfNotNull(config)) }
        val data = JSONObject(text)
        val rows = data.getJSONArray("items")
        val values = (0 until rows.length().coerceAtMost(MAX_PROFILES)).mapNotNull { i ->
            val row = rows.getJSONObject(i)
            val provider = runCatching { EtaProviderId.valueOf(row.getString("provider")) }.getOrNull() ?: return@mapNotNull null
            val codex = row.optJSONObject("codex")?.let {
                EtaCodexSession(it.getString("account"), it.getString("subject"), it.getString("access"), it.getString("refresh"), it.getLong("expires"))
            }
            if (provider == EtaProviderId.CODEX && codex == null) return@mapNotNull null
            EtaConfig(row.getString("key"), row.getString("model"), provider, codex)
        }
        return EtaProfiles(data.optString("selected").ifBlank { null }, values)
    }

    fun saveProfiles(config: EtaProfiles) {
        require(config.profiles.size <= MAX_PROFILES) { "Eta profile limit reached" }
        val values = config.profiles.map { profile ->
            val session = profile.codex?.let {
                JSONObject().put("account", it.accountId).put("subject", it.subject).put("access", it.accessToken)
                    .put("refresh", it.refreshToken).put("expires", it.expiresAt)
            }
            JSONObject().put("provider", profile.provider.name).put("model", profile.model).put("key", profile.apiKey).put("codex", session)
        }
        write(profilesFile, JSONObject().put("selected", config.selected.orEmpty()).put("items", JSONArray(values)).toString())
        delete(configFile)
    }

    fun changeProfiles(operation: (EtaProfiles) -> EtaProfiles): EtaProfiles = synchronized(files) {
        operation(profiles()).also(::saveProfiles)
    }

    fun conversations(): List<EtaConversationSummary> {
        val content = read(conversationFile, 1024 * 1024) ?: return history(LEGACY).takeIf(List<EtaMessage>::isNotEmpty)
            ?.let { listOf(summary(LEGACY, it)) }.orEmpty()
        val rows = JSONArray(content)
        return (0 until rows.length().coerceAtMost(MAX_CONVERSATIONS)).mapNotNull { i ->
            val row = rows.getJSONObject(i)
            val id = row.getString("id")
            if (!validConversation(id)) null else EtaConversationSummary(id, row.getString("title"), row.getString("preview"))
        }.distinctBy { it.id }
    }

    fun history(id: String): List<EtaMessage> {
        val file = conversationHistory(id)
        val data = read(file, HISTORY_FILE_BYTES)?.let(::JSONArray) ?: return emptyList()
        return retainEtaTranscript(List(data.length().coerceAtMost(140)) { index ->
            val row = data.getJSONObject(index)
            val provider = runCatching { EtaProviderId.valueOf(row.optString("provider")) }.getOrNull()
            EtaMessage(row.getString("role"), row.getString("text"), row.optString("message").ifBlank { null }, provider)
        })
    }

    fun saveHistory(id: String, messages: List<EtaMessage>): List<EtaConversationSummary> = synchronized(files) {
        val file = conversationHistory(id)
        val existing = conversations().filter { it.id != id }
        val stored = retainEtaTranscript(messages)
        require(stored.isEmpty() || existing.size < MAX_CONVERSATIONS) { "Eta conversation limit reached" }
        val order = if (stored.isEmpty()) {
            delete(file)
            existing
        } else {
            val data = JSONArray()
            for (message in stored) {
                data.put(JSONObject().put("role", message.role).put("text", message.text)
                    .put("message", message.providerMessage).put("provider", message.providerOrigin?.name))
            }
            write(file, data.toString())
            listOf(summary(id, stored)) + existing
        }
        write(conversationFile, JSONArray(order.map {
            JSONObject().put("id", it.id).put("title", it.title).put("preview", it.preview)
        }).toString())
        order
    }

    private fun conversationHistory(id: String): AtomicFile {
        require(validConversation(id))
        return if (id == LEGACY) historyFile else AtomicFile(File(directory, "$id-$historyName"))
    }

    private fun validConversation(id: String) = id == LEGACY || UUID_PATTERN.matches(id)

    private fun summary(id: String, items: List<EtaMessage>) = EtaConversationSummary(id,
        items.firstOrNull { it.role == "user" }?.text.orEmpty().trim().etaTextPrefix(100),
        items.lastOrNull { it.role in setOf("assistant", "user") && it.text.isNotBlank() }?.text.orEmpty().trim().etaTextPrefix(140))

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
        val bytes = cipher.iv + cipher.doFinal(text.encodeToByteArray())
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
        const val LEGACY = "legacy"
        val UUID_PATTERN = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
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
