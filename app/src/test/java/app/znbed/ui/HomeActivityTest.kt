package app.znbed.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import app.znbed.data.Config
import app.znbed.data.ConfigStore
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

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Robo(qualifiers = "w384dp-h823dp-xxhdpi")
class HomeActivityTest {
    private lateinit var controller: ActivityController<HomeActivity>
    private lateinit var home: HomeActivity
    private val root get() = home.rail.parent as View
    private val names = listOf("Firefox", "Discord", "TikTok", "YouTube", "Apple Music", "SoundCloud", "Zoom", "1Password")
    private fun key(name: String) = "com.${name.lowercase().replace(" ", "")}/.Main#0"

    @Before fun open() {
        val files = RuntimeEnvironment.getApplication().filesDir
        File(files, "apps.json").writeText(
            names.joinToString(",", "[", "]") { """{"k":"${key(it)}","l":"$it","v":"1"}""" },
        )
        ConfigStore(files).save(Config(pins = listOf(key("Firefox"), "com.gone/.Main#0", key("Discord"))))
        controller = Robolectric.buildActivity(HomeActivity::class.java).setup()
        home = controller.get()
        idle(1000)
    }

    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    /** Robolectric ignores LauncherApps launches, so read the launch record znbed saves for each one. */
    private fun launched(): Set<String> {
        Thread.sleep(300) // saved on a background thread
        return ConfigStore(home.filesDir).load().usage.keys
    }

    private fun touch(action: Int, x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        MotionEvent.obtain(now, now, action, x, y, 0).also { root.dispatchTouchEvent(it); it.recycle() }
    }

    private val railX get() = root.width - 20f

    @Test fun pinsShowInOrderWithoutMissingApps() {
        val rows = (0 until home.topRows.childCount).map { (home.topRows.getChildAt(it) as AppRow).text.toString() }
        assertEquals(listOf("Firefox", "Discord"), rows.take(2))
        assertEquals(listOf('★', '#', 'A', 'D', 'F', 'S', 'T', 'Y', 'Z'), home.rail.letters)
    }

    @Test fun fiftyRoughRailSlidesOpenNothing() {
        val random = Random(42)
        repeat(50) {
            touch(MotionEvent.ACTION_DOWN, railX, root.height * random.nextDouble(0.75, 0.95).toFloat())
            assertTrue(home.rail.isHeld)
            repeat(15) {
                touch(MotionEvent.ACTION_MOVE, root.width * random.nextFloat(), root.height * random.nextFloat())
                idle(8)
            }
            touch(MotionEvent.ACTION_UP, root.width * random.nextFloat(), root.height * random.nextFloat())
            idle(20)
        }
        assertEquals(emptySet<String>(), launched())
        idle(1000)
        // Control: the same setup does open an app for a real tap, so the check above means something.
        controller.newIntent(Intent(Intent.ACTION_MAIN))
        tapFirstPin()
        assertEquals(setOf(key("Firefox")), launched())
    }

    private fun tapFirstPin() {
        val at = IntArray(2).also(home.topRows.getChildAt(0)::getLocationInWindow)
        touch(MotionEvent.ACTION_DOWN, at[0] + 100f, at[1] + 40f)
        idle(50)
        touch(MotionEvent.ACTION_UP, at[0] + 100f, at[1] + 40f)
        idle(50)
    }

    /** Renders the real views to app/build/screens for a look without a phone. */
    @Test fun screens() {
        fun shot(name: String) {
            idle(500)
            val b = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(b).apply { drawColor(Color.BLACK) })
            File("build/screens").mkdirs()
            File("build/screens/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        shot("home")
        touch(MotionEvent.ACTION_DOWN, railX, root.height * 0.85f)
        shot("rail")
        touch(MotionEvent.ACTION_UP, railX, root.height * 0.85f)
        home.hide(key("Zoom"))
        controller.newIntent(Intent(Intent.ACTION_MAIN))
        shot("undo")
    }

    @Test fun tapsAreIgnoredWhileHeldAndJustAfter() {
        val row = home.topRows.getChildAt(0)
        touch(MotionEvent.ACTION_DOWN, railX, root.height * 0.8f)
        assertEquals(HomeActivity.Mode.LIST, home.mode)
        row.performClick()
        touch(MotionEvent.ACTION_UP, railX, root.height * 0.8f)
        idle(100)
        row.performClick()
        assertEquals(emptySet<String>(), launched())
        idle(100)
        row.performClick()
        assertEquals(setOf(key("Firefox")), launched())
    }

    @Test fun slidingInwardLocksTheLetter() {
        touch(MotionEvent.ACTION_DOWN, railX, root.height * 0.8f)
        val letter = home.rail.selected
        assertNotNull(letter)
        touch(MotionEvent.ACTION_MOVE, root.width * 0.4f, root.height * 0.5f)
        assertEquals(letter, home.rail.selected)
        touch(MotionEvent.ACTION_UP, root.width * 0.4f, root.height * 0.5f)
        assertEquals(HomeActivity.Mode.LIST, home.mode)
    }

    @Test fun swipeUpSearchesAndHomeClearsIt() {
        touch(MotionEvent.ACTION_DOWN, 300f, root.height * 0.8f)
        touch(MotionEvent.ACTION_MOVE, 300f, root.height * 0.5f)
        touch(MotionEvent.ACTION_UP, 300f, root.height * 0.5f)
        assertEquals(HomeActivity.Mode.SEARCH, home.mode)
        home.query.setText("tube")
        assertEquals("YouTube", (home.list.adapter as AppListAdapter).firstApp()?.label)
        assertEquals(1, home.list.adapter!!.itemCount)
        controller.newIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
        assertEquals(HomeActivity.Mode.HOME, home.mode)
        assertEquals("", home.query.text.toString())
        assertEquals(View.VISIBLE, home.rail.visibility)
    }

    @Test fun sidewaysMovementIsNotASwipe() {
        touch(MotionEvent.ACTION_DOWN, 300f, 900f)
        touch(MotionEvent.ACTION_MOVE, 700f, 750f)
        touch(MotionEvent.ACTION_UP, 700f, 750f)
        assertEquals(HomeActivity.Mode.HOME, home.mode)
    }

    @Test fun hidingRemovesTheAppAndItsLetter() {
        home.hide(key("Zoom"))
        assertTrue('Z' !in home.rail.letters)
    }
}
