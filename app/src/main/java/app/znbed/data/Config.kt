package app.znbed.data

import app.znbed.logic.Align
import app.znbed.logic.SHELF_COLUMNS
import app.znbed.logic.Tile
import app.znbed.logic.Usage
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Everything the user has set. Immutable: change it with copy(). */
data class Config(
    val pins: List<String> = emptyList(),
    val hidden: Set<String> = emptySet(),
    val names: Map<String, String> = emptyMap(),
    val usage: Map<String, Usage> = emptyMap(),
    val auto: List<String> = emptyList(),
    val autoAt: Long = 0,
    val look: Look = Look(),
    val tiles: List<Tile> = emptyList(),
    val tileAlign: Align = Align.LEFT,
    val weather: WeatherPrefs = WeatherPrefs(),
    val note: String = "",
    /** Whether home fills up with the apps you use most after your pins. */
    val fill: Boolean = true,
    /** Whether older widgets that are made to be square have been turned into squares. */
    val squared: Boolean = false,
) {
    fun toJson(): String = JSONObject()
        .put("version", 1)
        .put("pins", JSONArray(pins))
        .put("hidden", JSONArray(hidden.sorted()))
        .put("names", JSONObject(names))
        .put("usage", JSONObject().also { o ->
            usage.forEach { (k, u) -> o.put(k, JSONObject().put("score", u.score).put("at", u.at)) }
        })
        .put("auto", JSONArray(auto))
        .put("autoAt", autoAt)
        .put("look", look.toJson())
        .put("note", note)
        .put("fill", fill)
        .put("squared", squared)
        .put("weather", weather.toJson())
        .put("widgetAlign", tileAlign.name.lowercase())
        .put("widgets", JSONArray(tiles.map { t ->
            JSONObject().put("id", t.id).put("provider", t.provider).put("columns", t.cols).put("height", t.height)
                .put("mono", t.mono).put("card", t.card).put("round", t.round).put("padding", t.pad)
                .put("stack", t.stack).put("square", t.square).put("flip", t.flip)
        }))
        .toString(2)

    companion object {
        fun fromJson(text: String): Config {
            val o = JSONObject(text)
            return Config(
                pins = o.strings("pins"),
                hidden = o.strings("hidden").toSet(),
                names = o.optJSONObject("names")?.let { n -> n.keys().asSequence().associateWith(n::getString) }.orEmpty(),
                usage = o.optJSONObject("usage")?.let { u ->
                    u.keys().asSequence().associateWith { k ->
                        u.getJSONObject(k).let { Usage(it.getDouble("score"), it.getLong("at")) }
                    }
                }.orEmpty(),
                auto = o.strings("auto"),
                autoAt = o.optLong("autoAt"),
                look = Look.fromJson(o.optJSONObject("look")),
                note = o.optString("note"),
                fill = o.optBoolean("fill", true),
                squared = o.optBoolean("squared"),
                weather = WeatherPrefs.fromJson(o.optJSONObject("weather")),
                tileAlign = Align.entries.find { it.name.equals(o.optString("widgetAlign"), true) } ?: Align.LEFT,
                tiles = o.optJSONArray("widgets")?.let { a ->
                    List(a.length()) { i ->
                        val t = a.getJSONObject(i)
                        Tile(t.getInt("id"), t.optString("provider"), t.optInt("columns", 3).coerceIn(1, SHELF_COLUMNS),
                            t.optInt("height", 144).coerceIn(40, 1000), t.optBoolean("mono"), t.optBoolean("card"),
                            t.optBoolean("round", true), t.optBoolean("padding"), t.optInt("stack").coerceAtLeast(0), t.optBoolean("square"), t.optBoolean("flip"))
                    }.distinctBy { it.id }
                }.orEmpty(),
            )
        }

        const val MAX_BACKUP = 4 * 1024 * 1024

        /** Like [fromJson], but refuses JSON that isn't a znbed backup instead of resetting everything. */
        fun fromBackup(text: String): Config {
            val o = JSONObject(text)
            if (!o.has("version") || o.optJSONObject("look") == null || o.optJSONArray("pins") == null) throw JSONException("not a znbed backup")
            return fromJson(text)
        }

        private fun JSONObject.strings(name: String): List<String> =
            optJSONArray(name)?.let { a -> List(a.length(), a::getString) }.orEmpty()
    }
}
