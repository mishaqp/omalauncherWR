package dev.omalauncher.widgets.runtime

import dev.omalauncher.widgets.lang.Compiler
import org.junit.Assert.assertEquals
import org.junit.Test
import java.lang.reflect.Proxy

class DrawerSubmitTest {
    @Test
    fun appSearchOpensAnAppButDoesNotFallBackToAnAgent() {
        val actions = mutableListOf<String>()
        val services =
            Proxy.newProxyInstance(Services::class.java.classLoader, arrayOf(Services::class.java)) { _, method, args ->
                if (method.name == "act") actions += args[0] as String
                null
            } as Services
        val panel = WidgetInstance(
            Compiler.compile(
                """
                panel "test drawer" {
                  meta { owl: 11 }
                  onSubmit: {
                    if value == "browser" { open("a:browser") }
                    else if value == "install" { launcher("linux") }
                    else { ask(value) }
                  }
                  Text { text: "apps" }
                }
                """.trimIndent(),
            ),
            services,
            { error(it) },
        )

        panel.submit("unknown", searchOnly = true)
        panel.submit("install", searchOnly = true)
        panel.submit("browser", searchOnly = true)
        panel.submit("unknown")
        assertEquals(listOf("open", "ask"), actions)
    }
}
