package dev.omalauncher.eta

import dev.omalauncher.upgrade.Versioned
import org.json.JSONObject

internal val EtaWorkshopModel.rateKey get() = when (this) {
    is EtaWorkshopModel.Api -> key
    is EtaWorkshopModel.Console -> "cli:${agent.bin}:${settings.model.orEmpty()}"
}

internal val EtaWorkshopModel.hasFixedModel get() = this !is EtaWorkshopModel.Console || !settings.model.isNullOrBlank()

private val routePrice = Regex("""[0-9]{1,8}([.,][0-9]{1,9})?""")
internal fun etaPrice(value: String) = value.takeIf(routePrice::matches)?.replace(',', '.')?.toBigDecimalOrNull()

internal fun EtaWorkshopModel.usableByTeam(profiles: List<EtaConfig>, arch: Boolean) = when (this) {
    is EtaWorkshopModel.Api -> profiles.any { it.conversationKey == key }
    is EtaWorkshopModel.Console -> arch && agent.supportsNoTools
}

internal fun EtaWorkshopModel.supportsWorkshopImages(profiles: List<EtaConfig>, arch: Boolean, routerImages: Set<String> = emptySet()) =
    usableByTeam(profiles, arch) && when (this) {
        is EtaWorkshopModel.Api -> profiles.any { it.conversationKey == key && when (it.provider) {
            EtaProviderId.OPENROUTER -> it.model in routerImages
            EtaProviderId.DEEPSEEK -> false
            else -> true
        } }
        is EtaWorkshopModel.Console -> imageInput ?: agent.acceptsImages
    }

internal data class EtaRoleRoutes(
    val choices: Map<EtaTeamRole, EtaWorkshopModel>,
    val rates: Map<String, String> = emptyMap(),
    val economy: Boolean = false,
) {
    fun assign(profiles: List<EtaConfig>, arch: Boolean): Map<EtaTeamRole, EtaWorkshopModel> {
        val available = choices.filterValues { it.usableByTeam(profiles, arch) }
        if (!economy) return available
        fun rate(target: EtaWorkshopModel) = if (target.hasFixedModel) rates[target.rateKey]?.let(::etaPrice) else null
        val candidate = available.values.mapNotNull { target -> rate(target)?.let { target to it } }
            .minByOrNull { it.second } ?: return available
        return available.mapValues { (role, current) ->
            val canChange = role == EtaTeamRole.Planning || role == EtaTeamRole.Testing
            if (canChange && rate(current)?.let { it > candidate.second } == true) candidate.first else current
        }
    }
}

internal fun etaRoutes(chat: EtaChatModel) = EtaRoutesStorage(
    EtaChatStore(chat.runtime.context.applicationContext, null).privateFiles("role-routes-v1"),
)

internal class EtaRoutesStorage(private val files: EtaPrivateFiles) {
    private fun read(key: String) = files.read(key, 32768)?.let {
        Versioned.read(it.decodeToString(throwOnInvalidSequence = true), 1) as JSONObject
    }

    private fun write(key: String, data: JSONObject?) {
        if (data == null) files.delete(key)
        else files.write(key, Versioned.write(1, data).encodeToByteArray().also { require(it.size <= 32768) })
    }

    fun team(owner: String): EtaRoleRoutes? = files.locked {
        val row = read("roles-" + etaPersonalDigest(owner)) ?: return@locked null
        val choices = EtaTeamRole.entries.associateWith { requireNotNull(decodeEtaWorkshopModel(row.getJSONObject(it.name))) }
        val rates = row.getJSONObject("rates")
        EtaRoleRoutes(choices, choices.values.mapNotNull { model ->
            (rates.opt(model.rateKey) as? String)?.takeIf(routePrice::matches)?.let { model.rateKey to it }
        }.toMap(), row.getBoolean("economy"))
    }

    fun saveTeam(owner: String, routes: EtaRoleRoutes?) = files.locked {
        write("roles-" + etaPersonalDigest(owner), routes?.let {
            val row = JSONObject().put("economy", it.economy)
            val rates = JSONObject()
            for (role in EtaTeamRole.entries) {
                val model = it.choices.getValue(role)
                row.put(role.name, model.encode())
                it.rates[model.rateKey]?.takeIf(String::isNotBlank)?.let { price ->
                    require(routePrice.matches(price))
                    rates.put(model.rateKey, price)
                }
            }
            row.put("rates", rates)
        })
    }

    fun vision(owner: String) = files.locked { decodeEtaWorkshopModel(read("image-" + etaPersonalDigest(owner))) }

    fun saveVision(owner: String, model: EtaWorkshopModel?) = files.locked {
        write("image-" + etaPersonalDigest(owner), model?.encode())
    }
}
