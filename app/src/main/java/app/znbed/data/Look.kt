package app.znbed.data

import org.json.JSONObject

enum class TextSize(val row: Float, val clock: Float) { SMALL(15f, 44f), MEDIUM(17f, 52f), LARGE(20f, 62f) }

/** Row and icon sizes in dp. 48dp is the smallest row that is still easy to hit. */
enum class Spacing(val row: Int, val icon: Int) { COMPACT(48, 30), COZY(54, 36), ROOMY(60, 42) }

data class Look(
    val font: String = Fonts.SYSTEM,
    val text: TextSize = TextSize.MEDIUM,
    val spacing: Spacing = Spacing.COMPACT,
    val railLeft: Boolean = false,
    val haptics: Boolean = true,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("font", font)
        .put("text", text.name.lowercase())
        .put("spacing", spacing.name.lowercase())
        .put("rail", if (railLeft) "left" else "right")
        .put("haptics", haptics)

    companion object {
        /** Unknown values fall back to the default instead of losing the whole look. */
        fun fromJson(o: JSONObject?): Look = if (o == null) Look() else Look(
            font = o.optString("font", Fonts.SYSTEM),
            text = TextSize.entries.find { it.name.equals(o.optString("text"), true) } ?: TextSize.MEDIUM,
            spacing = Spacing.entries.find { it.name.equals(o.optString("spacing"), true) } ?: Spacing.COMPACT,
            railLeft = o.optString("rail") == "left",
            haptics = o.optBoolean("haptics", true),
        )
    }
}
