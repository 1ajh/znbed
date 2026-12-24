package app.znbed.data

import org.json.JSONException
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** Writes to a temp file, then swaps it in, so a crash mid-write never damages the old file. */
fun writeAtomically(file: File, text: String) {
    file.parentFile?.mkdirs()
    val tmp = File(file.path + ".tmp")
    tmp.outputStream().use {
        it.write(text.toByteArray())
        it.fd.sync()
    }
    Files.move(tmp.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
}

class ConfigStore(private val dir: File) {
    private val file = File(dir, "config.json")

    fun load(): Config {
        if (!file.exists()) return Config()
        return try {
            Config.fromJson(file.readText())
        } catch (_: JSONException) {
            // Keep the damaged file so nothing the user set is silently lost.
            Files.move(file.toPath(), File(dir, "config.bad.json").toPath(), REPLACE_EXISTING)
            Config()
        } catch (_: IOException) {
            Config()
        }
    }

    fun save(config: Config) = writeAtomically(file, config.toJson())
}
