package app.znbed.ui

import android.content.Intent
import android.os.Process
import android.provider.AlarmClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.znbed.data.Backdrop
import app.znbed.data.Config
import app.znbed.data.Event
import app.znbed.data.Icons
import app.znbed.data.Ink
import app.znbed.data.Look
import app.znbed.data.SwipeDown
import app.znbed.data.Tidbits
import app.znbed.logic.*
import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import java.time.LocalDate
import java.time.ZoneId

class FeatureTest : HomeTest() {
    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    private fun text(root: View, s: String) = all(root).filterIsInstance<TextView>().first { it.text.toString() == s && it.isShown }
    private fun says(root: View, s: String) = all(root).first { it.contentDescription?.toString() == s }
    private fun drag(x1: Float, y1: Float, x2: Float, y2: Float) {
        touch(android.view.MotionEvent.ACTION_DOWN, x1, y1)
        for (i in 1..4) touch(android.view.MotionEvent.ACTION_MOVE, x1 + (x2 - x1) * i / 4, y1 + (y2 - y1) * i / 4)
        touch(android.view.MotionEvent.ACTION_UP, x2, y2)
        idle(400)
    }

    private fun center(id: Int): Pair<Float, Float> {
        val at = IntArray(2).also(home.shelf::getLocationInWindow)
        val f = home.shelf.frame(id)!!
        return at[0] + f.left + f.width / 2f to at[1] + f.top + f.height / 2f
    }

    // --- stacks ---

    @Test fun stackingLogic() {
        val a = Tile(1, "a", 2, 60); val b = Tile(2, "b", 3, 100); val c = Tile(3, "c", 6, 80)
        val two = stackOnto(listOf(a, b, c), 1, 2)
        assertEquals(listOf(2, 1, 3), two.map { it.id })
        assertEquals("both get the larger size", listOf(3 to 100, 3 to 100), two.take(2).map { it.cols to it.height })
        assertEquals("a stack takes one place", 100f + 8 + 80, wantedHeight(two, 300f, 8f))
        assertEquals(setOf(2, 3), placeTiles(two, 300f, 500f, 8f, Align.LEFT) { 40 }.keys)
        val three = stackOnto(two, 3, 1)
        assertEquals(1, units(three).size)
        assertEquals("stacking on itself changes nothing", three, stackOnto(three, 3, 1))
        assertEquals(listOf(0, 0), unstack(two, 1).take(2).map { it.stack })
        assertTrue("no stack of one is left behind", without(two, 2).all { it.stack == 0 })
        assertEquals(listOf(3, 2, 1), moveUnit(two, 3, -1).map { it.id })
        assertEquals("can't move past the end", two, moveUnit(two, 3, 1))
    }

    @Test fun swipingAStackSwitchesAndNeverOpensAnything() {
        home.addOwn(Own.WEATHER)
        home.addOwn(Own.NOTE)
        idle(300)
        text(root, "Stack").performClick()
        idle(300)
        assertEquals(1, units(app().config.tiles).size)
        text(root, "Done").performClick()
        assertTrue(home.shelf.frame(NOTE_ID)!!.isShown)
        val (x, y) = center(NOTE_ID)
        drag(x + 150, y, x - 150, y)
        assertTrue(home.shelf.frame(WEATHER_ID)!!.isShown)
        assertTrue(!home.shelf.frame(NOTE_ID)!!.isShown)
        assertNull("the swipe wasn't a tap", shadowOf(home).nextStartedActivity)
        drag(x - 150, y, x + 150, y)
        assertTrue(home.shelf.frame(NOTE_ID)!!.isShown)
        shot("stack")
        // Removing one leaves the other on its own.
        home.addOwn(Own.NOTE)
        text(root, "Remove").performClick()
        idle(300)
        assertEquals(listOf(WEATHER_ID to 0), app().config.tiles.map { it.id to it.stack })
        assertTrue(home.shelf.frame(WEATHER_ID)!!.isShown)
    }

