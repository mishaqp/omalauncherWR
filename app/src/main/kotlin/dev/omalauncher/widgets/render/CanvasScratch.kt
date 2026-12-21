package dev.omalauncher.widgets.render

import dev.omalauncher.widgets.lang.Builtins
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.num

private const val MAX_ARGS = 8
private const val KEPT_DEPTH = 32

internal class CanvasScratch {
    private val numbersByDepth = ArrayList<FloatArray>()

    fun arguments(depth: Int): FloatArray {
        if (depth == numbersByDepth.size) numbersByDepth += FloatArray(MAX_ARGS)
        return numbersByDepth[depth]
    }

    fun endFrame() {
        while (numbersByDepth.size > KEPT_DEPTH) numbersByDepth.removeAt(numbersByDepth.lastIndex)
    }

    private fun f(v: Value) = if (v is Num) v.v.toFloat() else v.num()?.toFloat() ?: 0f

    var coordinates = FloatArray(0)
        private set

    fun coords(points: Value): Int {
        var scratch = coordinates
        var size = 0
        for (v in Builtins.iterable(points)) {
            val x: Float
            val y: Float
            when (v) {
                is Lst -> {
                    if (v.items.size < 2) continue
                    x = f(v.items[0])
                    y = f(v.items[1])
                }
                is Obj -> {
                    x = f(v.fields["x"] ?: continue)
                    y = f(v.fields["y"] ?: continue)
                }
                else -> continue
            }
            if (size + 2 > scratch.size) scratch = scratch.copyOf(maxOf(32, scratch.size * 2))
            scratch[size++] = x
            scratch[size++] = y
        }
        coordinates = scratch
        return size
    }
}
