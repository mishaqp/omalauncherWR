package dev.omalauncher.eta

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import dev.omalauncher.eta.vendor.etaDigestTurn
import dev.omalauncher.eta.vendor.forProviderWindow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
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

internal const val ETA_PROMPT_LIMIT = 32_000
internal const val ETA_PROMPT_UTF16_LIMIT = 2 * ETA_PROMPT_LIMIT
internal const val ETA_WIRE_PROMPT_LIMIT = 128 * 1024
internal const val ETA_REPLY_LIMIT = 16_000
internal const val ETA_CLI_REPLY_LIMIT = 256 * 1024
internal const val ETA_MODEL_ID_LIMIT = 180
internal const val ETA_KEY_LIMIT = 512
private const val TRANSCRIPT_CHARACTERS = 160 * 1024
internal const val MAX_PROFILES = 128
private const val PROFILES_FILE_LIMIT = 1024 * 1024
private const val IV_BYTES = 12
private const val GCM_TAG_BITS = 128
private const val ENCRYPTION_OVERHEAD = IV_BYTES + GCM_TAG_BITS / 8

internal data class EtaProfiles(val selected: String?, val profiles: List<EtaConfig>, val pending: List<EtaSavedModel> = emptyList()) {
    val active: EtaConfig? get() = profiles.firstOrNull { it.profileKey == selected }
    val distinctCredentials by lazy { profiles.distinctBy { Triple(it.apiKey, it.codex?.accessToken, it.codex?.refreshToken) } }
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

internal fun validModelId(model: String) = model.length in 1..ETA_MODEL_ID_LIMIT &&
    model.none { it.isWhitespace() || it.isISOControl() } && Charsets.UTF_8.newEncoder().canEncode(model)

private fun validCustomProfile(url: String, model: String, key: String) = validModelId(model) &&
    key.length <= ETA_KEY_LIMIT && key.all { it.code in 33..126 } &&
    (key.isEmpty() || key !in model && key !in url)

internal fun EtaProfiles.withConfiguredModel(
    provider: EtaProviderId,
    model: String,
    newKey: String,
    editingSession: EtaCodexSession?,
    baseUrl: String? = null,
): EtaProfiles? {
    val url = if (provider == EtaProviderId.CUSTOM) etaNormalizeBaseUrl(baseUrl.orEmpty()) ?: return null else null
    fun sameEndpoint(profile: EtaConfig) = profile.provider == provider && profile.baseUrl == url
    val existing = profiles.firstOrNull(::sameEndpoint)
    val session = if (provider == EtaProviderId.CODEX) {
        val current = existing?.codex ?: return null
        if (editingSession?.accountId != current.accountId || editingSession.subject != current.subject) return null
        current
    } else null
    val key = if (session != null) "" else newKey.ifEmpty { existing?.apiKey.orEmpty() }
    if (url != null) {
        if (!validCustomProfile(url, model, key)) return null
        if (distinctCredentials.any { it.hasSecretIn(url) || it.hasSecretIn(model) }) return null
        if (key.isNotEmpty() && profiles.any { sameEndpoint(it) && key in it.model }) return null
    } else {
        if (!validModelId(model)) return null
        if (session == null && (key.length !in 12..ETA_KEY_LIMIT || key.any { it.isWhitespace() || it.isISOControl() })) return null
    }
    val known = profiles.firstOrNull { sameEndpoint(it) && it.model == model }
    val profile = EtaConfig(key, model, provider, session, codexSummaries = session != null && known?.codexSummaries == true,
        codexReasoning = known?.codexReasoning?.takeIf { session != null },
        reasoningEffort = known?.effectiveReasoning, displayName = known?.displayName, baseUrl = url)
    val others = profiles.filter { it.profileKey != profile.profileKey }.map {
        if (sameEndpoint(it) && session == null) it.copy(apiKey = key) else it
    }
    return EtaProfiles(profile.profileKey, listOf(profile) + others)
}

internal object EtaProfilesCodec {
    fun decode(text: String): EtaProfiles {
        val data = JSONObject(text)
        val rows = data.getJSONArray("items")
        val values = (0 until rows.length().coerceAtMost(MAX_PROFILES)).mapNotNull { i ->
            val row = rows.getJSONObject(i)
            val provider = runCatching { EtaProviderId.valueOf(row.getString("provider")) }.getOrNull() ?: return@mapNotNull null
            if (provider == EtaProviderId.CUSTOM) {
                val model = row.opt("model") as? String ?: return@mapNotNull null
                val key = row.opt("key") as? String ?: return@mapNotNull null
                val url = (row.opt("base_url") as? String)?.let(::etaNormalizeBaseUrl) ?: return@mapNotNull null
                if (!validCustomProfile(url, model, key)) return@mapNotNull null
                return@mapNotNull EtaConfig(key, model, provider, baseUrl = url)
            }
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
        val selected = data.optString("selected").ifBlank { null }
        val migrated = if (selected?.startsWith("CODEX:") == true) {
            values.singleOrNull { it.provider == EtaProviderId.CODEX && it.model == selected.removePrefix("CODEX:") }?.profileKey
        } else selected
        val pending = data.optJSONArray("pending")?.let { items ->
            require(items.length() <= MAX_PROFILES)
            List(items.length()) { EtaSavedModel.read(items.getJSONObject(it)) }
        }.orEmpty()
        return EtaProfiles(migrated, values, pending)
    }

    fun encode(config: EtaProfiles): String {
        require(config.profiles.size <= MAX_PROFILES) { "Eta profile limit reached" }
        val values = config.profiles.map { profile ->
            if (profile.provider == EtaProviderId.CUSTOM) {
                val url = requireNotNull(profile.baseUrl)
                require(etaNormalizeBaseUrl(url) == url && validCustomProfile(url, profile.model, profile.apiKey))
            } else require(profile.baseUrl == null)
            val session = profile.codex?.let {
                JSONObject().put("account", it.accountId).put("subject", it.subject).put("access", it.accessToken)
                    .put("refresh", it.refreshToken).put("expires", it.expiresAt)
            }
            JSONObject().put("provider", profile.provider.name).put("model", profile.model).put("key", profile.apiKey)
                .put("base_url", profile.baseUrl)
                .put("codex", session).put("codex_summaries", profile.codexSummaries)
                .put("codex_reasoning_levels", profile.availableReasoning.takeIf { it.isNotEmpty() }?.let { levels -> JSONArray(levels.map { it.wire }) })
                .put("reasoning_effort", profile.effectiveReasoning?.wire).put("display_name", profile.displayName)
        }
        val text = JSONObject().put("selected", config.selected.orEmpty()).put("items", JSONArray(values))
            .apply { if (config.pending.isNotEmpty()) put("pending", JSONArray(config.pending.map { it.json() })) }.toString()
        val limit = PROFILES_FILE_LIMIT - ENCRYPTION_OVERHEAD
        require(text.length <= limit && text.encodeToByteArray().size <= limit) { "Eta profiles exceed the storage limit" }
        return text
    }
}

internal data class EtaConversationSummary(
    val id: String,
    val title: String,
    val preview: String,
    val pinned: Boolean = false,
    val renamed: Boolean = false,
    val updatedAt: Long = 0,
)

private fun EtaMessage.wideReplyLength(): Int =
    if (role == "assistant" && providerOrigin == null && text.length > ETA_REPLY_LIMIT) minOf(text.length, ETA_CLI_REPLY_LIMIT) else 0

private fun EtaMessage.transcriptLength(): Long = text.length.toLong() + (providerMessage?.length ?: 0) +
    journal.sumOf { it.name.length + (it.text?.length ?: 0) } + (turnPlan?.steps?.sumOf { it.text.length } ?: 0) +
    (quote?.excerpt?.length ?: 0)

private fun trimEtaLargeTurn(turn: List<EtaMessage>, limit: Long): List<EtaMessage> {
    val prompt = turn.first().copy(text = turn.first().text.etaPromptPrefix(), providerMessage = null)
    val result = ArrayDeque<EtaMessage>()
    var length = prompt.transcriptLength()
    for (index in turn.lastIndex downTo 1) {
        val message = turn[index]
        val visible = etaDisplayMessage(message) ?: continue
        val next = visible.copy(text = visible.text.etaTextPrefix(maxOf(ETA_REPLY_LIMIT, message.wideReplyLength())),
            providerOrigin = message.providerOrigin)
        val count = next.transcriptLength()
        if (length + count > limit) continue
        result.addFirst(next)
        length += count
        if (result.size >= 7) break
    }
    return listOf(prompt) + result
}

internal fun retainEtaTranscript(messages: List<EtaMessage>): List<EtaMessage> {
    val result = ArrayDeque<EtaMessage>()
    val wideReply = messages.asReversed().firstNotNullOfOrNull { it.wideReplyLength().takeIf { length -> length != 0 } } ?: 0
    val limit = TRANSCRIPT_CHARACTERS.toLong() + wideReply
    var length = 0L
    val starts = messages.indices.filter { messages[it].role == "user" }
    for (group in starts.indices.reversed()) {
        val turn = messages.subList(starts[group], starts.getOrElse(group + 1) { messages.size }).map { message ->
            if (message.role == "activity") EtaMessage("activity", "", journal = boundEtaRunJournal(message.journal)) else message
        }
        val rows = if (turn.sumOf(EtaMessage::transcriptLength) > 128 * 1024) turn.map { it.forProviderWindow() } else turn
        val toolBatch = rows.size <= ETA_MAX_CALLS + 2 && rows.getOrNull(1)?.role == "assistant" &&
            rows.lastOrNull()?.providerMessage != null && rows.lastOrNull()?.role == "tool"
        val size = rows.sumOf(EtaMessage::transcriptLength)
        val digest = if (size > 128 * 1024 || rows.size > ETA_MAX_CALLS + 2) etaDigestTurn(rows) else null
        val safeTurn = digest ?: if ((rows.size <= 100 || toolBatch) && size <= limit) rows else trimEtaLargeTurn(rows, limit)
        val added = safeTurn.sumOf(EtaMessage::transcriptLength)
        if (result.size + safeTurn.size > 140 || length + added > limit) break
        safeTurn.asReversed().forEach(result::addFirst)
        length += added
    }
    return result.toList()
}

private fun etaDisplayMessage(message: EtaMessage): EtaMessage? = when (message.role) {
    "user" -> message.takeIf { it.text.isNotBlank() || it.attachmentNames.isNotEmpty() }?.let {
        EtaMessage(it.role, it.text, attachmentNames = it.attachmentNames, imageAttachmentNames = it.imageAttachmentNames,
            recoveryContinuation = it.recoveryContinuation, liveClarification = it.liveClarification,
            imageSetId = it.imageSetId, requestId = it.requestId,
            planRevision = it.planRevision && it.liveClarification,
            turnPlan = it.turnPlan, quote = it.quote, artifactTurnId = it.artifactTurnId)
    }
    "assistant" -> message.text.takeIf(String::isNotBlank)?.let { EtaMessage("assistant", it) }
    "activity" -> boundEtaRunJournal(message.journal).takeIf(List<EtaToolCard>::isNotEmpty)?.let { EtaMessage("activity", "", journal = it) }
    else -> null
}

internal fun etaDisplayHistory(messages: List<EtaMessage>): List<EtaMessage> = messages.mapNotNull(::etaDisplayMessage)

internal fun redactEtaKey(text: String, key: String): String =
    if (key.isEmpty()) text else text.replace(key, "[redacted]")

private val etaPrivateNamespace = Regex("[a-z][a-z0-9-]{0,40}")
private val etaPrivateFilename = Regex("[a-zA-Z0-9][a-zA-Z0-9._-]{0,120}")

internal fun etaDirectory(context: Context) = File(context.noBackupFilesDir, "eta-chat-v1")

internal class EtaChatStore(private val directory: File, private val target: String?) {
    constructor(context: Context, target: String?) : this(etaDirectory(context), target)

