package app.znbed.logic

private val gaps = Regex("[^\\p{L}\\p{N}]+")

/** Lower is better; null means no match. */
private fun rank(label: String, q: String): Int? {
    val name = normalize(label)
    if (name.startsWith(q)) return 0
    val words = name.split(gaps).filter { it.isNotEmpty() }
    return when {
        words.any { it.startsWith(q) } -> 1
        words.joinToString("") { it.take(1) }.startsWith(q) -> 2
        name.contains(q) -> 3
        else -> null
    }
}

/** [apps] must already be in list order; an empty query returns them unchanged. */
fun search(apps: List<AppEntry>, query: String, score: (String) -> Double): List<AppEntry> {
    val q = normalize(query)
    if (q.isEmpty()) return apps
    return apps.mapNotNull { app -> rank(app.label, q)?.let { it to app } }
        .sortedWith(compareBy<Pair<Int, AppEntry>> { it.first }.thenByDescending { score(it.second.key) })
        .map { it.second }
}
