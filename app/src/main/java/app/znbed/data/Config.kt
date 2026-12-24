package app.znbed.data

import app.znbed.logic.Usage
import org.json.JSONArray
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
            )
        }

        private fun JSONObject.strings(name: String): List<String> =
            optJSONArray(name)?.let { a -> List(a.length(), a::getString) }.orEmpty()
    }
}