    private val configFile = AtomicFile(File(directory, "config.bin"))
    private val profilesFile = AtomicFile(File(directory, "profiles.bin"))
    private val historyName = etaHistoryName(target)
    private val draftDirectory = File(directory, "drafts-v1")
    private val drafts = EtaDraftStorage(
        historyName, files,
        { name, limit -> readBytes(AtomicFile(File(draftDirectory, name)), limit) },
        { name, contents -> writeBytes(AtomicFile(File(draftDirectory, name)), contents) },
        { name -> delete(AtomicFile(File(draftDirectory, name))) },
        { draftDirectory.list()?.toList().orEmpty() },
    )
    val archive = conversationArchive(historyName)

    fun conversationArchive(history: String, destination: EtaChatStore = this) = EtaConversationArchive(
        history.also { require(etaHistoryNameValid(it)) },
        { name, limit -> read(AtomicFile(File(directory, name)), limit) },
        { name, text -> destination.write(AtomicFile(File(destination.directory, name)), text) },
        { name -> delete(AtomicFile(File(directory, name))) },
    )

    fun draft(id: String): EtaDraft? = drafts.load(id)

    fun saveDraft(id: String, value: EtaDraft?) = drafts.save(id, value)

    fun datedConversations() = archive.datedConversations { name -> File(directory, name).lastModified() }