    @Test fun draggingReorders() {
        home.addOwn(Own.WEATHER)
        home.addOwn(Own.NOTE)
        idle(300)
        val (x, y) = center(NOTE_ID)
        val (_, top) = center(WEATHER_ID)
        drag(x, y, x, top - 30)
        assertEquals(listOf(NOTE_ID, WEATHER_ID), app().config.tiles.map { it.id })
        assertEquals("it settles into place", 0f, home.shelf.frame(NOTE_ID)!!.translationY)
        text(root, "Done").performClick()
        val before = app().config.tiles
        val (nx, ny) = center(NOTE_ID)
        drag(nx, ny, nx, ny + 200)
        assertEquals("only while editing", before, app().config.tiles)
    }

    // --- own widgets ---

    @Test fun aNoteIsKept() {
        home.addOwn(Own.NOTE)
        text(root, "Done").performClick()
        app().save(app().config.copy(note = "Milk\nBring the charger"))
        use(Look())
        assertEquals("Milk\nBring the charger", all(root).filterIsInstance<NoteView>().single().text.toString())
        assertEquals(app().config, Config.fromJson(app().config.toJson()))
    }

    @Test fun eventsReadNaturally() {
        val zone = ZoneId.systemDefault()
        val noon = LocalDate.of(2026, 12, 24).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val h = 3_600_000L
        assertEquals("2:30 PM", whenText(home, noon + 5 * h / 2, false, noon))
        assertEquals("Now", whenText(home, noon - h, false, noon))
        assertEquals("Tomorrow 9:00 AM", whenText(home, noon + 21 * h, false, noon))
        assertEquals("Today", whenText(home, noon - 12 * h, true, noon))
        assertEquals("Sat", whenText(home, noon + 36 * h, true, noon))
        // Midnight in UTC is still that day where you are, on both sides of the world.
        val utc = LocalDate.of(2026, 12, 25).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
        for (z in listOf("America/Los_Angeles", "Pacific/Auckland", "Europe/Berlin").map(ZoneId::of))
            assertEquals(LocalDate.of(2026, 12, 25), java.time.Instant.ofEpochMilli(Tidbits.local(utc, true, z)).atZone(z).toLocalDate())
    }

    // --- pins, backup, shortcuts ---

    @Test fun pinsCanBeReordered() {
        val s = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        val content = s.findViewById<ViewGroup>(android.R.id.content)
        s.show(SettingsActivity.Page.PINS)
        says(content, "Move Discord up").performClick()
        assertEquals("an app that is away keeps its pin", listOf(key("Discord"), key("Firefox"), "com.gone/.Main#0"), app().config.pins)
        assertTrue("already first", !says(content, "Move Discord up").isEnabled)
        says(content, "Unpin Firefox").performClick()
        assertEquals(listOf(key("Discord"), "com.gone/.Main#0"), app().config.pins)
    }

    @Test fun fillingWithMostUsedIsOptional() {
        app().save(app().config.copy(auto = listOf(key("Zoom")), autoAt = System.currentTimeMillis()))
        use(Look())
        assertEquals(3, home.topRows.childCount)
        app().save(app().config.copy(fill = false))
        use(Look(bold = true))
        assertEquals(2, home.topRows.childCount)
    }

    @Test fun aBackupRestoresAndNonsenseIsRefused() {
        val full = app().config.copy(note = "hi", fill = false, tiles = listOf(Tile(NOTE_ID, "znbed", 6, 72, stack = 1), Tile(7, "com.x/.W", 6, 72, stack = 1)),
            look = Look(ink = Ink.MINT, backdrop = Backdrop.DIMMED, swipeDown = SwipeDown.SEARCH, events = true, alarm = false))
        assertEquals(full, Config.fromBackup(full.toJson()))
        val (kept, lost) = app().widgets.keepKnown(full)
        assertEquals(1, lost)
        assertEquals("a widget from another phone is dropped, and its stack with it", listOf(NOTE_ID to 0), kept.tiles.map { it.id to it.stack })
        for (bad in listOf("{}", "[]", "", "{\"version\":1}", "{\"look\":{}}", "hello"))
            assertThrows(JSONException::class.java) { Config.fromBackup(bad) }
    }

