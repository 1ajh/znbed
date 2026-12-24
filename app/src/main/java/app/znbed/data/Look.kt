package app.znbed.data

import org.json.JSONObject

enum class TextSize(val row: Float, val clock: Float) { SMALL(15f, 44f), MEDIUM(17f, 52f), LARGE(20f, 62f), HUGE(24f, 72f) }

/** Row and icon sizes in dp. 48dp is the smallest row that is still easy to hit. */
enum class Spacing(val row: Int, val icon: Int) { COMPACT(48, 30), COZY(54, 36), ROOMY(60, 42) }

/** Space in dp under the last letter. The settings button sits in it, so it is never less than 72. */
enum class RailHeight(val gap: Int) { MIDDLE(72), HIGH(140) }

/** One color for all text and calm icons. */
enum class Ink(val color: Int) {
    WHITE(-1), SAND(0xFFF3E2C3.toInt()), PEACH(0xFFFFCDB5.toInt()), ROSE(0xFFFFC2D4.toInt()),
    LILAC(0xFFDCCBFF.toInt()), SKY(0xFFBFE0FF.toInt()), MINT(0xFFBDF0D2.toInt()),
}

enum class Backdrop { BLACK, DIMMED, WALLPAPER }

enum class SwipeDown { NOTIFICATIONS, SEARCH, NOTHING }

data class Look(
    val font: String = Fonts.SYSTEM,
    val text: TextSize = TextSize.MEDIUM,
    val bold: Boolean = false,
    val contrast: Boolean = false,
    val spacing: Spacing = Spacing.COMPACT,
    val icons: String = Icons.CALM,
    val railLeft: Boolean = false,
    val railHeight: RailHeight = RailHeight.MIDDLE,
    val haptics: Boolean = true,
    val battery: Boolean = true,
    val alarm: Boolean = true,
    val events: Boolean = false,
    val ink: Ink = Ink.WHITE,
    val backdrop: Backdrop = Backdrop.BLACK,
    val swipeDown: SwipeDown = SwipeDown.NOTIFICATIONS,
    /** What new widgets start with; each one can differ. */
    val calmWidgets: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("font", font)
        .put("text", text.name.lowercase())
        .put("bold", bold)
        .put("contrast", if (contrast) "high" else "normal")
        .put("spacing", spacing.name.lowercase())
        .put("icons", icons)
        .put("rail", if (railLeft) "left" else "right")
        .put("railHeight", railHeight.name.lowercase())
        .put("haptics", haptics)
        .put("battery", battery)
        .put("alarm", alarm)
        .put("events", events)
        .put("ink", ink.name.lowercase())
        .put("background", backdrop.name.lowercase())
        .put("swipeDown", swipeDown.name.lowercase())
        .put("calmWidgets", calmWidgets)

    companion object {
        private inline fun <reified T : Enum<T>> JSONObject.pick(name: String, default: T): T =
            enumValues<T>().find { it.name.equals(optString(name), true) } ?: default

        /** Unknown values fall back to the default instead of losing the whole look. */
        fun fromJson(o: JSONObject?): Look = if (o == null) Look() else Look(
            font = o.optString("font", Fonts.SYSTEM),
            text = o.pick("text", TextSize.MEDIUM),
            bold = o.optBoolean("bold"),
            contrast = o.optString("contrast") == "high",
            spacing = o.pick("spacing", Spacing.COMPACT),
            icons = o.optString("icons", Icons.CALM),
            railLeft = o.optString("rail") == "left",
            railHeight = o.pick("railHeight", RailHeight.MIDDLE),
            haptics = o.optBoolean("haptics", true),
            battery = o.optBoolean("battery", true),
            alarm = o.optBoolean("alarm", true),
            events = o.optBoolean("events"),
            ink = o.pick("ink", Ink.WHITE),
            backdrop = o.pick("background", Backdrop.BLACK),
            swipeDown = o.pick("swipeDown", SwipeDown.NOTIFICATIONS),
            calmWidgets = o.optBoolean("calmWidgets"),
        )
    }
}