    fun draftConversations(): List<EtaConversationSummary> = drafts.conversations()

    fun privateFiles(namespace: String, perTarget: Boolean = false): EtaPrivateFiles {
        require(namespace.matches(etaPrivateNamespace))
        val folder = File(directory, namespace)
        val prefix = if (perTarget) "$historyName-" else ""
        return object : EtaPrivateFiles {
            private fun file(name: String, read: Boolean = false): AtomicFile {
                require(name.matches(etaPrivateFilename) ||
                    (read && namespace == "archive-cursors-v1" && prefix.isEmpty() && name.endsWith(".bin") &&
                        etaHistoryNameValid(name.substringBefore("-document-")) &&
                        etaConversationIdValid(name.substringAfter("-document-", "").removeSuffix(".bin"))))
                return AtomicFile(File(folder, prefix + name))
            }

            override fun read(name: String, maxBytes: Int): ByteArray? {
                require(maxBytes in 0..Int.MAX_VALUE - ENCRYPTION_OVERHEAD)
                return readBytes(file(name, read = true), maxBytes + ENCRYPTION_OVERHEAD)
            }

            override fun write(name: String, bytes: ByteArray) = writeBytes(file(name), bytes)

            override fun delete(name: String) = delete(file(name))

            override fun names(): List<String> = folder.list()?.mapNotNull { name ->
                name.takeIf { it.startsWith(prefix) }?.removePrefix(prefix)?.removeSuffix(".new")?.removeSuffix(".bak")
            }?.distinct().orEmpty()

            override fun <T> locked(action: () -> T): T = synchronized(files, action)
        }
    }

