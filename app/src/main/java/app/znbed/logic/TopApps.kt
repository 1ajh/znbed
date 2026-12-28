package app.znbed.logic

import kotlin.math.pow

const val MAX_PINS = 8
const val AUTO_TARGET = 6
private const val HALF_LIFE_MS = 14 * 24 * 60 * 60 * 1000.0

/** How much an app is launched from znbed, fading by half every 14 days. */
data class Usage(val score: Double, val at: Long) {
    fun decayed(now: Long): Double = score * 0.5.pow((now - at).coerceAtLeast(0) / HALF_LIFE_MS)
}

fun Usage?.plusLaunch(now: Long) = Usage((this?.decayed(now) ?: 0.0) + 1.0, now)

/** What home shows: pins first in their order, then automatic picks in the space left. */
fun topApps(pins: List<String>, auto: List<String>, installed: Set<String>): List<String> {
    val shown = pins.filter { it in installed }.distinct().take(MAX_PINS)
    val room = (AUTO_TARGET - shown.size).coerceAtLeast(0)
    return shown + auto.filter { it in installed && it !in shown }.distinct().take(room)
}

/**
 * The pins after the app at [from] is dragged to [to] on home, which shows [rows]. Everything above the
 * last pin becomes one too, so home stays exactly as you left it. Pins that aren't on home go to the end.
 */
fun movePin(rows: List<String>, pins: List<String>, from: Int, to: Int): List<String> {
    val next = rows.toMutableList().apply { add(to, removeAt(from)) }
    val fixed = next.take(next.indices.last { it == to || next[it] in pins } + 1)
    return fixed + pins.filter { it !in fixed }
}

/** Chosen at most daily by the caller, so rows never move around under your thumb. */
fun pickAuto(
    pins: List<String>, usage: Map<String, Usage>, defaults: List<String>,
    installed: Set<String>, now: Long, target: Int = AUTO_TARGET,
): List<String> {
    val used = usage.entries.sortedByDescending { it.value.decayed(now) }.map { it.key }
    return (used + defaults).distinct().filter { it in installed && it !in pins }.take(target)
}
