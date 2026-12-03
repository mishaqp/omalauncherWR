package dev.omalauncher.widgets.runtime

import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.WNode
import dev.omalauncher.widgets.lang.bool
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy

class DrawerSubmitTest {
    @Test
    fun stockAppSearchHidesTheAgentRowAndOpensAFuzzyMatch() {
        val actions = mutableListOf<Pair<String, Value>>()
        val services = Proxy.newProxyInstance(Services::class.java.classLoader, arrayOf(Services::class.java)) { _, method, args ->
            if (method.name == "act") actions += (args[0] as String) to ((args[1] as List<*>).first() as Value)
            null
        } as Services
        val program = Compiler.compile(File("src/main/assets/widgets/drawer.owl").readText())
        val panel = WidgetInstance(program, services, { error(it) })
        val chrome = Obj(mapOf("key" to Str("a:chrome"), "name" to Str("Chrome")))
        val drawer = program.globals.indexOfFirst { it.name == "d" }
        fun setDrawerMode(searchOnly: Boolean) {
            panel.write(drawer, Obj(mapOf("apps" to Lst(listOf(chrome)), "searchOnly" to bool(searchOnly))))
        }
        val surface = program.screen!!.single() as WNode.Element
        val agentRow = surface.children.filterIsInstance<WNode.Element>().last()
        fun agentRowVisible() = panel.eval(agentRow.props.getValue("visible"), panel.root, "visible")

        panel.query = { "hro" }
        setDrawerMode(searchOnly = true)
        assertEquals(bool(false), agentRowVisible())
        panel.key("down")
        panel.submit("hro", searchOnly = true)
        assertEquals(listOf("open" to Str("a:chrome")), actions)

        panel.query = { "nothing-matches" }
        panel.submit("nothing-matches", searchOnly = true)
        assertEquals(listOf("open" to Str("a:chrome")), actions)

        setDrawerMode(searchOnly = false)
        panel.setState("pick", dev.omalauncher.widgets.lang.Null)
        assertEquals(bool(true), agentRowVisible())
        panel.submit("nothing-matches")
        assertEquals(listOf("open" to Str("a:chrome"), "ask" to Str("nothing-matches")), actions)
    }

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
