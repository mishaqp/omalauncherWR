package dev.omalauncher.eta

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.isFinite
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.text.TextLayoutResult
import dev.omalauncher.widgets.lang.Builtins
import dev.omalauncher.widgets.lang.Program
import dev.omalauncher.widgets.lang.WNode
import dev.omalauncher.widgets.lang.num
import dev.omalauncher.widgets.render.TextInspection
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.channels.Channel

internal class EtaWorkshopVisualMeasure(program: Program, private val starts: IntArray) {
    private val scrolling = mutableSetOf<WNode.Element>()
    private val hidden = mutableSetOf<WNode.Element>()
    private val labels = linkedSetOf<Label>()
    private var frame: LayoutCoordinates? = null
    val changes = Channel<Unit>(Channel.CONFLATED)

    init {
        fun visit(nodes: List<WNode>, scroll: Boolean, invisible: Boolean) {
            for (node in nodes) when (node) {
                is WNode.If -> {
                    visit(node.then, scroll, invisible)
                    visit(node.orElse, scroll, invisible)
                }
                is WNode.Use -> visit(node.body, scroll, invisible)
                is WNode.Lets -> visit(node.children, scroll, invisible)
                is WNode.For -> visit(node.body, scroll, invisible)
                is WNode.Draw -> Unit
                is WNode.Element -> {
                    val transparent = invisible || (node.props["opacity"]?.const?.num() ?: 1.0) <= 0.0
                    val alpha = node.props["color"]?.const?.let { Builtins.argb(it, null) }?.ushr(24)
                    if (transparent || alpha == 0 && "spans" !in node.props) hidden += node
                    if (scroll) scrolling += node
                    fun enabled(key: String) = node.props[key]?.let { it.const?.truthy != false } == true
                    visit(node.children, scroll || enabled("scroll") || enabled("lazy"), transparent)
                }
            }
        }
        visit(program.root, false, false)
        visit(program.screen.orEmpty(), false, false)
    }

    private fun changed() { changes.trySend(Unit) }

    fun placed(coordinates: LayoutCoordinates) {
        frame = coordinates
        changed()
    }

    @Composable
    fun inspect(node: WNode.Element): TextInspection {
        val label = remember(this, node) { Label(node) }
        DisposableEffect(label) {
            if (node !in hidden) labels += label
            changed()
            onDispose {
                labels -= label
                changed()
            }
        }
        return label.inspection
    }

    fun report(cells: Pair<Int, Int>?, density: Float): EtaWorkshopVisualReport? {
        val root = frame?.takeIf { it.isAttached && it.size.width > 0 && it.size.height > 0 } ?: return null
        val window = Rect(0f, 0f, root.size.width.toFloat(), root.size.height.toFloat())
        val visible = labels.asSequence().mapNotNull { it.measure(root, window, density) }.take(128).toList()
        return EtaWorkshopVisualReport(cells, (window.width / density).roundToInt(), (window.height / density).roundToInt(), visible)
    }

    private inner class Label(node: WNode.Element) {
        private val site = EtaWorkshopTextSite.at(starts, node.pos)
        private val scroll = node in scrolling
        private var position: LayoutCoordinates? = null
        private var lines = emptyList<Rect>()
        private var overflow: EtaWorkshopTextIssue? = null
        val inspection = TextInspection(
            Modifier.onPlaced { position = it }.onGloballyPositioned { changed() },
            ::laidOut,
        )

        private fun laidOut(result: TextLayoutResult) {
            val text = result.layoutInput.text
            val blank = text.isBlank()
            overflow = when {
                blank -> null
                result.size.width <= 0 || result.size.height <= 0 -> EtaWorkshopTextIssue.Clipped
                result.lineCount > 0 && result.isLineEllipsized(result.lineCount - 1) -> EtaWorkshopTextIssue.Ellipsis
                result.hasVisualOverflow -> EtaWorkshopTextIssue.Clipped
                else -> null
            }
            lines = if (blank) emptyList() else buildList {
                for (line in 0 until minOf(result.lineCount, 32)) {
                    val rect = Rect(result.getLineLeft(line), result.getLineTop(line), result.getLineRight(line), result.getLineBottom(line))
                    if (!rect.isEmpty && rect.isFinite) add(rect)
                }
            }
            changed()
        }

        fun measure(root: LayoutCoordinates, window: Rect, density: Float): EtaWorkshopVisualLabel? {
            val child = position?.takeIf { it.isAttached } ?: return null
            if (child.findRootCoordinates() !== root.findRootCoordinates()) return null
            val visible = root.localBoundingBoxOf(child, clipBounds = true).intersect(window)
            val origin = root.localPositionOf(child, Offset.Zero)
            val axis = root.localPositionOf(child, Offset(1f, 0f)) - origin
            if (!origin.isFinite || !axis.isFinite || abs(axis.y) > .001f || axis.x <= 0f) return null
            return etaWorkshopVisibleLabel(site, lines, overflow, visible, origin, axis.x, density, scroll)
        }
    }
}
