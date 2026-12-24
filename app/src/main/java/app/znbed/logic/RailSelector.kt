package app.znbed.logic

import kotlin.math.floor

/**
 * Turns a finger position (in letter units, 0 = top of the first letter) into a letter index.
 * The selection sticks until the finger is [margin] of a letter past the border, so a wobble
 * on the edge between two letters never flickers.
 */
class RailSelector(private val margin: Float = 0.3f) {
    var index = 0
        private set
    private var count = 1

    fun start(pos: Float, count: Int): Int {
        this.count = count.coerceAtLeast(1)
        index = at(pos)
        return index
    }

    fun move(pos: Float, locked: Boolean): Int {
        if (!locked && (pos < index - margin || pos >= index + 1 + margin)) index = at(pos)
        return index
    }

    private fun at(pos: Float) = floor(pos).toInt().coerceIn(0, count - 1)
}