    @Test fun aBackupFileIsReadAndAsksFirst() {
        val s = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        val uri = android.net.Uri.parse("content://files/znbed.json")
        fun open(bytes: ByteArray) {
            org.robolectric.shadows.ShadowAlertDialog.reset()
            shadowOf(s.contentResolver).registerInputStream(uri, bytes.inputStream())
            s.import(uri)
            Thread.sleep(300)
            idle(50)
        }
        open(ByteArray(Config.MAX_BACKUP + 1) { ' '.code.toByte() })
        assertNull("too big", org.robolectric.shadows.ShadowAlertDialog.getLatestDialog())
        open(app().config.copy(note = "héllo " + "x".repeat(20_000)).toJson().toByteArray())
        assertEquals("nothing changes before you agree", "", app().config.note)
        (org.robolectric.shadows.ShadowAlertDialog.getLatestDialog() as android.app.AlertDialog).getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
        idle(50)
        assertTrue(app().config.note.startsWith("héllo xxx"))
    }

    @Test fun aboutLinksToTheSourceAndShowsLibraryLicences() {
        val s = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        s.show(SettingsActivity.Page.ABOUT)
        fun tap(text: String) {
            val found = ArrayList<android.view.View>()
            s.window.decorView.findViewsWithText(found, text, android.view.View.FIND_VIEWS_WITH_TEXT)
            var v: android.view.View? = found.single()
            while (v != null && !v.hasOnClickListeners()) v = v.parent as? android.view.View
            v!!.performClick()
            idle(50)
        }
        tap("Source code and licence")
        assertEquals("https://github.com/1ajh/znbed", shadowOf(s).nextStartedActivity.dataString)
        tap("Library licences")
        assertTrue(org.robolectric.shadows.ShadowAlertDialog.getLatestDialog().isShowing)
        assertTrue(s.assets.open("apache-2.0.txt").bufferedReader().readText().contains("Version 2.0, January 2004"))
    }

    @Test fun shortcutNamesSurviveOddIds() {
        val user = Process.myUserHandle()
        for (id in listOf("a", "https://x.com/a#b/c", "with space#0")) {
            val s = android.content.pm.ShortcutInfo.Builder(home, id).setShortLabel("x").setIntent(Intent("x")).build()
            val ref = app().source.shortcut(app().source.shortcutKey(s))!!
            assertEquals(id, ref.id)
            assertEquals(home.packageName, ref.pkg)
            assertEquals(user, ref.user)
        }
        assertNull(app().source.shortcut(key("Zoom")))
        assertNull(app().source.ref("shortcut:com.x/id#0"))
    }

    // --- home ---

    @Test fun tappingTheClockOpensAlarmsButNotFromTheRail() {
        val clock = (home.topRows.parent as ViewGroup).getChildAt(0)
        touch(android.view.MotionEvent.ACTION_DOWN, railX, railY(0.5f))
        clock.performClick()
        assertNull(shadowOf(home).nextStartedActivity)
        touch(android.view.MotionEvent.ACTION_UP, railX, railY(0.5f))
        idle(1000)
        clock.performClick()
        assertEquals(AlarmClock.ACTION_SHOW_ALARMS, shadowOf(home).nextStartedActivity.action)
    }

    @Test fun searchOffersTheWebOnlyWhenNoAppMatches() {
        home.searchButton.performClick()
        home.query.setText("fire")
        assertTrue(all(root).filterIsInstance<TextView>().none { it.isShown && it.text.startsWith("Search the web") })
        home.query.setText("weather oslo")
        idle(100)
        text(root, "Search the web for “weather oslo”").performClick()
        val sent = shadowOf(home).nextStartedActivity
        assertEquals(Intent.ACTION_WEB_SEARCH, sent.action)
        assertEquals("weather oslo", sent.getStringExtra("query"))
    }

    @Test fun otherAlphabetsGetTheirOwnLetters() {
        assertEquals('Я', sectionOf("Яндекс"))
        assertEquals('Ω', sectionOf("ωmega"))
        assertEquals('E', sectionOf("Écran"))
        assertEquals(OTHER, sectionOf("微信"))
        assertEquals(OTHER, sectionOf("1Password"))
        val sorted = sortApps(listOf("Яндекс", "Zoom", "1Password", "Apple").map { AppEntry(it, it, "") }).map { it.label }
        assertEquals(listOf("1Password", "Apple", "Zoom", "Яндекс"), sorted)
    }

