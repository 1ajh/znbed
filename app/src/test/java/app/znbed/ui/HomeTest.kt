package app.znbed.ui

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.content.ComponentName
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.Typeface
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import app.znbed.ZnbedApp
import app.znbed.data.Config
import app.znbed.data.ConfigStore
import app.znbed.data.Fonts
import app.znbed.data.IconPack
import app.znbed.data.Icons
import app.znbed.data.PackFilter
import app.znbed.logic.Align
import app.znbed.logic.Tile
import app.znbed.logic.railBox
import app.znbed.data.Look
import app.znbed.data.Spacing
import app.znbed.data.TextSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config as Robo
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration
import kotlin.random.Random

/** A home screen with a few made-up apps. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Robo(qualifiers = "w384dp-h823dp-xxhdpi")
abstract class HomeTest {
    protected lateinit var controller: ActivityController<HomeActivity>
    protected lateinit var home: HomeActivity
    protected val root get() = home.rail.parent as View
    protected val names = listOf("Firefox", "Discord", "TikTok", "YouTube", "Apple Music", "SoundCloud", "Zoom", "1Password")
    protected fun key(name: String) = "com.${name.lowercase().replace(" ", "")}/.Main#0"

    @Before fun open() {
        val files = RuntimeEnvironment.getApplication().filesDir
        File(files, "apps.json").writeText(
            names.joinToString(",", "[", "]") { """{"k":"${key(it)}","l":"$it","v":"1"}""" },
        )
        ConfigStore(files).save(Config(pins = listOf(key("Firefox"), "com.gone/.Main#0", key("Discord"))))
        RuntimeEnvironment.getApplication().onCreate() // the app started before these files existed
        controller = Robolectric.buildActivity(HomeActivity::class.java).setup()
        home = controller.get()
        idle(1000)
    }

    protected fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    /** Robolectric ignores LauncherApps launches, so read the launch record znbed saves for each one. */
    protected fun launched(): Set<String> {
        Thread.sleep(300) // saved on a background thread
        return ConfigStore(home.filesDir).load().usage.keys
    }

    protected fun touch(action: Int, x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        MotionEvent.obtain(now, now, action, x, y, 0).also { root.dispatchTouchEvent(it); it.recycle() }
    }

    protected val railX get() = root.width - 20f

    /** A height on the letters: 0 is the top of the star, 1 the bottom of the last letter. */
    protected fun railY(at: Float): Float {
        val d = home.resources.displayMetrics.density
        val box = railBox(home.rail.height.toFloat(), home.rail.letters.size, 26 * d, 72 * d)
        return box.top + box.row * home.rail.letters.size * at
    }

    protected fun app() = home.application as ZnbedApp
    protected fun shownNames() = home.list.let { l -> (0 until l.childCount).map { l.getChildAt(it) as AppRow } }

    /** Rebuilds home with [look], the way returning from settings does. */
    protected fun use(look: Look) {
        controller.pause().stop()
        app().save(app().config.copy(look = look))
        controller.start().resume()
        idle(1000)
    }

    protected fun shot(name: String, view: View = root) {
        idle(500)
        val b = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(b).apply { drawColor(Color.BLACK) })
        File("build/screens").mkdirs()
        File("build/screens/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    /** Loud sample icons: even ones offer their own symbol, odd ones only a full-color picture. */
    protected fun sample(i: Int): Drawable {
        val loud = ColorDrawable(Color.HSVToColor(floatArrayOf(i * 45f, 1f, 1f)))
        val shape = object : Drawable() {
            override fun draw(c: Canvas) {
                val b = bounds; val r = b.width() / 6f
                val p = Paint(1).apply { color = shade }
                c.drawRoundRect(b.exactCenterX() - r, b.exactCenterY() - r, b.exactCenterX() + r, b.exactCenterY() + r, r / 2, r / 2, p)
            }
            var shade = Color.YELLOW
            override fun setTint(t: Int) { shade = t }
            override fun setAlpha(a: Int) = Unit
            override fun setColorFilter(f: android.graphics.ColorFilter?) = Unit
            @Deprecated("") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
        }
        return if (i % 2 == 0 && android.os.Build.VERSION.SDK_INT >= 33) AdaptiveIconDrawable(loud, shape, shape)
        else AdaptiveIconDrawable(loud, shape)
    }

    /** Fake apps have no icons, so put samples where znbed caches the ones it has drawn. */
    protected fun fakeIcons(sizeDp: Int, look: String) {
        val px = (sizeDp * home.resources.displayMetrics.density).toInt()
        val dir = File(home.cacheDir, "icons").apply { mkdirs() }
        val style = Integer.toHexString("${look}null|${Icons.DRAWING}".hashCode())
        names.forEachIndexed { i, n ->
            val b = if (look == Icons.CALM) Icons.calm(sample(i), px, n) else Icons.original(sample(i), px)
            File(dir, Integer.toHexString(key(n).hashCode()) + "-1-$px-$style.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
