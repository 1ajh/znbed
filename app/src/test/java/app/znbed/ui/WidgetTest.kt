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

class WidgetTest : HomeTest() {
    // --- widgets ---

    /** A stand-in for Finch: two cells square, resizable both ways. */
    private fun finch(change: AppWidgetProviderInfo.() -> Unit = {}): AppWidgetProviderInfo {
        val d = home.resources.displayMetrics.density
        return AppWidgetProviderInfo().apply {
            provider = ComponentName("com.finch", "com.finch.Widget")
            minWidth = (110 * d).toInt(); minHeight = (110 * d).toInt()
            minResizeWidth = (60 * d).toInt(); minResizeHeight = (60 * d).toInt()
            resizeMode = AppWidgetProviderInfo.RESIZE_BOTH
            targetCellWidth = 2; targetCellHeight = 2
            org.robolectric.util.ReflectionHelpers.setField(this, "providerInfo", android.content.pm.ActivityInfo().apply {
                packageName = "com.finch"; name = "com.finch.Widget"
                applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = "com.finch"; uid = android.os.Process.myUid() }
            })
            change()
        }
    }

    private fun widgets() = shadowOf(AppWidgetManager.getInstance(home))

    private fun addFinch(info: AppWidgetProviderInfo = finch()) {
        widgets().addInstalledProvider(info)
        widgets().setAllowedToBindAppWidgets(true)
        home.addWidget(info)
        // Android asks once whether znbed may show widgets. Say yes, and bind it the way Android then does.
        shadowOf(home).nextStartedActivityForResult?.intent?.let { asked ->
            val id = asked.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1)
            AppWidgetManager.getInstance(home).bindAppWidgetIdIfAllowed(id, info.provider)
            shadowOf(home).receiveResult(asked, android.app.Activity.RESULT_OK, null)
        }
        idle(300)
    }

    private fun tiles() = app().config.tiles

    @Test fun aNewWidgetSitsLeftAtItsOwnSizeReadyToResize() {
        addFinch()
        val tile = tiles().single()
        assertTrue("made for as many cells across as down", tile.square)
        assertTrue(home.editing)
        home.shelf.frame(tile.id)!!.let { assertEquals("really square", it.width.toFloat(), it.height.toFloat(), 1f) }
        assertTrue(home.shelf.square(tile.id, false))
        idle(100)
        assertEquals(3, tiles().single().cols)
        val d = home.resources.displayMetrics.density
        val frame = home.shelf.frame(tile.id)!!
        val clock = (home.topRows.parent as ViewGroup).getChildAt(0)
        assertEquals("lines up with the clock", clock.paddingLeft, frame.left)
        // Drag the corner: wider and shorter. Then far past every limit.
        val at = IntArray(2).also(home.shelf::getLocationInWindow)
        fun drag(toX: Float, toY: Float) {
            touch(MotionEvent.ACTION_DOWN, at[0] + frame.right - 5f, at[1] + frame.bottom - 5f)
            touch(MotionEvent.ACTION_MOVE, at[0] + toX, at[1] + toY)
            touch(MotionEvent.ACTION_UP, at[0] + toX, at[1] + toY)
            idle(100)
        }
        drag(home.shelf.width - 20 * d, frame.top + 90 * d)
        assertEquals(6, tiles().single().cols)
        assertTrue(tiles().single().height in 80..96)
        val options = AppWidgetManager.getInstance(home).getAppWidgetOptions(tile.id)
        assertEquals("the widget is told its exact size", (frame.width / d).toInt(), options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH))
        assertEquals((frame.height / d).toInt(), options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT))
        drag(5000f, 5000f)
        assertTrue("stays in its space", frame.bottom <= home.shelf.height)
        drag(-500f, -500f)
        assertTrue(tiles().single().height >= 60)
        assertEquals(1f, frame.scaleX)
        assertEquals(emptySet<String>(), launched())
    }

    @Test fun aSquareStaysSquareWhileResizing() {
        addFinch(finch { targetCellHeight = 1 })
        val id = tiles().single().id
        assertTrue(!tiles().single().square)
        assertTrue(home.shelf.square(id, true))
        idle(100)
        val d = home.resources.displayMetrics.density
        val frame = home.shelf.frame(id)!!
        val at = IntArray(2).also(home.shelf::getLocationInWindow)
        for ((dx, dy) in listOf(60f to 0f, 0f to -80f, -900f to -900f, 3000f to 3000f)) {
            val x = at[0] + frame.right - 5f; val y = at[1] + frame.bottom - 5f
            val before = frame.width
            touch(MotionEvent.ACTION_DOWN, x, y)
            touch(MotionEvent.ACTION_MOVE, x + dx * d, y + dy * d)
            touch(MotionEvent.ACTION_UP, x + dx * d, y + dy * d)
            idle(100)
            assertEquals(frame.width.toFloat(), frame.height.toFloat(), 1f)
            assertTrue("it follows the finger", if (dx + dy > 0) frame.width > before else frame.width < before)
            assertTrue(frame.width >= 60 * d - 1 && frame.right <= home.shelf.width && frame.bottom <= home.shelf.height)
        }
        assertTrue(tiles().single().square)
    }

    /** Calm: one color, dimmer than text. Swapped: white paper turns dark. */
    @Test fun calmWidgetsHaveOneColor() {
        fun through(color: Int, ink: Int, flip: Boolean): Int {
            val b = android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888)
            Canvas(b).drawRect(0f, 0f, 1f, 1f, Paint().apply { this.color = color; colorFilter = ShelfView.calm(ink, flip) })
            return b.getPixel(0, 0)
        }
        fun red(c: Int) = android.graphics.Color.red(c)
        val green = through(0xFF7DB85C.toInt(), -1, false)
        assertEquals(red(green), android.graphics.Color.blue(green))
        assertEquals(217f, red(through(-1, -1, false)).toFloat(), 2f)
        assertEquals(0, red(through(0xFF000000.toInt(), -1, false)))
        assertTrue(red(through(-1, -1, true)) < 40)
        assertTrue(red(through(0xFF000000.toInt(), -1, true)) > 200)
        val sand = through(-1, 0xFFF3E2C3.toInt(), false)
        assertTrue("takes the text color", red(sand) > android.graphics.Color.blue(sand) + 20)
        assertEquals("see-through stays see-through", 0, android.graphics.Color.alpha(through(0, -1, true)))
    }

    @Test fun oneSwitchCalmsAllWidgetsAndNewOnes() {
        addFinch()
        val s = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        s.show(SettingsActivity.Page.ICONS)
        val found = ArrayList<View>()
        s.window.decorView.findViewsWithText(found, "Calm", View.FIND_VIEWS_WITH_TEXT)
        found.last { (it as android.widget.TextView).text.toString() == "Calm" }.performClick()
        assertTrue(app().config.look.calmWidgets && tiles().single().mono)
        assertEquals("icons are a separate choice", Icons.CALM, app().config.look.icons)
        shot("settings-icons", s.findViewById<ViewGroup>(android.R.id.content).getChildAt(0))
    }

    @Test fun removingAWidgetCanBeUndone() {
        addFinch()
        val tile = tiles().single()
        button("Remove").performClick()
        assertEquals(emptyList<Tile>(), tiles())
        button("Undo").performClick()
        assertEquals(listOf(tile), tiles())
        assertNotNull(home.shelf.frame(tile.id))
    }

    private fun button(text: String): View {
        fun all(v: View): List<View> = if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else listOf(v)
        return all(root).first { it is android.widget.TextView && it.text.toString() == text && it.isShown }
    }

    @Test fun aWidgetWithoutRoomIsRefusedBeforeAsking() {
        val d = home.resources.displayMetrics.density
        addFinch(finch { minHeight = (700 * d).toInt(); minResizeHeight = minHeight })
        assertEquals(emptyList<Tile>(), tiles())
        assertEquals(null, shadowOf(home).nextStartedActivityForResult)
        assertTrue(!home.editing)
    }

    @Test fun decliningAndroidsQuestionAddsNothing() {
        val info = finch()
        widgets().addInstalledProvider(info)
        widgets().setAllowedToBindAppWidgets(false)
        home.addWidget(info)
        val asked = shadowOf(home).nextStartedActivityForResult
        assertEquals(AppWidgetManager.ACTION_APPWIDGET_BIND, asked.intent.action)
        shadowOf(home).receiveResult(asked.intent, android.app.Activity.RESULT_CANCELED, null)
        assertEquals(emptyList<Tile>(), tiles())
    }

    @Test fun editingOnlyTouchesWidgets() {
        addFinch()
        home.topRows.getChildAt(0).performClick() // ends editing instead of opening the app
        assertTrue(!home.editing)
        assertEquals(emptySet<String>(), launched())
        assertEquals(View.VISIBLE, home.searchButton.visibility)
        assertEquals(View.VISIBLE, home.rail.visibility)
        (home.topRows.parent as View).performLongClick()
        assertTrue(home.editing)
        assertTrue("a second widget can be added", button("Add widget").isShown)
        controller.newIntent(Intent(Intent.ACTION_MAIN))
        assertTrue(!home.editing)
    }

    @Test fun batteryShowsInTheDateLine() {
        val sticky = Intent(Intent.ACTION_BATTERY_CHANGED).putExtra("level", 89).putExtra("scale", 100)
        @Suppress("DEPRECATION") home.sendBroadcast(sticky)
        idle(100)
        assertTrue(((home.topRows.parent as ViewGroup).getChildAt(1) as android.widget.TextView).text.endsWith("· 89%"))
    }

    /** Draws tiles with stand-in contents that report the size they were given. */
    @Test fun widgetScreens() {
        listOf(30).forEach { fakeIcons(it, Icons.CALM) }
        app().save(app().config.copy(pins = names.take(6).map(::key)))
        use(Look())
        val pane = home.topRows.parent as ViewGroup
        val at = pane.indexOfChild(home.shelf)
        val shelf = ShelfView(home, Style(home, Look())) { t ->
            object : View(home) {
                override fun onDraw(c: Canvas) {
                    val p = Paint(1)
                    c.drawColor(if (t.id == 1) 0xFF12235A.toInt() else 0xFF2E7D32.toInt())
                    p.color = 0xFFFFCC99.toInt(); c.drawCircle(width * .5f, height * .62f, minOf(width, height) * .22f, p)
                    p.color = -1; p.textSize = 34f
                    c.drawText("${(width / 3)} x ${(height / 3)}", 24f, 50f, p)
                }
            }
        }
        shelf.setPadding(home.shelf.paddingLeft, home.shelf.paddingTop, home.shelf.paddingRight, home.shelf.paddingBottom)
        val params = home.shelf.layoutParams
        pane.removeViewAt(at)
        pane.addView(shelf, at, params)
        shelf.submit(listOf(Tile(1, "p", 3, 142, square = true), Tile(2, "p", 3, 142, mono = true, card = true, pad = true, square = true)), Align.LEFT)
        shot("widgets")
        shelf.editing = true
        shelf.selected = 1
        shot("widgets-edit")
    }

    @Test fun editBarScreen() {
        addFinch()
        shot("edit-bar")
        val picker = Robolectric.buildActivity(WidgetPickerActivity::class.java).setup().get()
        Thread.sleep(500)
        idle(500)
        shot("picker", picker.findViewById<ViewGroup>(android.R.id.content).getChildAt(0))
    }
}
