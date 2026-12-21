package dev.omalauncher.eta

import org.junit.Assert.*
import org.junit.Test

class EtaRoutesTest {
    private val first = EtaConfig("local-fixture-a", "one", EtaProviderId.OPENAI)
    private val second = EtaConfig("local-fixture-b", "two", EtaProviderId.OPENAI)
    private val a = EtaWorkshopModel.Api(first.conversationKey, "one")
    private val b = EtaWorkshopModel.Api(second.conversationKey, "two")
    private val cli = EtaWorkshopModel.Console(EtaConsoleAgent.Codex, EtaConsoleSettings(model = "test"), "console")
    private val profiles = listOf(first, second)
    private val roles = EtaTeamRole.entries.associateWith { if (it == EtaTeamRole.Development) b else a }

    @Test fun onlyReplacePlannerAndTesterWhenBothPricesAreKnownAndTheUserOptedIn() {
        val plan = EtaRoleRoutes(roles, mapOf(a.rateKey to "1,20", b.rateKey to "0.01"))
        assertEquals(roles, plan.assign(profiles, true))
        val enabled = plan.copy(economy = true)
        val selected = enabled.assign(profiles, true)
        assertEquals(b, selected[EtaTeamRole.Planning])
        assertEquals(b, selected[EtaTeamRole.Testing])
        assertEquals(a, selected[EtaTeamRole.Review])
        assertEquals(b, selected[EtaTeamRole.Development])
        for (price in listOf("", "NaN", "-1", "1.20", "2", "0e1", "Infinity")) {
            assertEquals(roles, enabled.copy(rates = enabled.rates + (b.rateKey to price)).assign(profiles, true))
        }
        assertEquals(roles, enabled.copy(rates = mapOf(b.rateKey to "0")).assign(profiles, true))
    }

    @Test fun aMissingCredentialOrConsoleNeverSwitchesToAnotherProfile() {
        val rolesWithCli = roles + (EtaTeamRole.Review to cli)
        val plan = EtaRoleRoutes(rolesWithCli, mapOf(a.rateKey to "1", b.rateKey to "0"), true)
        val unavailable = plan.assign(listOf(first, second.copy(apiKey = "other-user")), false)
        assertEquals(setOf(EtaTeamRole.Planning, EtaTeamRole.Testing), unavailable.keys)
        assertTrue(unavailable.values.all { it == a })
        assertEquals(cli, plan.assign(profiles, true)[EtaTeamRole.Review])
        assertNotEquals(a.rateKey, a.copy(key = "other-user").rateKey)
    }

    @Test fun routesArePrivateToTheOwnerAndImageChoiceDoesNotOverwriteTeamEdits() {
        val records = mutableMapOf<String, ByteArray>()
        val storage = EtaRoutesStorage(object : EtaPrivateFiles {
            override fun read(name: String, maxBytes: Int) = records[name]
            override fun write(name: String, bytes: ByteArray) { records[name] = bytes }
            override fun delete(name: String) { records.remove(name) }
            override fun names() = records.keys.toList()
            override fun <T> locked(action: () -> T) = synchronized(this, action)
        })
        val plan = EtaRoleRoutes(roles + (EtaTeamRole.Testing to cli), mapOf(b.rateKey to "0.2"), true)
        storage.saveTeam("me", plan)
        storage.saveVision("me", a)
        assertEquals(plan, storage.team("me"))
        assertNull(storage.team("other"))
        assertNull(storage.vision("other"))
        storage.saveTeam("me", null)
        assertNull(storage.team("me"))
        assertEquals(a, storage.vision("me"))
        storage.saveVision("me", null)
        assertTrue(records.isEmpty())
    }

    @Test fun defaultCliModelCannotSupplyOrInheritARate() {
        val changing = cli.copy(settings = EtaConsoleSettings(model = null))
        assertFalse(changing.hasFixedModel)
        assertTrue(cli.hasFixedModel)
        val choices = roles + (EtaTeamRole.Review to changing)
        val rates = mapOf(a.rateKey to "1", changing.rateKey to "0")
        assertEquals(choices, EtaRoleRoutes(choices, rates, true).assign(profiles, true))
        val inverse = roles + (EtaTeamRole.Planning to changing)
        assertEquals(inverse, EtaRoleRoutes(inverse, rates + (changing.rateKey to "5"), true).assign(profiles, true))
    }

    @Test fun checkImageSupportInTheProviderCatalogueBeforeOfferingARouterFavorite() {
        val router = first.copy(provider = EtaProviderId.OPENROUTER)
        val model = a.copy(key = router.conversationKey)
        assertFalse(model.supportsWorkshopImages(listOf(router), true))
        assertFalse(model.supportsWorkshopImages(listOf(router), true, setOf("another")))
        assertTrue(model.supportsWorkshopImages(listOf(router), true, setOf(router.model)))
    }

    @Test fun doNotRecommendUnsupportedModelsForOwlImages() {
        assertFalse(cli.copy(imageInput = false).supportsWorkshopImages(profiles, true))
        assertFalse(cli.supportsWorkshopImages(profiles, false))
        val deep = first.copy(provider = EtaProviderId.DEEPSEEK)
        assertFalse(a.copy(key = deep.conversationKey).supportsWorkshopImages(listOf(deep), true))
        assertTrue(a.supportsWorkshopImages(profiles, false))
        assertFalse(a.supportsWorkshopImages(listOf(second), false))
    }
}
