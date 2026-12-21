package dev.omalauncher.diagnostics

import org.json.JSONArray
import org.json.JSONObject

internal data class SlowestFrame(
    var total: Long = 0,
    var input: Long = -1,
    var layout: Long = -1,
    var draw: Long = -1,
    var gpu: Long = -1,
) {
    fun consider(totalNs: Long, inputNs: Long, layoutNs: Long, drawNs: Long, gpuNs: Long) {
        if (totalNs <= total) return
        total = totalNs
        input = inputNs
        layout = layoutNs
        draw = drawNs
        gpu = gpuNs
    }

    fun json() = JSONObject().put("total_us", total / 1_000).apply {
        if (input >= 0) put("input_us", input / 1_000)
        if (layout >= 0) put("layout_us", layout / 1_000)
        if (draw >= 0) put("draw_us", draw / 1_000)
        if (gpu >= 0) put("gpu_us", gpu / 1_000)
    }

    companion object {
        fun read(data: JSONObject?): SlowestFrame {
            if (data == null) return SlowestFrame()
            fun nanos(key: String) = data.optLong(key, -1).takeIf { it in 0..Long.MAX_VALUE / 1_000 }?.times(1_000) ?: -1L
            return SlowestFrame(nanos("total_us"), nanos("input_us"), nanos("layout_us"), nanos("draw_us"), nanos("gpu_us"))
        }
    }
}

internal data class FrameRateTotals(
    val hz: Int,
    var drawn: Long = 0,
    var late: Long = 0,
    var inputUs: Long = 0,
    var layoutUs: Long = 0,
    var drawUs: Long = 0,
    var gpuUs: Long = -1,
    val slowest: SlowestFrame = SlowestFrame(),
) {
    fun record(missed: Boolean, frameNs: Long, inputNs: Long, layoutNs: Long, drawNs: Long, gpuNs: Long) {
        drawn++
        slowest.consider(frameNs, inputNs, layoutNs, drawNs, gpuNs)
        if (!missed) return
        late++
        inputUs = maxOf(inputUs, inputNs / 1_000)
        layoutUs = maxOf(layoutUs, layoutNs / 1_000)
        drawUs = maxOf(drawUs, drawNs / 1_000)
        if (gpuNs >= 0) gpuUs = maxOf(gpuUs, gpuNs / 1_000)
    }

    fun merge(other: FrameRateTotals) {
        drawn += other.drawn
        late += other.late
        inputUs = maxOf(inputUs, other.inputUs)
        layoutUs = maxOf(layoutUs, other.layoutUs)
        drawUs = maxOf(drawUs, other.drawUs)
        gpuUs = maxOf(gpuUs, other.gpuUs)
        val frame = other.slowest
        slowest.consider(frame.total, frame.input, frame.layout, frame.draw, frame.gpu)
    }

    fun json() = JSONObject().put("hz", hz).put("drawn", drawn).put("late", late).apply {
        if (hz == 0) put("other", true)
        if (slowest.total > 0) put("slowest_frame", slowest.json())
        if (late > 0) {
            put("max_late_input_us", inputUs)
            put("max_late_layout_us", layoutUs)
            put("max_late_draw_us", drawUs)
            if (gpuUs >= 0) put("max_late_gpu_us", gpuUs)
        }
    }
}

internal class FrameRates {
    private val rates = mutableMapOf<Int, FrameRateTotals>()
    private var additional = 0

    fun bucket(hz: Int): FrameRateTotals {
        rates[hz]?.let { return it }
        val key = when (hz) {
            0, 60, 90, 120 -> hz
            else -> if (additional < ADDITIONAL_MODES) hz.also { additional++ } else 0
        }
        return rates.getOrPut(key) { FrameRateTotals(key) }
    }

    fun merge(items: List<FrameRateTotals>) {
        for (item in items) bucket(item.hz).merge(item)
    }

    fun snapshot() = rates.values.filter { it.drawn > 0 }.map { it.copy(slowest = it.slowest.copy()) }

    companion object {
        private const val ADDITIONAL_MODES = 5

        fun read(data: JSONArray): List<FrameRateTotals> = buildList {
            for (index in 0 until minOf(data.length(), ADDITIONAL_MODES + 4)) {
                val item = data.optJSONObject(index) ?: continue
                val hz = item.optInt("hz", -1)
                val drawn = item.optLong("drawn", 0)
                val late = item.optLong("late", -1)
                if (hz < 0 || drawn <= 0 || late !in 0..drawn) continue
                add(FrameRateTotals(hz, drawn, late, item.optLong("max_late_input_us", 0),
                    item.optLong("max_late_layout_us", 0), item.optLong("max_late_draw_us", 0),
                    item.optLong("max_late_gpu_us", -1), SlowestFrame.read(item.optJSONObject("slowest_frame"))))
            }
        }
    }
}
