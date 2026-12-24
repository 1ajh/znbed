package app.znbed

import android.app.Application
import android.content.pm.LauncherApps
import android.util.Log
import app.znbed.data.AppSource
import app.znbed.data.Config
import app.znbed.data.ConfigStore
import app.znbed.data.IconStore
import app.znbed.data.Tidbits
import app.znbed.data.WeatherSource
import app.znbed.data.Widgets
import app.znbed.logic.AppEntry
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** The one owner of settings and the app list, shared by home and the settings screen. */
class ZnbedApp : Application() {
    val io: ExecutorService = Executors.newSingleThreadExecutor()
    val source by lazy { AppSource(this, io) }
    private val store by lazy { ConfigStore(filesDir) }
    val weather by lazy { WeatherSource(this) }
    val tidbits by lazy { Tidbits(this, io) }
    val widgets by lazy { Widgets(this) }
    private var icons: IconStore? = null

    /** A widget another app asked to add, on its way to home. */
    var offeredWidget: LauncherApps.PinItemRequest? = null

    /** Which tile of each stack is showing. */
    val fronts = HashMap<Int, Int>()

    @Volatile var installed: List<AppEntry> = emptyList()

    lateinit var config: Config
        private set

    override fun onCreate() {
        super.onCreate()
        config = store.load()
        installed = source.cached()
    }

    fun save(next: Config) {
        if (next == config) return
        config = next
        io.execute {
            try {
                store.save(next)
            } catch (e: IOException) {
                Log.w("znbed", "Couldn't save settings", e)
            }
        }
    }

    fun iconsAt(sizePx: Int, look: String): IconStore {
        icons?.let { if (it.sizePx == sizePx && it.look == look) return it else it.close() }
        return IconStore(this, source, sizePx, look) {
            installed.mapTo(HashSet()) { it.key.substringBefore('/') }
        }.also { icons = it }
    }

    /** The name shown for an app: yours if you renamed it, otherwise its own. */
    fun label(key: String) = config.names[key] ?: installed.firstOrNull { it.key == key }?.label.orEmpty()
}
