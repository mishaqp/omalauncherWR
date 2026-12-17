package dev.omalauncher.eta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaProfileCaptionTest {
    @Test fun customHostsKeepTheirRecipientDiscriminatorWithoutRepeatingTheModel() {
        val first = EtaConfig("secret", "Model · large", EtaProviderId.CUSTOM, baseUrl = "https://agent.example/private/a")
        val second = first.copy(baseUrl = "https://agent.example/private/b")
        val (name, server) = etaProfileCaption(first)
        assertEquals(first.model, name)
        assertTrue(server.orEmpty().startsWith("agent.example #"))
        assertFalse("private" in server.orEmpty())
        assertFalse("secret" in server.orEmpty())
        assertNotEquals(server, etaProfileCaption(second).second)
    }

    @Test fun nonCustomModelsOnlyDisplayASecondaryIdForDistinctNames() {
        val profile = EtaConfig("secret", "gpt-example", displayName = "GPT Example")
        assertEquals("GPT Example" to "gpt-example", etaProfileCaption(profile))
        assertEquals("GPT-EXAMPLE" to null, etaProfileCaption(profile.copy(displayName = "GPT-EXAMPLE")))
        assertEquals("gpt-example" to null, etaProfileCaption(profile.copy(displayName = null)))
    }
}
