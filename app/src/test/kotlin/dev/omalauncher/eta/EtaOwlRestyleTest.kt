package dev.omalauncher.eta

import dev.omalauncher.widgets.lang.Compiler
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaOwlRestyleTest {
    private val remote = """
        widget "Codex Remote" {
          page: 2
          size: 4x2
          source now = clock every 1m
          Column {
            padding: 8
            Text { text: "Codex"; fontSize: 16; color: #fedcba }
            Button { text: "Open Codex"; onTap: terminal("codex") }
            Button { text: "Apps"; onTap: launcher("drawer") }
          }
        }
    """.trimIndent()

    @Test fun permitsLiteralAppearanceEditsOnExistingActionWidget() {
        val edited = remote.replace("padding: 8", "padding: 12")
            .replace("fontSize: 16", "fontSize: 22").replace("#fedcba", "#113355")
            .replace("text: \"Codex\"", "text: \"Codex Remote\"")
        Compiler.compile(remote)
        Compiler.compile(edited)
        assertTrue(etaPreservesOwlBehavior(remote, edited))
    }

    @Test fun protectsEveryActionSourceAndPlacementToken() {
        val edits = listOf(
            "terminal(\"codex\")" to "terminal(\"other\")",
            "launcher(\"drawer\")" to "launcher(\"settings\")",
            "every 1m" to "every 2m",
            "page: 2" to "page: 1",
            "size: 4x2" to "size: 2x2",
            "onTap:" to "onHold:",
            "source now" to "source color",
            "fontSize: 16" to "fontSize: 16; opacity: 0.5",
        )
        for ((from, to) in edits) assertFalse(from, etaPreservesOwlBehavior(remote, remote.replace(from, to)))
    }

    @Test fun preservesInterpolationsInLabelsAndArgumentsEvenWhenTokenKindsMatch() {
        val label = remote.replace("text: \"Codex\"", "text: \"Codex \${now.hour}\"")
        val action = remote.replace("terminal(\"codex\")", "terminal(\"codex \${now.hour}\")")
        assertFalse(etaPreservesOwlBehavior(remote, label))
        assertFalse(etaPreservesOwlBehavior(label, label.replace("now.hour", "now.minute")))
        assertFalse(etaPreservesOwlBehavior(action, action.replace("now.hour", "now.minute")))
    }

    @Test fun literalLookingNamesInActionsBindingsAndCustomNodesRemainProtected() {
        val expression = remote.replace("fontSize: 16", "fontSize: 16 + 1")
        val arguments = remote.replace("terminal(\"codex\")", "terminal(\"color: #fedcba\")")
        val custom = remote.replace("Text { text: \"Codex\"", "MyCard { text: \"Codex\"")
        assertFalse(etaPreservesOwlBehavior(expression, expression.replace("16 + 1", "22 + 1")))
        assertFalse(etaPreservesOwlBehavior(arguments, arguments.replace("terminal(\"color: #fedcba\")", "terminal(\"color: #000000\")")))
        assertFalse(etaPreservesOwlBehavior(custom, custom.replace("#fedcba", "#112233")))
    }

    @Test fun rejectsChangedNewlineSyntaxMalformedInputAndAssets() {
        assertFalse(etaPreservesOwlBehavior(remote, remote.replace("terminal(", "terminal\n(")))
        assertFalse(etaPreservesOwlBehavior(remote, remote.dropLast(1)))
        val image = remote.replace("Text { text: \"Codex\"; fontSize: 16; color: #fedcba }", "Image { src: \"/tmp/icon.png\"; size: 24 }")
        assertFalse(etaPreservesOwlBehavior(image, image.replace("icon.png", "new.png")))
    }
}