    /** Some phones draw a bright rim around every icon. Only the symbol may be left. */
    @Test fun aRimAndPlateAreNotPartOfTheSymbol() {
        fun art(draw: (android.graphics.Canvas, Float, android.graphics.Paint) -> Unit) = object : android.graphics.drawable.Drawable() {
            override fun draw(c: android.graphics.Canvas) { c.save(); c.translate(bounds.left * 1f, bounds.top * 1f); draw(c, bounds.width() * 1f, android.graphics.Paint(1)); c.restore() }
            override fun setAlpha(a: Int) = Unit
            override fun setColorFilter(f: android.graphics.ColorFilter?) = Unit
            @Deprecated("") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
        }
        fun picture(radius: Float) = art { c, w, p ->
            p.color = 0xFF5865F2.toInt(); c.drawCircle(w / 2, w / 2, w * radius, p)
            p.color = -1; c.drawRect(w / 2 - w * radius * .4f, w / 2 - w * radius * .3f, w / 2 + w * radius * .4f, w / 2 + w * radius * .3f, p)
            p.style = android.graphics.Paint.Style.STROKE; p.strokeWidth = w * radius * .05f; c.drawCircle(w / 2, w / 2, w * radius * .97f, p)
        }
        val glass = art { c, w, p -> // a see-through symbol layer that brings its own plate and rim
            val r = w / 3f
            p.color = 0x4DFFFFFF; c.drawCircle(w / 2, w / 2, r, p)
            p.color = -1; c.drawRect(w / 2 - r * .4f, w / 2 - r * .3f, w / 2 + r * .4f, w / 2 + r * .3f, p)
            p.style = android.graphics.Paint.Style.STROKE; p.strokeWidth = r * .05f; c.drawCircle(w / 2, w / 2, r * .97f, p)
        }
        val clear = android.graphics.drawable.ColorDrawable(0)
        fun themed(radius: Float, plate: Int, square: Boolean) = art { c, w, p -> // what a half-installed icon theme leaves
            val r = w * radius
            val box = android.graphics.RectF(w / 2 - r, w / 2 - r, w / 2 + r, w / 2 + r)
            val corner = if (square) r * .5f else r
            p.color = plate; c.drawRoundRect(box, corner, corner, p)
            p.color = -1; c.drawRect(w / 2 - r * .4f, w / 2 - r * .3f, w / 2 + r * .4f, w / 2 + r * .3f, p)
            p.style = android.graphics.Paint.Style.STROKE; p.strokeWidth = r * .04f; box.inset(r * .02f, r * .02f); c.drawRoundRect(box, corner, corner, p)
        }
        val own = if (android.os.Build.VERSION.SDK_INT < 33) emptyMap() else listOf(.2f, .25f, .3f, .33f).flatMap { r ->
            listOf(0x4DFFFFFF, 0x26FFFFFF, 0).flatMap { plate -> listOf(true, false).map { sq ->
                "own symbol $r ${Integer.toHexString(plate)} $sq" to android.graphics.drawable.AdaptiveIconDrawable(clear, clear, themed(r, plate, sq)) } }
        }.toMap()
        val icons = own + mapOf<String, android.graphics.drawable.Drawable>(
            "small and old" to themed(.35f, 0x4DFFFFFF, false),
            "old" to picture(.5f),
            "layered" to android.graphics.drawable.AdaptiveIconDrawable(android.graphics.drawable.ColorDrawable(0xFF5865F2.toInt()), picture(1 / 3f)),
            "glass" to android.graphics.drawable.AdaptiveIconDrawable(clear, glass))
        for ((name, icon) in icons) {
            val b = app.znbed.data.Symbols.of(icon, 90)!!
            val alpha = { x: Int, y: Int -> android.graphics.Color.alpha(b.getPixel(x, y)) }
            val wide = (0 until 90).filter { alpha(it, 45) > 40 }
            val high = (0 until 90).filter { alpha(45, it) > 40 }
            assertTrue("$name is a rectangle again: ${wide.size} x ${high.size}", wide.size - high.size in 14..24)
            assertTrue("$name fills its space", wide.size in 70..82)
            assertEquals("$name has no plate", 0, alpha(45, high.first() - 4))
        }
    }

