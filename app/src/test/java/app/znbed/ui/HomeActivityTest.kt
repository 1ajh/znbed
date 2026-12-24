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

    /** A height on the letters: 0 is the top of the star, 1 the bottom of the last letter. */
    private fun railY(at: Float): Float {
        val d = home.resources.displayMetrics.density
        val box = railBox(home.rail.height.toFloat(), home.rail.letters.size, 26 * d, 72 * d)
        return box.top + box.row * home.rail.letters.size * at
    }

    @Test fun pinsShowInOrderWithoutMissingApps() {
        val rows = (0 until home.topRows.childCount).map { (home.topRows.getChildAt(it) as AppRow).text.toString() }
        assertEquals(listOf("Firefox", "Discord"), rows.take(2))
        assertEquals(listOf('★', '#', 'A', 'D', 'F', 'S', 'T', 'Y', 'Z'), home.rail.letters)
    }

    @Test fun fiftyRoughRailSlidesOpenNothing() {
        val random = Random(42)
        repeat(50) {
            touch(MotionEvent.ACTION_DOWN, railX, railY(random.nextFloat()))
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

    /** Loud sample icons: even ones offer their own symbol, odd ones only a full-color picture. */
    private fun sample(i: Int): Drawable {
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
    private fun fakeIcons(sizeDp: Int, look: String) {
        val px = (sizeDp * home.resources.displayMetrics.density).toInt()
        val dir = File(home.cacheDir, "icons").apply { mkdirs() }
        val style = Integer.toHexString("${look}null|${Icons.DRAWING}".hashCode())
        names.forEachIndexed { i, n ->
            val b = if (look == Icons.CALM) Icons.calm(sample(i), px, n) else Icons.original(sample(i), px)
            File(dir, Integer.toHexString(key(n).hashCode()) + "-1-$px-$style.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test fun calmIconsHaveNoColorAndOneShape() = names.indices.forEach { i ->
        val b = Icons.calm(sample(i), 90, "App")
        for (x in 0 until 90) for (y in 0 until 90) {
            val c = b.getPixel(x, y)
            assertTrue("color at $x,$y", maxOf(Color.red(c), Color.green(c), Color.blue(c)) - minOf(Color.red(c), Color.green(c), Color.blue(c)) <= 3)
        }
        assertEquals(0, Color.alpha(b.getPixel(2, 2)))
        assertEquals(255, Color.alpha(b.getPixel(45, 45)))
    }

    /** Whatever an app's icon looks like, its symbol must stand out from the dark disc. */
    @Test fun calmSymbolsAreAlwaysVisible() = listOf(Color.BLACK, Color.WHITE, Color.BLUE, Color.RED, Color.YELLOW).forEach { c ->
        val shape = android.graphics.drawable.InsetDrawable(ColorDrawable(c), 0.4f)
        val b = Icons.calm(AdaptiveIconDrawable(ColorDrawable(Color.GREEN), shape), 90, "App")
        assertTrue("symbol", Color.red(b.getPixel(45, 45)) > 180)
        assertTrue("disc", Color.red(b.getPixel(45, 8)) < 60)
        // Nothing to find in a plain color: its letter instead.
        val plain = Icons.calm(ColorDrawable(c), 90, "I")
        assertTrue("letter", Color.red(plain.getPixel(45, 45)) > 180)
        assertTrue("disc", Color.red(plain.getPixel(10, 45)) < 60)
    }

    @Test fun missingIconPackFallsBack() {
        assertEquals(null, IconPack.open(home, "com.gone.pack") { emptySet() })
        use(Look(icons = Icons.PACK + "com.gone.pack"))
        assertEquals(View.VISIBLE, home.topRows.visibility)
    }

    @Test fun iconPackListIsRead() {
        val xml = android.util.Xml.newPullParser().apply {
            setInput("""<resources><iconback img1="b1" img2="b2"/><iconmask img1="m"/><scale factor="0.7"/>
                <item component="ComponentInfo{com.firefox/com.firefox.Main}" drawable="fox"/>
                <item component="ComponentInfo{com.firefox/.Short}" drawable="fox2"/>
                <item component="ComponentInfo{com.other/.Main}" drawable="other"/>
                <item component="broken" drawable="x"/><item drawable="y"/></resources>""".reader())
        }
        val f = PackFilter.parse(xml) { it == "com.firefox" }
        assertEquals(mapOf(ComponentName("com.firefox", "com.firefox.Main") to "fox", ComponentName("com.firefox", "com.firefox.Short") to "fox2"), f.icons)
        assertEquals(listOf("b1", "b2"), f.backs)
        assertEquals(0.7f, f.scale)
    }

    /** A thumb swings in an arc: sliding up the whole strip it drifts well inward. */
    @Test fun aThumbArcReachesEveryLetter() {
        val d = home.resources.displayMetrics.density
        val seen = LinkedHashSet<Char?>()
        touch(MotionEvent.ACTION_DOWN, railX, railY(0.99f))
        for (step in 0..100) {
            val t = step / 100f
            touch(MotionEvent.ACTION_MOVE, railX - 100 * d * t * t, railY(0.99f - 0.98f * t))
            seen += home.rail.selected
        }
        assertEquals(home.rail.letters.reversed(), seen.toList())
        touch(MotionEvent.ACTION_UP, railX - 100 * d, railY(0.01f))
    }

    @Test fun screenReadersCanStepThroughLetters() {
        val rail = home.rail
        val info = rail.createAccessibilityNodeInfo()
        assertEquals("android.widget.SeekBar", info.className)
        assertEquals(8f, info.rangeInfo.max)
        assertTrue(rail.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null))
        assertEquals("Numbers and symbols", rail.stateDescription)
        assertEquals(HomeActivity.Mode.LIST, home.mode)
        assertTrue(rail.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null))
        assertEquals("A", rail.stateDescription)
        repeat(2) { rail.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, null) }
        assertEquals(HomeActivity.Mode.HOME, home.mode)
        assertTrue(!rail.blocksTaps)
    }

    /** Android's largest font setting on top of a big znbed one: nothing may be cut off. */
    @Test fun hugeSystemFontIsNotCutOff() {
        controller.pause().stop().destroy()
        RuntimeEnvironment.setFontScale(2f)
        controller = Robolectric.buildActivity(HomeActivity::class.java).setup()
        home = controller.get()
        assertHomeFits()
        touch(MotionEvent.ACTION_DOWN, railX, railY(0.5f))
        idle(200)
        shownNames().forEach { assertTrue(it.text.toString(), it.layout.height <= it.height) }
        touch(MotionEvent.ACTION_UP, railX, railY(0.5f))
        shot("huge-list")
        val settings = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        settings.show(SettingsActivity.Page.TEXT)
        shot("huge-settings", settings.findViewById<ViewGroup>(android.R.id.content).getChildAt(0))
    }

    /** Eight pins, the biggest text, every font, with room taken by the system bars. */
    private fun assertHomeFits() {
        app().save(app().config.copy(pins = names.map(::key)))
        Fonts.groups.flatMap { it.second }.forEach { font ->
            use(Look(font = font.id, text = TextSize.HUGE, spacing = Spacing.ROOMY, bold = true))
            root.setPadding(0, (28 * home.resources.displayMetrics.density).toInt(), 0, (48 * home.resources.displayMetrics.density).toInt())
            idle(100)
            assertEquals(8, home.topRows.childCount)
            shownPins().forEach { assertTrue("${font.label}: text cut off", it.layout.height <= it.height) }
            val bar = home.searchButton
            val pane = bar.parent as View
            assertTrue("${font.label}: search bar cut off", bar.bottom <= pane.height && bar.height > 0)
            assertTrue("${font.label}: apps overlap the clock", home.topRows.top >= (pane as ViewGroup).getChildAt(2).bottom)
        }
    }

    private fun shownPins() = (0 until 8).map { home.topRows.getChildAt(it) as AppRow }

    @Test fun eightPinsFit() = assertHomeFits()

    @Test @Robo(qualifiers = "w360dp-h640dp-xhdpi") fun eightPinsFitOnASmallPhone() = assertHomeFits()

    /** Renders the real views to app/build/screens for a look without a phone. */
    @Test fun screens() {
        val pins = names.take(6).map(::key)
        app().save(app().config.copy(pins = pins))
        listOf(30, 36).forEach { fakeIcons(it, Icons.CALM); fakeIcons(it, Icons.ORIGINAL) }
        use(Look(railLeft = true))
        use(Look())
        shot("home")
        touch(MotionEvent.ACTION_DOWN, railX, railY(0.85f))
        shot("rail")
        touch(MotionEvent.ACTION_UP, railX, railY(0.85f))
        controller.newIntent(Intent(Intent.ACTION_MAIN))
        home.searchButton.performClick()
        idle(500)
        home.searchButton.performClick()
        home.query.setText("o")
        shot("search")
        use(Look(font = "itim", text = TextSize.LARGE, spacing = Spacing.COZY, railLeft = true))
        home.hide(key("Zoom"))
        shot("home-itim-left")
        use(Look(icons = Icons.ORIGINAL))
        shot("home-original")
        use(Look(icons = Icons.NONE, contrast = true, bold = true, font = "nunito"))
        shot("home-none-bold")
        use(Look())
        app().save(app().config.copy(hidden = setOf(key("Zoom"))))
        val settings = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        SettingsActivity.Page.entries.forEach {
            settings.show(it)
            shot("settings-${it.name.lowercase()}", settings.findViewById<ViewGroup>(android.R.id.content).getChildAt(0))
        }
        shot("symbols", symbolSheet())
    }

    /** Hard cases side by side: original on top, calm below. */
    private fun symbolSheet(): View {
        fun art(draw: (Canvas, Float, Paint) -> Unit) = object : Drawable() {
            override fun draw(c: Canvas) {
                c.save(); c.translate(bounds.left.toFloat(), bounds.top.toFloat())
                draw(c, bounds.width().toFloat(), Paint(1)); c.restore()
            }
            override fun setAlpha(a: Int) = Unit
            override fun setColorFilter(f: android.graphics.ColorFilter?) = Unit
            @Deprecated("") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
        }
        val play = art { c, w, p ->
            p.color = Color.RED; c.drawRoundRect(w * .28f, w * .36f, w * .72f, w * .64f, w * .07f, w * .07f, p)
            p.color = Color.WHITE
            c.drawPath(android.graphics.Path().apply { moveTo(w * .45f, w * .43f); lineTo(w * .58f, w * .5f); lineTo(w * .45f, w * .57f); close() }, p)
        }
        val gradient = art { c, w, p ->
            p.shader = android.graphics.LinearGradient(0f, 0f, w, w, Color.MAGENTA, Color.YELLOW, android.graphics.Shader.TileMode.CLAMP); c.drawRect(0f, 0f, w, w, p)
        }
        val ring = art { c, w, p -> p.color = -1; p.style = Paint.Style.STROKE; p.strokeWidth = w * .04f; c.drawCircle(w / 2, w / 2, w * .16f, p) }
        val wheel = art { c, w, p ->
            listOf(Color.RED, 0xFFFFC107.toInt(), 0xFF34A853.toInt(), 0xFF4285F4.toInt()).forEachIndexed { i, k ->
                p.color = k; c.drawArc(w * .3f, w * .3f, w * .7f, w * .7f, i * 90f, 90f, true, p)
            }
        }
        val plateInFront = art { c, w, p -> p.color = 0xFF1B5E20.toInt(); c.drawRect(0f, 0f, w, w, p); p.color = -1; c.drawCircle(w / 2, w / 2, w * .15f, p) }
        val oldPlate = art { c, w, p ->
            p.color = 0xFF3F51B5.toInt(); c.drawRoundRect(0f, 0f, w, w, w * .2f, w * .2f, p); p.color = -1; c.drawRect(w * .3f, w * .3f, w * .7f, w * .7f, p)
        }
        val oldLoose = art { c, w, p -> p.color = 0xFF222222.toInt(); c.drawCircle(w / 2, w / 2, w * .3f, p) }
        val icons = listOf<Drawable>(
            AdaptiveIconDrawable(ColorDrawable(-1), play), AdaptiveIconDrawable(gradient, ring), AdaptiveIconDrawable(ColorDrawable(-1), wheel),
            AdaptiveIconDrawable(ColorDrawable(-1), plateInFront), AdaptiveIconDrawable(ColorDrawable(Color.BLACK), ring),
            oldPlate, oldLoose, gradient,
        )
        icons.dropLast(1).forEachIndexed { i, icon -> assertNotNull("no symbol in icon $i", app.znbed.data.Symbols.of(icon, 90)) }
        assertEquals("a plain gradient has no symbol", null, app.znbed.data.Symbols.of(icons.last(), 90))
        return object : View(home) {
            override fun onDraw(c: Canvas) = icons.forEachIndexed { i, icon ->
                c.drawBitmap(Icons.original(icon, 126), i * 140f + 7, 7f, null)
                c.drawBitmap(Icons.calm(icon, 126, "Gallery"), i * 140f + 7, 147f, null)
            }
        }.apply { layout(0, 0, 1120, 280) }
    }

    /** The menu leads to every page, and back returns one level at a time. */
    @Test fun settingsPagesNest() {
        val settings = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        fun texts(v: View): List<android.widget.TextView> =
            if (v is ViewGroup) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) } else listOfNotNull(v as? android.widget.TextView)
        fun tap(text: String) {
            var v: View = texts(settings.window.decorView).first { it.text.toString() == text && it.isShown }
            while (!v.hasOnClickListeners()) v = v.parent as View
            v.performClick()
        }
        @Suppress("DEPRECATION") fun back() = settings.onBackPressed()
        tap("Text"); assertEquals(SettingsActivity.Page.TEXT, settings.page)
        tap("Font"); assertEquals(SettingsActivity.Page.FONT, settings.page)
        back(); assertEquals(SettingsActivity.Page.TEXT, settings.page)
        tap("Huge"); assertEquals(TextSize.HUGE, app().config.look.text)
        back(); assertEquals(SettingsActivity.Page.MAIN, settings.page)
        assertTrue(texts(settings.window.decorView).any { it.text.toString() == "System · Huge" })
        listOf("Icons", "Layout and letters", "Apps", "About").forEach { tap(it); back(); assertEquals(SettingsActivity.Page.MAIN, settings.page) }
        app().save(app().config.copy(hidden = setOf(key("Zoom"))))
        tap("Apps"); tap("Hidden apps"); tap("Zoom")
        assertEquals(emptySet<String>(), app().config.hidden)
        repeat(2) { back() }
        assertTrue(!settings.isFinishing)
        back(); assertTrue(settings.isFinishing)
    }

    /** In line with the letters, below the last one, and never in the way of a slide. */
    @Test fun settingsButtonSitsUnderTheLastLetter() {
        listOf(false, true).forEach { left ->
            use(Look(railLeft = left))
            val b = home.settingsButton
            val d = home.resources.displayMetrics.density
            val center = if (left) LetterRailView.CENTER_DP * d else root.width - LetterRailView.CENTER_DP * d
            assertEquals(center, (b.left + b.right) / 2f, 2f)
            assertTrue(b.top >= railY(1f))
            assertTrue(b.width >= 48 * d - 1 && b.height >= 48 * d - 1)
            val x = if (left) 20f else railX
            touch(MotionEvent.ACTION_DOWN, x, railY(0.98f))
            assertTrue(home.rail.isHeld)
            assertEquals(View.GONE, b.visibility)
            touch(MotionEvent.ACTION_UP, x, b.top + 40f)
            assertEquals(null, shadowOf(home).nextStartedActivity)
            controller.newIntent(Intent(Intent.ACTION_MAIN))
            assertEquals(View.VISIBLE, b.visibility)
            idle(300)
            b.performClick()
            assertEquals(SettingsActivity::class.java.name, shadowOf(home).nextStartedActivity.component!!.className)
        }
    }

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
        assertEquals(3, tile.cols)
        assertEquals(144, tile.height)
        assertTrue(home.editing)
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
        shelf.submit(listOf(Tile(1, "p", 3, 144), Tile(2, "p", 3, 144, mono = true, card = true, pad = true)), Align.LEFT)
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
        touch(MotionEvent.ACTION_DOWN, railX, railY(0.9f))
        assertTrue(!home.rail.isHeld)
        touch(MotionEvent.ACTION_CANCEL, railX, railY(0.9f))
        touch(MotionEvent.ACTION_DOWN, 20f, railY(0.9f))
        assertTrue(home.rail.isHeld)
        touch(MotionEvent.ACTION_UP, 20f, railY(0.9f))
    }

    @Test fun chosenLetterIsInReachAndTheRestDim() {
        touch(MotionEvent.ACTION_DOWN, railX, railY(0.9f))
        idle(100)
        val letter = home.rail.selected!!
        val (chosen, others) = shownNames().partition { it.app!!.label.first() == letter }
        assertEquals(1, chosen.size)
        assertEquals(1f, chosen[0].alpha)
        assertTrue(others.isNotEmpty() && others.all { it.alpha < 1f })
        assertEquals(home.list.height * 0.45f, chosen[0].top.toFloat(), 4f)
        touch(MotionEvent.ACTION_UP, railX, railY(0.9f))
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
        touch(MotionEvent.ACTION_DOWN, railX, railY(0.8f))
        assertEquals(HomeActivity.Mode.LIST, home.mode)
        row.performClick()
        touch(MotionEvent.ACTION_UP, railX, railY(0.8f))
        idle(100)
        row.performClick()
        assertEquals(emptySet<String>(), launched())
        idle(100)
        row.performClick()
        assertEquals(setOf(key("Firefox")), launched())
    }

    @Test fun slidingInwardLocksTheLetter() {
        touch(MotionEvent.ACTION_DOWN, railX, railY(0.8f))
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
