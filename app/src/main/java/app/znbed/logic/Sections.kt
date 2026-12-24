package app.znbed.logic

import java.text.Normalizer

/** [iconVersion] changes whenever the app is updated, so cached icons are replaced. */
data class AppEntry(val key: String, val label: String, val iconVersion: String)

const val OTHER = '#'

private val marks = Regex("\\p{Mn}+")

fun normalize(s: String): String =
    Normalizer.normalize(s, Normalizer.Form.NFD).replace(marks, "").trim().lowercase()

fun sectionOf(label: String): Char =
    normalize(label).firstOrNull()?.uppercaseChar()?.takeIf { it in 'A'..'Z' } ?: OTHER

fun sortApps(apps: List<AppEntry>): List<AppEntry> =
    apps.map { Triple(sectionOf(it.label), normalize(it.label), it) }
        .sortedWith(compareBy({ it.first }, { it.second }, { it.third.key }))
        .map { it.third }
