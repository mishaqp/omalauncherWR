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
private const val TRANSCRIPT_CHARACTERS = 160 * 1024
private const val MAX_PROFILES = 128

internal data class EtaProfiles(val selected: String?, val profiles: List<EtaConfig>) {
    val active: EtaConfig? get() = profiles.firstOrNull { it.profileKey == selected }
}

internal fun EtaProfiles.withCodexCatalog(session: EtaCodexSession, models: List<EtaCodexModel>, preferCodex: Boolean): EtaProfiles {
    val sameAccount = profiles.filter {
        it.provider == EtaProviderId.CODEX && it.codex?.accountId == session.accountId && it.codex.subject == session.subject
    }.map { it.copy(codex = session) }
    val saved = sameAccount.associateBy(EtaConfig::model)
    val known = models.associateBy(EtaCodexModel::slug)
    fun profile(model: EtaCodexModel): EtaConfig = EtaConfig("", model.slug, EtaProviderId.CODEX, session,
        codexSummaries = model.supportsSummaries, codexReasoning = model.reasoning, displayName = model.name,
        reasoningEffort = saved[model.slug]?.reasoningEffort?.takeIf { it in model.reasoning?.levels.orEmpty() })
    val options = (models.take(12).map(::profile) + sameAccount.map { old ->
        known[old.model]?.let(::profile) ?: if (models.isEmpty()) old else
            old.copy(codexSummaries = false, codexReasoning = null, reasoningEffort = null)
    }).distinctBy(EtaConfig::profileKey).ifEmpty { listOf(EtaConfig("", "gpt-5.3-codex", EtaProviderId.CODEX, session)) }
    val all = options + profiles.filter { it.provider != EtaProviderId.CODEX }
    val candidates = if (preferCodex) options else all
    return EtaProfiles(selected?.takeIf { selection -> candidates.any { it.profileKey == selection } } ?: options.first().profileKey, all)
}

internal fun EtaProfiles.withConfiguredModel(
    provider: EtaProviderId,
    model: String,
    newKey: String,
    editingSession: EtaCodexSession?,
): EtaProfiles? {
    if (model.length !in 1..ETA_MODEL_ID_LIMIT || model.any { it.isWhitespace() || it.isISOControl() }) return null
    val existing = profiles.firstOrNull { it.provider == provider }
    val session = if (provider == EtaProviderId.CODEX) {
        val current = existing?.codex ?: return null
        if (editingSession?.accountId != current.accountId || editingSession.subject != current.subject) return null
        current
    } else null
    val key = if (session != null) "" else newKey.ifEmpty { existing?.apiKey.orEmpty() }
    if (session == null && (key.length !in 12..ETA_KEY_LIMIT || key.any { it.isWhitespace() || it.isISOControl() })) return null
    val known = profiles.firstOrNull { it.provider == provider && it.model == model }
    val profile = EtaConfig(key, model, provider, session, codexSummaries = session != null && known?.codexSummaries == true,
        codexReasoning = known?.codexReasoning?.takeIf { session != null },
        reasoningEffort = known?.effectiveReasoning, displayName = known?.displayName)
    val others = profiles.filter { it.profileKey != profile.profileKey }.map {
        if (it.provider == provider && session == null) it.copy(apiKey = key) else it
    }
    return EtaProfiles(profile.profileKey, listOf(profile) + others)
}

internal data class EtaConversationSummary(val id: String, val title: String, val preview: String, val pinned: Boolean = false)

internal fun retainEtaTranscript(messages: List<EtaMessage>): List<EtaMessage> {
    val result = ArrayDeque<EtaMessage>()
    var length = 0
    val starts = messages.indices.filter { messages[it].role == "user" }
    for (group in starts.indices.reversed()) {
        val turn = messages.subList(starts[group], starts.getOrElse(group + 1) { messages.size })
        val count = turn.sumOf { it.text.length + (it.providerMessage?.length ?: 0) }
        val eligible = turn.size <= 100 && count <= TRANSCRIPT_CHARACTERS
        val safeTurn = if (eligible) turn else turn.filter { it.role == "assistant" && it.text.isNotBlank() ||
            it.role == "user" && (it.text.isNotBlank() || it.attachmentNames.isNotEmpty()) }
            .map { it.copy(text = it.text.etaTextPrefix(ETA_REPLY_LIMIT), providerMessage = null) }.take(8)
        val added = safeTurn.sumOf { it.text.length + (it.providerMessage?.length ?: 0) }
        if (result.size + safeTurn.size > 140 || length + added > TRANSCRIPT_CHARACTERS) break
        safeTurn.asReversed().forEach(result::addFirst)
        length += added
    }
    return result.toList()
}

internal fun etaDisplayHistory(messages: List<EtaMessage>): List<EtaMessage> =
    messages.filter { (it.role == "assistant" && it.text.isNotBlank()) ||
        (it.role == "user" && (it.text.isNotBlank() || it.attachmentNames.isNotEmpty())) }
        .map {
            if (it.role == "user") EtaMessage(it.role, it.text, attachmentNames = it.attachmentNames,
                imageAttachmentNames = it.imageAttachmentNames, imageSetId = it.imageSetId)
            else EtaMessage(it.role, it.text)
        }

internal fun redactEtaKey(text: String, key: String): String =
    if (key.isEmpty()) text else text.replace(key, "[redacted]")

internal class EtaChatStore(context: Context, target: String?) {
    private val directory = File(context.noBackupFilesDir, "eta-chat-v1")
    private val configFile = AtomicFile(File(directory, "config.bin"))
    private val profilesFile = AtomicFile(File(directory, "profiles.bin"))
    private val historyName = target?.let { "history-${sha256Hex(it.toByteArray())}.bin" } ?: "history.bin"
    val archive = EtaConversationArchive(
        historyName,
        { name, limit -> read(AtomicFile(File(directory, name)), limit) },
        { name, text -> write(AtomicFile(File(directory, name)), text) },
        { name -> delete(AtomicFile(File(directory, name))) },
    )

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
            val model = row.getString("model")
            val levels = row.optJSONArray("codex_reasoning_levels")?.let { values ->
                (0 until minOf(values.length(), EtaReasoningEffort.entries.size)).mapNotNull { index ->
                    EtaReasoningEffort.fromWire(values.opt(index) as? String)
                }.distinct()
            }.orEmpty().takeIf { codex != null && it.isNotEmpty() }
            EtaConfig(row.getString("key"), model, provider, codex,
                codexSummaries = codex != null && row.optBoolean("codex_summaries"),
                codexReasoning = levels?.let { EtaReasoningOptions(model, it) },
                reasoningEffort = EtaReasoningEffort.fromWire(row.opt("reasoning_effort") as? String)?.takeIf { it in levels.orEmpty() },
                displayName = (row.opt("display_name") as? String)?.take(200))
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
            JSONObject().put("provider", profile.provider.name).put("model", profile.model).put("key", profile.apiKey)
                .put("codex", session).put("codex_summaries", profile.codexSummaries)
                .put("codex_reasoning_levels", profile.availableReasoning.takeIf { it.isNotEmpty() }?.let { levels -> JSONArray(levels.map { it.wire }) })
                .put("reasoning_effort", profile.effectiveReasoning?.wire).put("display_name", profile.displayName)
        }
        write(profilesFile, JSONObject().put("selected", config.selected.orEmpty()).put("items", JSONArray(values)).toString())
        delete(configFile)
    }

    fun changeProfiles(operation: (EtaProfiles) -> EtaProfiles): EtaProfiles = synchronized(files) {
        operation(profiles()).also(::saveProfiles)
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
