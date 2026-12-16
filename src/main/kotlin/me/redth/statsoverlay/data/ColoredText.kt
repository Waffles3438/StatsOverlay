package me.redth.statsoverlay.data

import me.redth.statsoverlay.util.mc

data class ColoredText(
    val text: String,
    val color: Int = 0xFFFFFFFF.toInt(),
    val alignment: Alignment = Alignment.CENTER,
) {
    // Measured once: the overlay reads every cell's width each frame, and stat cells live as
    // long as their row. Not part of equals/hashCode, since it isn't a constructor property.
    private var measuredWidth = -1

    val width: Int
        get() {
            if (measuredWidth < 0) measuredWidth = mc.textRenderer.getWidth(text)
            return measuredWidth
        }

    companion object {
        val UNKNOWN = ColoredText("?", 0xFFAAAAAA.toInt())
        val NICKED = ColoredText("§c[NICKED] §r")
    }
}

enum class Alignment {
    LEFT,
    CENTER,
    RIGHT,
}