    suspend fun searchHistory(query: String, knownTargets: Collection<String>): List<EtaHistoryHit> {
        val needle = etaHistoryQuery(query)
        if (needle.isEmpty()) return emptyList()
        return withContext(Dispatchers.IO) {
            val searchContext = currentCoroutineContext()
            val scopes = etaHistoryScopes(directory.list().orEmpty().asIterable(), knownTargets + listOfNotNull(target), historyName)
            if (scopes.isEmpty()) return@withContext emptyList()
            val searchKey = key(createIfMissing = false)
            searchEtaHistory(needle, scopes, { scope -> searchArchive(scope.historyName) { searchKey } }, searchContext::ensureActive)
        }
    }

    suspend fun historicalSearchMessages(hit: EtaHistoryHit): EtaHistoricalSearchTranscript? = withContext(Dispatchers.IO) {
        if (!hit.historicalOnly || !etaHistoryNameValid(hit.scopeName)) return@withContext null
        val searchKey = etaTryReadHistory { key(createIfMissing = false) } ?: return@withContext null
        val row = etaTryReadHistory { searchArchive(hit.scopeName) { searchKey }.searchConversation(hit.conversationId) }
            ?: return@withContext null
        val index = etaHistoryMessageIndex(hit, row.messages) ?: return@withContext null
        EtaHistoricalSearchTranscript(row.messages, index)
    }

