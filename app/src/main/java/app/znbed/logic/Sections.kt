package app.znbed.logic

import java.text.Normalizer

/** [iconVersion] changes whenever the app is updated, so cached icons are replaced. */
data class AppEntry(val key: String, val label: String, val iconVersion: String)

const val OTHER = '#'

private val marks = Regex("\\p{Mn}+")

fun normalize(s: String): String =
    Normalizer.normalize(s, Normalizer.Form.NFD).replace(marks, "").trim().lowercase()

/** Alphabets short enough for a strip of letters. */
private val alphabets = setOf(
    Character.UnicodeScript.LATIN, Character.UnicodeScript.CYRILLIC, Character.UnicodeScript.GREEK,
    Character.UnicodeScript.HEBREW, Character.UnicodeScript.ARABIC, Character.UnicodeScript.ARMENIAN, Character.UnicodeScript.GEORGIAN,
)

fun sectionOf(label: String): Char =
    normalize(label).firstOrNull()?.uppercaseChar()?.takeIf { it.isLetter() && Character.UnicodeScript.of(it.code) in alphabets } ?: OTHER

fun sortApps(apps: List<AppEntry>): List<AppEntry> =
    apps.map { Triple(sectionOf(it.label), normalize(it.label), it) }
        .sortedWith(compareBy({ it.first != OTHER }, { it.first }, { it.second }, { it.third.key }))
        .map { it.third }
