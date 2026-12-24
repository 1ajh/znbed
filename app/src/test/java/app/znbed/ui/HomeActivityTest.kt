package app.znbed.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import app.znbed.ZnbedApp
import app.znbed.data.Config
import app.znbed.data.ConfigStore
import app.znbed.data.Fonts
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
        RuntimeEnvironment.getApplication().onCreate() // the app started before these files existed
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

    private fun app() = home.application as ZnbedApp
    private fun shownNames() = home.list.let { l -> (0 until l.childCount).map { l.getChildAt(it) as AppRow } }

    /** Rebuilds home with [look], the way returning from settings does. */
    private fun use(look: Look) {
        controller.pause().stop()
        app().save(app().config.copy(look = look))
        controller.start().resume()
        idle(1000)
    }

    private fun shot(name: String, view: View = root) {
        idle(500)
        val b = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(b).apply { drawColor(Color.BLACK) })
        File("build/screens").mkdirs()
        File("build/screens/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    /** Fake apps have no icons, so put plain discs where znbed caches real ones. */
    private fun fakeIcons(sizeDp: Int) {
        val px = (sizeDp * home.resources.displayMetrics.density).toInt()
        val dir = File(home.cacheDir, "icons").apply { mkdirs() }
        names.forEachIndexed { i, n ->
            val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
            val paint = android.graphics.Paint(1).apply { color = Color.HSVToColor(floatArrayOf(i * 45f, 0.5f, 0.8f)) }
            Canvas(b).drawCircle(px / 2f, px / 2f, px / 2f, paint)
            File(dir, Integer.toHexString(key(n).hashCode()) + "-1-$px.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    /** Eight pins, the biggest text, every font, with room taken by the system bars. */
    private fun assertHomeFits() {
        app().save(app().config.copy(pins = names.map(::key)))
        Fonts.groups.flatMap { it.second }.forEach { font ->
            use(Look(font = font.id, text = TextSize.LARGE, spacing = Spacing.ROOMY))
            root.setPadding(0, (28 * home.resources.displayMetrics.density).toInt(), 0, (48 * home.resources.displayMetrics.density).toInt())
            idle(100)
            assertEquals(8, home.topRows.childCount)
            val bar = home.searchButton.parent as View
            val pane = bar.parent as View
            assertTrue("${font.label}: search bar cut off", bar.bottom <= pane.height && bar.height > 0)
            assertTrue("${font.label}: apps overlap the clock", home.topRows.top >= (pane as ViewGroup).getChildAt(2).bottom)
        }
    }

    @Test fun eightPinsFit() = assertHomeFits()

    @Test @Robo(qualifiers = "w360dp-h640dp-xhdpi") fun eightPinsFitOnASmallPhone() = assertHomeFits()

    /** Renders the real views to app/build/screens for a look without a phone. */
    @Test fun screens() {
        val pins = names.take(6).map(::key)
        app().save(app().config.copy(pins = pins))
        listOf(30, 36).forEach(::fakeIcons)
        use(Look(railLeft = true))
        use(Look())
        shot("home")
        touch(MotionEvent.ACTION_DOWN, railX, root.height * 0.93f)
        shot("rail")
        touch(MotionEvent.ACTION_UP, railX, root.height * 0.93f)
        controller.newIntent(Intent(Intent.ACTION_MAIN))
        home.searchButton.performClick()
        idle(500)
        home.searchButton.performClick()
        home.query.setText("o")
        shot("search")
        use(Look(font = "itim", text = TextSize.LARGE, spacing = Spacing.COZY, railLeft = true))
        home.hide(key("Zoom"))
        shot("home-itim-left")
        val settings = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        val page = settings.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        shot("settings", page)
        ((page as ViewGroup).getChildAt(1) as android.widget.ScrollView).fullScroll(View.FOCUS_DOWN)
        shot("settings-fonts", page)
    }

    @Test fun everyBuiltInFontLoadsAndHasALicence() {
        val fonts = Fonts.groups.flatMap { it.second }.filter { it.id != Fonts.SYSTEM }
        assertEquals(18, fonts.size)
        fonts.forEach { assertTrue(it.label, Fonts.typeface(home, it.id) !== Typeface.DEFAULT) }
        assertEquals(18, Regex("SIL OPEN FONT LICENSE", RegexOption.IGNORE_CASE).findAll(Fonts.licences(home)).count().coerceAtMost(18))
        assertEquals(Typeface.DEFAULT, Fonts.typeface(home, "nope"))
        assertEquals(Typeface.DEFAULT, Fonts.typeface(home, "file:../config.json"))
    }

    @Test fun importTakesRealFontsAndRefusesJunk() {
        val resolver = shadowOf(home.contentResolver)
        val good = android.net.Uri.parse("content://files/1")
        val junk = android.net.Uri.parse("content://files/2")
        resolver.registerInputStream(good, home.assets.open("fonts/itim.ttf"))
        resolver.registerInputStream(junk, "not a font".byteInputStream())
        assertEquals(null, Fonts.import(home, junk))
        val font = Fonts.import(home, good)!!
        resolver.registerInputStream(good, home.assets.open("fonts/lora.ttf"))
        assertEquals(listOf(font), Fonts.imported(home)) // the junk left nothing behind
        assertTrue(Fonts.typeface(home, font.id) !== Typeface.DEFAULT)
        assertEquals("Imported 2", Fonts.import(home, good)!!.label) // same name never overwrites
    }

    @Test fun settingsApplyAndSurviveARestart() {
        val settings = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        val look = Look(font = "caveat", text = TextSize.SMALL, spacing = Spacing.ROOMY, railLeft = true, haptics = false)
        settings.set(look)
        launched() // waits for the save
        assertEquals(look, ConfigStore(home.filesDir).load().look)
    }

    @Test fun leftRailWorksAndTheRightEdgeStopsBeingARail() {
        use(Look(railLeft = true))
        touch(MotionEvent.ACTION_DOWN, railX, root.height * 0.9f)
        assertTrue(!home.rail.isHeld)
        touch(MotionEvent.ACTION_CANCEL, railX, root.height * 0.9f)
        touch(MotionEvent.ACTION_DOWN, 20f, root.height * 0.9f)
        assertTrue(home.rail.isHeld)
        touch(MotionEvent.ACTION_UP, 20f, root.height * 0.9f)
    }

    @Test fun chosenLetterIsInReachAndTheRestDim() {
        touch(MotionEvent.ACTION_DOWN, railX, root.height * 0.9f)
        idle(100)
        val letter = home.rail.selected!!
        val (chosen, others) = shownNames().partition { it.app!!.label.first() == letter }
        assertEquals(1, chosen.size)
        assertEquals(1f, chosen[0].alpha)
        assertTrue(others.isNotEmpty() && others.all { it.alpha < 1f })
        assertEquals(home.list.height * 0.45f, chosen[0].top.toFloat(), 4f)
        touch(MotionEvent.ACTION_UP, railX, root.height * 0.9f)
    }

    @Test fun bestSearchMatchIsNearestTheKeyboard() {
        home.searchButton.performClick()
        home.query.setText("o")
        idle(200)
        val best = (home.list.adapter as AppListAdapter).first()
        assertEquals(best, shownNames().maxByOrNull { it.top }!!.app)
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
        assertEquals("YouTube", (home.list.adapter as AppListAdapter).first()?.label)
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