    private fun searchArchive(name: String, key: () -> SecretKey): EtaConversationArchive {
        require(etaHistoryNameValid(name))
        return EtaConversationArchive(name, { file, limit -> readSearchArchiveFile(file, limit, key) },
            { _, _ -> error("Search archive is read-only") }, { error("Search archive is read-only") })
    }

    private fun readSearchArchiveFile(name: String, limit: Int, key: () -> SecretKey): String? = synchronized(files) {
        val backup = File(directory, "$name.bak")
        val file = backup.takeIf(File::exists) ?: File(directory, name)
        val bytes = try {
            file.inputStream().use { input ->
                if (input.channel.size() !in ENCRYPTION_OVERHEAD.toLong()..limit.toLong()) throw IOException("Invalid Eta data length")
                input.readBytes()
            }
        } catch (_: FileNotFoundException) {
            return@synchronized null
        }
        decrypt(name, bytes, key()).decodeToString(throwOnInvalidSequence = true)
    }

    private fun legacyConfig(): EtaConfig? = read(configFile, 8192)?.let { text ->
        val data = JSONObject(text)
        EtaConfig(apiKey = data.getString("key"), model = data.getString("model"))
    }

    fun profiles(): EtaProfiles {
        val text = read(profilesFile, PROFILES_FILE_LIMIT)
            ?: return legacyConfig().let { config -> EtaProfiles(config?.profileKey, listOfNotNull(config)) }
        return EtaProfilesCodec.decode(text)
    }

    fun saveProfiles(config: EtaProfiles) {
        write(profilesFile, EtaProfilesCodec.encode(config))
        delete(configFile)
    }

    fun changeProfiles(operation: (EtaProfiles) -> EtaProfiles): EtaProfiles = synchronized(files) {
        val previous = profiles()
        operation(previous).relink(previous.pending).also(::saveProfiles)
    }

    private fun read(file: AtomicFile, limit: Int): String? = readBytes(file, limit)?.decodeToString(throwOnInvalidSequence = true)

    private fun readBytes(file: AtomicFile, limit: Int): ByteArray? = synchronized(files) {
        val bytes = try {
            file.openRead().use { input ->
                if (input.channel.size() !in ENCRYPTION_OVERHEAD.toLong()..limit.toLong()) throw IOException("Invalid Eta data length")
                input.readBytes()
            }
        } catch (_: FileNotFoundException) {
            if (file.baseFile.exists()) throw IOException("Eta data could not be opened")
            return@synchronized null
        }
        decrypt(file.baseFile.name, bytes, key())
    }

    private fun decrypt(name: String, bytes: ByteArray, key: SecretKey): ByteArray {
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, bytes, 0, IV_BYTES))
        cipher.updateAAD(name.toByteArray())
        return cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES)
    }

    private fun write(file: AtomicFile, text: String) = writeBytes(file, text.encodeToByteArray())

    private fun writeBytes(file: AtomicFile, contents: ByteArray) = synchronized(files) {
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(file.baseFile.name.toByteArray())
        val encrypted = cipher.doFinal(contents)
        val output = file.startWrite()
        try {
            output.write(cipher.iv)
            output.write(encrypted)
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
        val files = Any()

        fun key(createIfMissing: Boolean = true): SecretKey {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
            if (!createIfMissing) throw IOException("Missing Eta archive key")
            val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(spec) }.generateKey()
        }
    }
}
