package dev.omalauncher.widgets.render

import dev.omalauncher.widgets.lang.WNode
import dev.omalauncher.widgets.runtime.ANIMATED_IMAGE_LEVEL

internal fun canvasNeedsPlayback(
    level: Int,
    nodes: List<WNode>,
): Boolean = level >= ANIMATED_IMAGE_LEVEL && drawsImages(nodes)

private fun drawsImages(nodes: List<WNode>): Boolean =
    nodes.any {
        when (it) {
            is WNode.Draw -> it.op == "image" || drawsImages(it.children.orEmpty())
            is WNode.If -> drawsImages(it.then) || drawsImages(it.orElse)
            is WNode.For -> drawsImages(it.body)
            is WNode.Lets -> drawsImages(it.children)
            is WNode.Use, is WNode.Element -> false
        }
    }

internal fun imageShouldPlay(
    seen: Boolean,
    started: Boolean,
    homeCovered: () -> Boolean,
    screenHidden: () -> Boolean,
) = seen && started && !screenHidden() && !homeCovered()

internal class CanvasPlayback<T>(private val setPlaying: (T, Boolean) -> Unit) {
    private val lastFrame = HashMap<T, Boolean>()
    private var frame = true
    private var drawn = 0

    fun draw(image: T) {
        val previous = lastFrame.put(image, frame)
        if (previous != frame) drawn++
        if (previous == null) setPlaying(image, true)
    }

    fun replay(images: List<T>?) {
        if (images != null) for (i in images.indices) draw(images[i])
    }

    fun end() {
        if (drawn != lastFrame.size) {
            val entries = lastFrame.entries.iterator()
            while (entries.hasNext()) {
                val entry = entries.next()
                if (entry.value != frame) {
                    setPlaying(entry.key, false)
                    entries.remove()
                }
            }
        }
        frame = !frame
        drawn = 0
    }

    fun clear() {
        for (image in lastFrame.keys) setPlaying(image, false)
        lastFrame.clear()
        drawn = 0
    }
}
