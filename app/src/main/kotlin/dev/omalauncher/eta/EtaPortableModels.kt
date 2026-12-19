package dev.omalauncher.eta

import org.json.JSONArray
import org.json.JSONObject

internal data class EtaSavedModel(
    val provider: EtaProviderId,
    val model: String,
    val url: String?,
    val binding: String,
    val effort: EtaReasoningEffort?,
) {
    fun json() = JSONObject().put("provider", provider.name).put("model", model)
        .put("url", url).put("binding", binding).put("effort", effort?.wire)

    fun sameEndpoint(config: EtaConfig) = provider == config.provider && url == config.baseUrl

    companion object {
        fun from(config: EtaConfig) = EtaSavedModel(config.provider, config.model, config.baseUrl, config.conversationKey, config.effectiveReasoning)

        fun read(row: JSONObject): EtaSavedModel {
            val provider = EtaProviderId.valueOf(row.getString("provider"))
            val url = row.opt("url") as? String
            val binding = row.getString("binding")
            val model = row.getString("model")
            require(binding.etaRecipient() != null && binding.startsWith("${provider.name}#"))
            require(validModelId(model))
            if (provider == EtaProviderId.CUSTOM) require(url != null && etaNormalizeBaseUrl(url) == url)
            else require(url == null)
            return EtaSavedModel(provider, model, url, binding, EtaReasoningEffort.fromWire(row.opt("effort") as? String))
        }
    }
}

internal fun EtaProfiles.portableModels(includeKeys: Boolean): ByteArray {
    val items = JSONArray()
    for (profile in profiles) {
        val row = EtaSavedModel.from(profile).json()
        if (includeKeys && profile.provider != EtaProviderId.CODEX && profile.apiKey.isNotEmpty()) row.put("key", profile.apiKey)
        items.put(row)
    }
    for (option in pending) items.put(option.json())
    return JSONObject().put("items", items).put("active", active?.conversationKey).toString().toByteArray()
}

internal fun EtaProfiles.restoreModels(data: ByteArray, includeKeys: Boolean): EtaProfiles {
    val root = JSONObject(data.decodeToString(throwOnInvalidSequence = true))
    val rows = root.getJSONArray("items")
    require(rows.length() <= MAX_PROFILES * 2)
    val options = pending.toMutableList()
    val result = profiles.toMutableList()
    for (i in 0 until rows.length()) {
        val row = rows.getJSONObject(i)
        val option = EtaSavedModel.read(row)
        val key = row.opt("key") as? String
        require(key == null || includeKeys && key.isNotEmpty() && option.provider != EtaProviderId.CODEX)
        val known = result.firstOrNull(option::sameEndpoint)
        if (option.provider != EtaProviderId.CODEX && (key != null || option.provider == EtaProviderId.CUSTOM)) {
            val added = requireNotNull(EtaProfiles(null, emptyList()).withConfiguredModel(option.provider, option.model, key.orEmpty(), null, option.url))
            val profile = requireNotNull(added.active)
            if (key != null) require(profile.conversationKey == option.binding)
            if (known == null && profile.conversationKey == option.binding) result.add(profile)
        }
        options.add(option)
    }
    val merged = copy(profiles = result).relink(options)
    val active = merged.profiles.firstOrNull { it.conversationKey == root.optString("active") }
    return if (profiles.isEmpty()) merged.copy(selected = active?.profileKey ?: merged.profiles.firstOrNull()?.profileKey) else merged
}

internal fun EtaProfiles.relink(options: List<EtaSavedModel>): EtaProfiles {
    if (options.isEmpty()) return this
    val result = profiles.toMutableList()
    val waiting = mutableListOf<EtaSavedModel>()
    for (option in options.distinctBy { it.binding }) {
        val current = result.firstOrNull(option::sameEndpoint)
        if (current == null || current.conversationKey.etaRecipient() != option.binding.etaRecipient()) {
            waiting.add(option)
            continue
        }
        val index = result.indexOfFirst { it.conversationKey == option.binding }
        if (index >= 0) {
            val config = result[index]
            if (config.effectiveReasoning == null && option.effort in config.availableReasoning) {
                result[index] = config.copy(reasoningEffort = option.effort)
            }
        } else {
            val profile = requireNotNull(EtaProfiles(current.profileKey, listOf(current))
                .withConfiguredModel(option.provider, option.model, "", current.codex, option.url)?.active)
            require(profile.conversationKey == option.binding)
            result.add(profile)
        }
    }
    require(result.size <= MAX_PROFILES && waiting.size <= MAX_PROFILES)
    return copy(profiles = result, pending = waiting)
}
