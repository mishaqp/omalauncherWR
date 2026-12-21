package dev.omalauncher.eta

import dev.omalauncher.widgets.lang.Action
import dev.omalauncher.widgets.lang.Budget
import dev.omalauncher.widgets.lang.Builtins
import dev.omalauncher.widgets.lang.Env
import dev.omalauncher.widgets.lang.Ev
import dev.omalauncher.widgets.lang.FALSE
import dev.omalauncher.widgets.lang.Global
import dev.omalauncher.widgets.lang.Host
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.MAX_FPS
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.lang.Program
import dev.omalauncher.widgets.lang.Source
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.TriggerKind
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.WNode
import dev.omalauncher.widgets.lang.WidgetError
import dev.omalauncher.widgets.lang.num
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.CancellationException
import kotlin.math.roundToLong

internal data class EtaWorkshopProbeScenario(
    val width: Int, val height: Int, val cells: Pair<Int, Int>?,
    val steps: Int = 0, val diagnostic: String? = null, val inconclusive: Boolean = false, val rendered: Boolean = false,
)

internal data class EtaWorkshopProbeReport(val scenarios: List<EtaWorkshopProbeScenario>) {
    val diagnostic = scenarios.firstOrNull { !it.inconclusive && it.diagnostic != null }?.diagnostic
    val passed = scenarios.isNotEmpty() && diagnostic == null && scenarios.none { it.inconclusive }

    val rendered = scenarios.count { it.rendered }
    val verified = passed && rendered == scenarios.size

    fun requirePassed() {
        require(diagnostic == null) { diagnostic.orEmpty() }
    }
}

internal fun etaWorkshopProbeColumns(program: Program) =
    maxOf(6, program.minSize.first, program.size?.first ?: 0).coerceAtMost(12)

internal fun etaWorkshopProbe(checked: EtaWorkshopChecked): EtaWorkshopProbeReport {
    val program = checked.program
    val columns = etaWorkshopProbeColumns(program)
    val sizes = etaWorkshopSizes(program, columns)
    val minSize = program.minSize.takeIf { sizes.isNotEmpty() }?.let { (w, h) -> minOf(w, columns) to minOf(h, 24) }
    val cases = listOf(
        EtaWorkshopProbeScenario(320, 568, minSize),
        EtaWorkshopProbeScenario(431, 856, sizes.firstOrNull()),
        EtaWorkshopProbeScenario(856, 431, sizes.maxByOrNull { it.first }),
    )
    val start = System.nanoTime()
    return EtaWorkshopProbeReport(cases.map { Probe(checked, it, columns, start).run() })
}

private class ProbeLimit : Exception()

