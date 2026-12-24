package app.znbed.logic

/** Where the letters sit, in the same unit as the inputs. */
data class RailBox(val top: Float, val row: Float)

/**
 * The strip takes at most 56% of the screen, so a thumb covers it in one slide, and [gap] keeps
 * its end out of the bottom corner, the hardest place to reach.
 */
fun railBox(height: Float, letters: Int, maxRow: Float, gap: Float): RailBox {
    val row = minOf(maxRow, height * 0.56f / letters.coerceAtLeast(1))
    return RailBox((height - gap - row * letters).coerceAtLeast(0f), row)
}