    @Test fun aSymbolThatIsARingStaysOne() {
        fun ring(thick: Float) = android.graphics.drawable.AdaptiveIconDrawable(android.graphics.drawable.ColorDrawable(0xFF224488.toInt()), object : android.graphics.drawable.Drawable() {
            override fun draw(c: android.graphics.Canvas) {
                val r = bounds.width() / 5f
                c.drawCircle(bounds.exactCenterX(), bounds.exactCenterY(), r, android.graphics.Paint(1).apply { color = -1; style = android.graphics.Paint.Style.STROKE; strokeWidth = r * thick })
            }
            override fun setAlpha(a: Int) = Unit
            override fun setColorFilter(f: android.graphics.ColorFilter?) = Unit
            @Deprecated("") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
        })
        for (thick in listOf(.12f, .3f)) {
            val b = app.znbed.data.Symbols.of(ring(thick), 90)!!
            assertTrue((0 until 90).count { android.graphics.Color.alpha(b.getPixel(it, 45)) > 40 } in 4..40)
            assertEquals(0, android.graphics.Color.alpha(b.getPixel(45, 45)))
        }
    }

    @Test fun slicesOfBackgroundAreNotPartOfTheSymbol() {
        fun icon(top: Boolean, bottom: Boolean) = android.graphics.drawable.AdaptiveIconDrawable(
            android.graphics.drawable.ColorDrawable(0xFF2255AA.toInt()), object : android.graphics.drawable.Drawable() {
                override fun draw(c: android.graphics.Canvas) {
                    val p = android.graphics.Paint(1).apply { color = -1 }
                    c.scale(bounds.width() / 270f, bounds.width() / 270f, 0f, 0f)
                    c.translate(bounds.left * 270f / bounds.width() + 45f, bounds.top * 270f / bounds.width() + 45f) // 0..180 is what shows
                    c.drawRect(65f, 60f, 115f, 120f, p)
                    if (top) c.drawRect(-45f, -45f, 225f, 30f, p)
                    if (bottom) c.drawRect(-45f, 150f, 225f, 225f, p)
                    if (top && bottom) for (x in listOf(12f, 166f)) c.drawRect(x, 80f, x + 2f, 82f, p)
                }
                override fun setAlpha(a: Int) = Unit
                override fun setColorFilter(f: android.graphics.ColorFilter?) = Unit
                @Deprecated("") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
            })
        fun rows(b: android.graphics.Bitmap) = (0 until 90).count { y -> android.graphics.Color.alpha(b.getPixel(45, y)) > 100 }
        val plain = rows(app.znbed.data.Symbols.of(icon(false, false), 90)!!)
        assertEquals(plain.toFloat(), rows(app.znbed.data.Symbols.of(icon(true, true), 90)!!).toFloat(), 2f)
        assertTrue("on one side it stays", rows(app.znbed.data.Symbols.of(icon(false, true), 90)!!) < plain)
    }

    @Test fun withoutASymbolTheDrawnIconComesBeforeTheLetter() {
        val plain = android.graphics.drawable.ColorDrawable(android.graphics.Color.RED)
        val drawn = app.znbed.data.LineIcons(home).draw(android.content.ComponentName("com.discord", "x"), 90)!!
        assertTrue(Icons.calm(plain, 90, "Discord") { drawn }.sameAs(Icons.bitmap(90) { it.drawBitmap(drawn, 0f, 0f, null) }))
        for (name in listOf("Amazon", "Mail", "Wallet", "Island", "8 Ball")) {
            val b = Icons.calm(plain, 90, name)
            val rows = (0 until 90).filter { y -> (0 until 90).any { x -> android.graphics.Color.alpha(b.getPixel(x, y)) > 128 } }
            assertTrue("$name is as tall as a symbol: ${rows.size}", rows.size in 50..64)
            assertEquals("and centered", 44.5f, (rows.first() + rows.last()) / 2f, 2f)
        }
    }

    // --- holding an app ---

    private fun rowNames() = (0 until home.topRows.childCount).map { (home.topRows.getChildAt(it) as AppRow).text.toString() }