private class Probe(
    private val checked: EtaWorkshopChecked, private val scenario: EtaWorkshopProbeScenario,
    columns: Int, private val start: Long,
) : Host {
    private val program = checked.program
    private val root = Env.root(this)
    private val values = Array<Value>(program.globals.size) { Null }
    private val lets = HashMap<Int, Value>()
    private var revision = 0
    private val previous = HashMap<Int, Value>()
    private val watched = HashMap<Int, Value>()
    private val tried = HashSet<Action>()
    private var next: (() -> Unit)? = null
    private var screen = program.kind == OwlKind.App
    private val cell = minOf(scenario.width / columns, scenario.height / (scenario.cells?.second ?: 1))
    private var elapsed = 0.0
    private var steps = 0
    private var work = 0
    private var phase = "startup"
    private var position: Int? = null
    override val budget = Budget(regexNanos = 80_000_000L)

    override fun read(slot: Int): Value {
        val global = program.globals[slot]
        return if (global is Global.Let) lets.getOrPut(slot) { eval(global.value, root) } else values[slot]
    }

    override fun write(slot: Int, value: Value) {
        values[slot] = value
        revision++
        lets.clear()
    }

    override fun theme(name: String) = 0xff888888.toInt().takeIf { name in Builtins.theme }

    override fun time() = elapsed

    override fun tile(name: String): Value {
        val cells = scenario.cells
        return when (name) {
            "linux", "pixelIcons" -> return FALSE
            "cols" -> cells?.first
            "rows" -> cells?.second
            "tileWidth" -> cells?.first?.times(cell)
            "tileHeight" -> cells?.second?.times(cell)
            "screenWidth" -> scenario.width.takeIf { screen }
            "screenHeight" -> scenario.height.takeIf { screen }
            "corners", "tileOpacity", "borderWidth" -> 1
            "gapsIn", "gapsOut" -> 8
            else -> 0
        }?.let { Num(it.toDouble()) } ?: Null
    }

    override fun act(name: String, args: List<Value>) {
        if (scenario.cells != null && (name == "screen" || name == "close")) {
            screen = name == "screen"
            lets.clear()
        }
    }

    override fun report(message: String): Nothing = throw WidgetError(message)

    fun run(): EtaWorkshopProbeScenario {
        try {
            checkWork()
            val sources = EtaWorkshopSource.usedBy(program)
            val missing = program.globals.any { g -> g is Global.Source && sources.none { it.kind == g.kind } }
            if (program.terminal || program.browser || missing) {
                return failed("This source or view has no isolated sample.", inconclusive = true)
            }
            program.globals.forEachIndexed { index, g ->
                if (g is Global.Asset) write(index, g.value)
                if (g is Global.Sampled && !g.prev) write(index, Lst(emptyList()))
            }
            program.globals.forEachIndexed { index, g ->
                if (g is Global.State) write(index, eval(g.init, root))
            }
            val data = EtaWorkshopLabData(day = LocalDate.of(2024, 2, 29))
            val now = data.day.atTime(data.time).toEpochSecond(ZoneOffset.UTC).toDouble()
            update("startup", now)
            if (sources.isNotEmpty()) {
                sample(data.copy(level = 0, playing = false, sdk = 29, tiltX = -50), sources)
                update("low battery", now)
                sample(data.copy(minute = data.minute + 1), sources)
                update("normal data", now + 60)
            }
            if (program.animated) repeat(2) { update("frame", now + 60, frame = true) }
            while (tried.size < 4) {
                val interact = next ?: break
                interact()
                update(phase, now + 60, frame = program.animated)
            }
            if (sources.isNotEmpty()) {
                sample(data.copy(level = 100, charging = true, minute = data.minute + 2, tiltY = 50), sources)
                update("charging", now + 120)
            }
            if (program.triggers.any { it.kind == TriggerKind.EVERY }) update("timer", now + 120, timer = true)
            return scenario.copy(steps = steps)
        } catch (e: CancellationException) {
            throw e
        } catch (_: ProbeLimit) {
            return failed("The automatic check reached its work limit.", inconclusive = true)
        } catch (e: WidgetError) {
            val message = e.message.orEmpty()
            if (message.startsWith("match() and matchAll() take too long")) {
                return failed("The automatic check reached its regex limit.", inconclusive = true)
            }
            val reason = probeError(message)
            return failed(reason ?: "The automatic check could not evaluate this expression.", inconclusive = reason == null)
        } catch (_: StackOverflowError) {
            return failed("Reduce expression nesting.")
        } catch (_: OutOfMemoryError) {
            return failed("The automatic check ran out of memory.", inconclusive = true)
        } catch (_: RuntimeException) {
            return failed("The automatic check could not evaluate this expression.", inconclusive = true)
        }
    }

    private fun failed(reason: String, inconclusive: Boolean = false): EtaWorkshopProbeScenario {
        val location = position?.let { ", line ${Source(checked.source).lineCol(it).first}" }.orEmpty()
        val size = scenario.cells?.let { ", ${it.first}x${it.second} cells" }.orEmpty()
        val diagnostic = "OWL runtime (${scenario.width}x${scenario.height} dp$size, $phase$location). $reason"
        return scenario.copy(steps = steps, diagnostic = diagnostic, inconclusive = inconclusive)
    }

    private fun checkWork() {
        if (Thread.currentThread().isInterrupted) throw CancellationException()
        if (++work > 80_000 || System.nanoTime() - start > 1_500_000_000L) throw ProbeLimit()
    }

    private fun eval(ev: Ev, env: Env): Value {
        checkWork()
        return budget.eval(ev, env)
    }

    private fun sample(data: EtaWorkshopLabData, sources: List<EtaWorkshopSource>) {
        position = null
        phase = "source update"
        val samples = data.samples(sources, ZoneOffset.UTC)
        program.globals.forEachIndexed { i, g ->
            if (g is Global.Source) write(i, samples[g.kind] ?: Null)
        }
        program.globals.forEachIndexed { i, g ->
            if (g !is Global.Sampled) return@forEachIndexed
            val v = eval(g.of, root)
            if (v == Null) return@forEachIndexed
            if (g.prev) {
                if (previous[i] != v) write(i, previous.put(i, v) ?: Null)
            } else {
                write(i, Lst(((read(i) as Lst).items + v).takeLast(g.keep)))
            }
        }
    }

    private fun update(label: String, now: Double, frame: Boolean = false, timer: Boolean = false) {
        phase = label
        position = null
        steps++
        next = null
        val fps = (program.fps?.let { eval(it, root) } as? Num)?.v?.takeIf { it.isFinite() } ?: MAX_FPS.toDouble()
        val dt = 1.0 / fps.coerceIn(10.0, MAX_FPS.toDouble())
        if (frame) {
            elapsed += dt
            lets.clear()
        }
        program.triggers.forEachIndexed { i, t ->
            position = t.pos
            val old = watched[i]
            val v = eval(t.expr, root)
            when (t.kind) {
                TriggerKind.FRAME -> if (frame) t.action.run(root, listOf(Num(dt)))
                TriggerKind.EVERY -> if (timer) t.action.run(root, emptyList())
                TriggerKind.AT -> {
                    val at = v.num() ?: 0.0
                    if (v != old && at > 0 && at <= now) {
                        watched[i] = v
                        t.action.run(root, emptyList())
                    }
                }
                TriggerKind.WHEN -> {
                    watched[i] = v
                    if (v.truthy && old?.truthy != true) t.action.run(root, emptyList())
                }
                TriggerKind.ON -> if (v != Null) {
                    watched[i] = v
                    if (v != old && (old != null || t.first)) t.action.run(root, listOf(v, old ?: Null))
                }
            }
        }
        position = null
        program.statusBar?.let { eval(it, root) }
        if (screen) {
            program.screenTitle?.let { eval(it, root) }
            nodes(program.screen.orEmpty(), root)
            position = null
            if (program.back?.let { eval(it, root).truthy } == true) offer(program.onBack, "onBack", root)
        } else {
            program.background?.let { eval(it, root) }
            offer(program.onTap, "onTap", root)
            nodes(program.root, root)
        }
    }

    private fun offer(
        action: Action?, name: String, env: Env,
        node: WNode.Element? = null, props: Map<String, Value> = emptyMap(),
    ) {
        if (next != null || action == null || action in tried) return
        val args = when (name) {
            "onTap", "onLongPress" -> if (node == null) emptyList() else listOf(Num(1.0), Num(1.0))
            "onPress" -> listOf(Num(1.0), Num(1.0), Num(0.0))
            "onChange", "onSubmit" -> listOf(if (node?.kind == "Slider") sliderValue(props) else Str("1"))
            "onBack", "onRelease", "onDismiss", "onPull" -> emptyList()
            else -> return
        }
        next = {
            phase = name
            position = node?.pos
            tried += action
            action.run(env, args)
        }
    }

    private fun locals(parent: Env, bindings: List<Ev>): Env {
        var saved = revision
        var frame = parent.lets(bindings)
        return parent.childLazy(Array(bindings.size) { i ->
            {
                if (saved != revision) {
                    saved = revision
                    frame = parent.lets(bindings)
                }
                frame.local(0, i)
            }
        })
    }

    private fun nodes(nodes: List<WNode>, env: Env) {
        for (node in nodes) {
            checkWork()
            position = node.pos
            when (node) {
                is WNode.If -> nodes(if (eval(node.cond, env).truthy) node.then else node.orElse, env)
                is WNode.For -> Builtins.iterable(eval(node.list, env)).forEachIndexed { i, item ->
                    checkWork()
                    val child = env.child(item, Num(i.toDouble()))
                    node.key?.let { eval(it, child) }
                    nodes(node.body, child)
                }
                is WNode.Lets -> nodes(node.children, locals(env, node.values))
                is WNode.Use -> {
                    node.wrapper.values.forEach { eval(it, env) }
                    val inner = root.childLazy(Array(node.args.size) { i -> { eval(node.args[i], env) } })
                    nodes(node.body, inner)
                }
                is WNode.Draw -> {
                    node.args.forEach { eval(it, env) }
                    node.named.values.forEach { eval(it, env) }
                    node.children?.let { nodes(it, env) }
                }
                is WNode.Element -> {
                    if (node.props["visible"]?.let { !eval(it, env).truthy } == true) continue
                    val props = node.props.mapValues { eval(it.value, env) }
                    node.animations.values.forEach { eval(it, env) }
                    node.handlers.forEach { (name, action) -> offer(action, name, env, node, props) }
                    if (node.kind == "Canvas") {
                        val width = props["width"] ?: props["size"] ?: tile(if (screen) "screenWidth" else "tileWidth")
                        val height = props["height"] ?: props["size"] ?: tile(if (screen) "screenHeight" else "tileHeight")
                        budget.run { nodes(node.children, env.child(width, height)) }
                    } else nodes(node.children, env)
                }
            }
        }
    }
}

