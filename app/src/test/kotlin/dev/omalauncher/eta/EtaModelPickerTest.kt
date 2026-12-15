package dev.omalauncher.eta

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaModelPickerTest {
    private val codex = EtaConsoleFavorite(EtaConsoleAgent.Codex, EtaConsoleSettings("gpt-example", "high"))
    private val qwen = EtaConsoleFavorite(EtaConsoleAgent.Qwen, EtaConsoleSettings("qwen-coder"))
    private val api = EtaConfig("", "gpt-example", EtaProviderId.OPENAI)
    private val labels = listOf(EtaConsoleAgent.Codex to "Кодекс", EtaConsoleAgent.Qwen to "Квен")

    private fun search(query: String, filter: EtaModelFilter) = etaModelMatches(
        query, filter, null, listOf(api), labels, "Консольные агенты", listOf(codex, qwen),
    )

    @Test fun apiFilterExcludesConsoleAgentsAndTheirFavorites() {
        val result = search("gpt", EtaModelFilter.Api)
        assertTrue(result.favorites.isEmpty())
        assertTrue(result.agents.isEmpty())
        assertEquals(listOf(api), result.profiles[EtaProviderId.OPENAI])
    }

    @Test fun searchCombinesProviderAndModelWordsRegardlessOfCaseOrOrder() {
        val result = search("  EXAMPLE   openai  ", EtaModelFilter.All)
        assertEquals(listOf(api), result.profiles[EtaProviderId.OPENAI])
        assertTrue(result.favorites.isEmpty())
        assertTrue(search("example openai", EtaModelFilter.Arch).isEmpty)
        assertEquals(listOf(codex), search("кодекс GPT", EtaModelFilter.Arch).favorites)
        assertTrue(search("квен GPT", EtaModelFilter.Arch).isEmpty)
    }

    @Test fun apiAndConsoleListsReuseUnfilteredRowsAndFindNamesAcrossSeparators() {
        val ids = listOf("team/gpt-5.3-mini", "team/gpt-5.3", "other/mini")
        val models = listOf(EtaConsoleModelOptions("provider:mini", "Example Fast"), EtaConsoleModelOptions("basic", "Mini"))
        assertSame(ids, etaFilteredApiModels(ids, "   "))
        assertSame(models, etaFilteredConsoleModels(models, ""))
        assertEquals(listOf(ids.first()), etaFilteredApiModels(ids, " MINI  gpt  5.3 "))
        assertEquals(listOf(models.first()), etaFilteredConsoleModels(models, "provider fast"))
        assertTrue(etaFilteredConsoleModels(models, "basic fast").isEmpty())
    }

    @Test fun modelSearchNeverMatchesTheKeyOrThePrivatePathOfASavedServer() {
        val profile = EtaConfig("secret-token-34", "gpt-mini", EtaProviderId.CUSTOM, baseUrl = "https://models.example/team-private")
        fun lookup(text: String) = etaModelMatches(text, EtaModelFilter.Api, null, listOf(profile), labels, "", emptyList())
        assertEquals(listOf(profile), lookup("example mini").profiles[EtaProviderId.CUSTOM])
        assertTrue(lookup("secret-token").isEmpty)
        assertTrue(lookup("team-private").isEmpty)
    }

    @Test fun localModelSearchFindsTheFavoriteEvenWithoutAnAgentName() {
        val result = search("  GPT-ex  ", EtaModelFilter.Arch)
        assertEquals(listOf(codex), result.favorites)
        assertTrue(result.profiles.isEmpty())
        assertTrue(result.agents.isEmpty())
        assertFalse(result.isEmpty)
    }

    @Test fun localizedAgentSearchKeepsOnlyMatchingFavoritesAndHandlesNoResults() {
        assertEquals(listOf(qwen), search("квен", EtaModelFilter.All).favorites)
        assertEquals(listOf(codex, qwen), search("", EtaModelFilter.All).favorites)
        assertTrue(search("missing", EtaModelFilter.All).isEmpty)
    }

    @Test fun fastFavoriteLabelsUseTheWireValueOfTheMatchingAgentOnly() {
        fun EtaConsoleFavorite.speed(id: String) = copy(settings = settings.copy(speed = id))
        assertTrue(codex.speed("priority").isFast)
        assertTrue(qwen.speed("true").isFast)
        assertFalse(codex.speed("default").isFast)
        assertFalse(qwen.speed("false").isFast)
        assertFalse(qwen.speed("priority").isFast)
        assertFalse(codex.speed("true").isFast)
        assertFalse(codex.isFast)
    }

    @Test fun dismissingAnUnfinishedLookupCannotApplyTheFavorite() = runBlocking {
        val lookup = EtaFavoriteLookup()
        var applied = false
        val task = launch(start = CoroutineStart.UNDISPATCHED) {
            lookup.read { CompletableDeferred<Unit>().await() }
            applied = true
        }
        assertTrue(lookup.cancel())
        task.join()
        assertTrue(task.isCancelled)
        assertFalse(applied)
        assertFalse(lookup.cancel())
    }

    @Test fun dismissingAfterValidationCannotCancelTheStorageWrite() = runBlocking {
        val lookup = EtaFavoriteLookup()
        val write = CompletableDeferred<Unit>()
        var applied = false
        val task = launch(start = CoroutineStart.UNDISPATCHED) {
            val chosen = lookup.read { qwen }
            write.await()
            applied = chosen == qwen
        }
        assertFalse(lookup.cancel())
        write.complete(Unit)
        task.join()
        assertTrue(applied)
    }
}