    private fun rowAt(i: Int): Pair<Float, Float> {
        val at = IntArray(2)
        home.topRows.getChildAt(i).let { it.getLocationInWindow(at); return at[0] + 200f to at[1] + it.height / 2f }
    }

    private fun holdRow(i: Int): Pair<Float, Float> {
        val (x, y) = rowAt(i)
        touch(android.view.MotionEvent.ACTION_DOWN, x, y)
        idle(700)
        return x to y
    }

    @Test fun holdingAndDraggingReordersHome() {
        app().save(app().config.copy(pins = names.take(5).map(::key), fill = false))
        use(Look())
        val h = home.topRows.getChildAt(0).height
        val (x, y) = holdRow(3)
        assertTrue("the menu is there until you move", home.menu != null)
        for (step in 1..6) { touch(android.view.MotionEvent.ACTION_MOVE, x, y - step * h * 3f / 6); idle(20) }
        idle(200)
        shot("dragging")
        touch(android.view.MotionEvent.ACTION_UP, x, y - h * 3f)
        idle(300)
        val want = listOf("YouTube", "Firefox", "Discord", "TikTok", "Apple Music")
        assertEquals(want, rowNames())
        assertEquals(want.map(::key), app().config.pins)
        assertTrue("dragging never opens an app", launched().isEmpty())
        assertTrue((0 until 5).all { home.topRows.getChildAt(it).run { translationY == 0f && alpha == 1f } })
        text(root, "Undo").performClick()
        assertEquals(names.take(5), rowNames())
        // Taken over by something else half way: nothing changes.
        val (x2, y2) = holdRow(0)
        touch(android.view.MotionEvent.ACTION_MOVE, x2, y2 + h * 2)
        touch(android.view.MotionEvent.ACTION_CANCEL, x2, y2 + h * 2)
        idle(300)
        assertEquals(names.take(5), rowNames())
        // Far past the end stops at the end.
        val (x3, y3) = holdRow(0)
        touch(android.view.MotionEvent.ACTION_MOVE, x3, y3 + 5000)
        touch(android.view.MotionEvent.ACTION_UP, x3, y3 + 5000)
        idle(300)
        assertEquals("Firefox", rowNames().last())
    }

    @Test fun holdingWithoutMovingOnlyShowsTheMenu() {
        val before = app().config.pins
        val (x, y) = holdRow(0)
        touch(android.view.MotionEvent.ACTION_MOVE, x + 3, y + 3)
        touch(android.view.MotionEvent.ACTION_UP, x + 3, y + 3)
        idle(300)
        assertTrue(launched().isEmpty())
        assertEquals(before, app().config.pins)
        val menu = home.menu!!.view
        assertTrue("it fits", menu.width <= root.width && menu.height <= root.height / 2)
        for (s in listOf("Firefox", "Unpin", "Reorder", "Rename", "Hide", "App info")) text(menu, s)
        shot("menu", menu)
        (text(menu, "Reorder").parent as View).performClick()
        assertEquals("PINS", shadowOf(home).nextStartedActivity.getStringExtra(SettingsActivity.PAGE))
        // An ordinary tap still opens, and a quick swipe up is still search.
        idle(500)
        val (tx, ty) = rowAt(1)
        touch(android.view.MotionEvent.ACTION_DOWN, tx, ty); touch(android.view.MotionEvent.ACTION_UP, tx, ty)
        idle(100)
        drag(tx, ty, tx, ty - 600)
        assertEquals(HomeActivity.Mode.SEARCH, home.mode)
    }

    @Test fun letterHeightMovesTheLettersAndShowsInThePreview() {
        fun top(): Int { // first row of pixels with a letter in it
            val b = Icons.bitmap(home.rail.height) { home.rail.draw(it) }
            return (0 until b.height).first { y -> (0 until home.rail.width).any { x -> android.graphics.Color.alpha(b.getPixel(x, y)) > 128 } }
        }
        val normal = top()
        use(Look(railHeight = app.znbed.data.RailHeight.HIGH))
        assertEquals(68 * home.resources.displayMetrics.density, (normal - top()).toFloat(), 3f)
        val s = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        val content = s.findViewById<ViewGroup>(android.R.id.content)
        s.show(SettingsActivity.Page.LAYOUT)
        idle(100)
        val letters = all(content).filterIsInstance<TextView>().first { it.text.startsWith("★") }
        val high = letters.top
        shot("settings-layout-high", content.getChildAt(0))
        says(content, "Letter height: Normal").performClick()
        idle(100)
        assertTrue("$high ${letters.top}", letters.top > high + 30)
        says(content, "Vibration").performClick()
        assertTrue(!app().config.look.haptics)
        assertEquals("Off", says(content, "Vibration").stateDescription)
    }