private fun sliderValue(props: Map<String, Value>): Num {
    val min = props["min"]?.num()?.takeIf { it.isFinite() } ?: 0.0
    val max = (props["max"]?.num()?.takeIf { it.isFinite() } ?: 100.0).let { if (it <= min) min + 1 else it }
    val step = props["step"]?.num()?.takeIf { it > 0 }
    val middle = min + (max - min) / 2
    return Num(if (step == null) middle else (min + ((middle - min) / step).roundToLong() * step).coerceIn(min, max))
}

private fun probeError(message: String): String? = when {
    "alpha() needs a color" in message -> "alpha() needs a color."
    "mix() needs colors" in message -> "mix() needs two colors."
    "a gradient needs" in message -> "A gradient needs at least two colors."
    "unknown time zone" in message -> "Use a valid time zone."
    "bad time pattern" in message -> "Check the time format pattern."
    "match:" in message || "matchAll:" in message -> "Check the regular expression."
    "fmtNum takes" in message -> "fmtNum needs a digit count or options map."
    "toJson takes" in message -> "toJson needs plain data."
    "must be a function" in message -> "Pass a function to the collection operation."
    "too much work" in message -> "Reduce work in one OWL update."
    "too deeply nested" in message -> "Reduce expression nesting."
    "over 4M" in message || "out of memory" in message -> "Reduce generated data size."
    else -> null
}