    @Test fun lineIconsAreFoundByApp() {
        val lines = app.znbed.data.LineIcons(home)
        fun ink(pkg: String, activity: String = "x.Y") = lines.draw(android.content.ComponentName(pkg, activity), 90)?.let { b ->
            (0 until 8100).count { android.graphics.Color.alpha(b.getPixel(it % 90, it / 90)) > 128 }
        }
        val known = listOf("com.discord", "org.mozilla.firefox", "com.spotify.music", "com.google.android.youtube", "com.zhiliaoapp.musically",
            "com.apple.android.music", "com.soundcloud.android", "com.whatsapp", "com.samsung.android.dialer", "com.sec.android.app.camera", "com.google.android.apps.messaging")
        known.forEach { assertTrue("$it: ${ink(it)}", (ink(it) ?: 0) in 200..5000) }
        assertNull(ink("com.nobody.knows.this"))
        val sheet = object : View(home) {
            override fun onDraw(c: android.graphics.Canvas) = known.forEachIndexed { i, k -> c.drawBitmap(lines.draw(android.content.ComponentName(k, "x"), 90)!!, i * 110f + 10, 10f, null) }
        }.apply { layout(0, 0, known.size * 110, 110) }
        shot("line-icons", sheet)
        listOf(Icons.CALM, Icons.LINES).forEach { use(Look(icons = it)) }
    }

    @Test fun symbolsAreAllTheSameSize() {
        val sizes = listOf(12f, 25f, 40f).map { r ->
            val icon = android.graphics.drawable.AdaptiveIconDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.BLUE), object : android.graphics.drawable.Drawable() {
                override fun draw(c: android.graphics.Canvas) {
                    c.drawRect(bounds.exactCenterX() - bounds.width() * r / 200, bounds.exactCenterY() - bounds.width() * r / 200,
                        bounds.exactCenterX() + bounds.width() * r / 200, bounds.exactCenterY() + bounds.width() * r / 200, android.graphics.Paint().apply { color = -1 })
                }
                override fun setAlpha(a: Int) = Unit
                override fun setColorFilter(f: android.graphics.ColorFilter?) = Unit
                @Deprecated("") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
            })
            val b = app.znbed.data.Symbols.of(icon, 90)!!
            (0 until 90).count { android.graphics.Color.alpha(b.getPixel(it, 45)) > 128 }
        }
        assertTrue("$sizes", sizes.max() - sizes.min() <= 2)
    }

    @Test fun screens() {
        fakeIcons(30, Icons.CALM)
        val now = System.currentTimeMillis()
        app().save(app().config.copy(note = "Charger, passport\nCall the landlord", pins = names.take(6).map(::key)))
        use(Look(font = "nunito", ink = Ink.SAND))
        home.addOwn(Own.AGENDA)
        home.addOwn(Own.NOTE)
        idle(300)
        all(root).filterIsInstance<AgendaView>().single().show(listOf(
            Event(1, "Dentist", now + 3_600_000, now + 7_200_000, false), Event(2, "Grandma's birthday, bring the cake", now + 90_000_000, now + 91_000_000, true),
            Event(3, "Standup", now + 100_000_000, now + 101_000_000, false)), now, "")
        shot("own-edit")
        text(root, "Done").performClick()
        shot("own")
        assertNotEquals(0, home.shelf.childCount)
        val s = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        for (p in listOf(SettingsActivity.Page.MAIN, SettingsActivity.Page.COLOR, SettingsActivity.Page.HOME, SettingsActivity.Page.PINS, SettingsActivity.Page.BACKUP)) {
            s.show(p)
            shot("settings-${p.name.lowercase()}", s.findViewById<ViewGroup>(android.R.id.content).getChildAt(0))
        }
    }
}
