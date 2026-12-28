package app.znbed.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import app.znbed.R
import app.znbed.ZnbedApp
import app.znbed.data.Backdrop
import app.znbed.data.City
import app.znbed.data.Config
import app.znbed.data.FontChoice
import app.znbed.data.Fonts
import app.znbed.data.Icons
import app.znbed.data.Ink
import app.znbed.data.Look
import app.znbed.data.RailHeight
import app.znbed.data.Spacing
import app.znbed.data.SwipeDown
import app.znbed.data.TextSize
import app.znbed.data.WeatherAt
import app.znbed.data.WeatherPrefs
import app.znbed.logic.topApps
import org.json.JSONException
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/**
 * A short menu that says what is set now, with one page per topic. Pages that change the look
 * keep a live preview in view. The controls keep the system font, so no font choice can make
 * this screen hard to read.
 */
class SettingsActivity : Activity() {
    enum class Page(val title: Int, val parent: Page?, val previews: Boolean = false) {
        MAIN(R.string.settings, null),
        TEXT(R.string.text, MAIN, true),
        FONT(R.string.font, TEXT, true),
        ICONS(R.string.icons, MAIN, true),
        COLOR(R.string.color, TEXT, true),
        HOME(R.string.home_screen, MAIN),
        LAYOUT(R.string.layout, MAIN, true),
        WEATHER(R.string.weather, MAIN),
        APPS(R.string.apps, MAIN),
        PINS(R.string.home_apps, APPS),
        HIDDEN(R.string.hidden_apps, APPS),
        BACKUP(R.string.backup, MAIN),
        ABOUT(R.string.about, MAIN),
    }

    var page = Page.MAIN
        private set
    private val app get() = application as ZnbedApp
    private val look get() = app.config.look
    private lateinit var title: TextView
    private lateinit var previewBox: View
    private lateinit var preview: LinearLayout
    private lateinit var previewLetters: TextView
    private lateinit var scroll: ScrollView
    private lateinit var body: LinearLayout
    private val iconStyles = listOf(Icons.CALM, Icons.LINES, Icons.ORIGINAL, Icons.NONE)
    private val refreshers = ArrayList<() -> Unit>()

    private val density by lazy { resources.displayMetrics.density }
    private fun dp(v: Int) = (v * density).toInt()

    /** Only registered inside a page, so on the menu Android's own back animation still works. */
    private val goUp by lazy { OnBackInvokedCallback { up() } }
    private var handlesBack = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        page = Page.entries.find { it.name == (state?.getString(PAGE) ?: intent.getStringExtra(PAGE)) } ?: Page.MAIN
        preview = column()
        previewLetters = label(14f, "★\nA\nB\nC\n·\nZ").apply { gravity = Gravity.CENTER }
        previewBox = FrameLayout(this).apply {
            background = Style.rounded(context, 0xFF0C0C0C.toInt(), 20, 0xFF2A2A2A.toInt())
            setPadding(0, dp(8), 0, dp(8))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            addView(preview)
            addView(previewLetters, FrameLayout.LayoutParams(dp(Style.RAIL_DP), WRAP_CONTENT))
        }
        title = label(22f, "").apply { isAccessibilityHeading = true }
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_back)
                scaleType = ImageView.ScaleType.CENTER
                contentDescription = getString(R.string.back)
                Style.touchable(this)
                setOnClickListener { up() }
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(title)
        }
        body = column().apply {
            setPadding(dp(16), dp(12), dp(16), dp(24))
        }
        scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(body)
        }
        setContentView(column().apply {
            addView(header, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(dp(4), dp(4), dp(16), dp(4)) })
            addView(previewBox, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(dp(16), 0, dp(16), 0) })
            addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            setOnApplyWindowInsetsListener { v, insets ->
                val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(i.left, i.top, i.right, i.bottom)
                WindowInsets.CONSUMED
            }
        })
    }

    /** Every visit, so a pack you just installed is there when you come back. */
    override fun onStart() {
        super.onStart()
        val at = scroll.scrollY
        show(page)
        scroll.post { scroll.scrollTo(0, at) }
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString(PAGE, page.name)
    }

    private fun up() = page.parent?.let(::show) ?: finish()

    @Deprecated("Used on Android 12 only")
    @SuppressLint("MissingSuperCall", "GestureBackNavigation")
    override fun onBackPressed() = up()

    fun show(next: Page) {
        page = next
        title.setText(next.title)
        body.accessibilityPaneTitle = getString(next.title)
        previewBox.visibility = if (next.previews) View.VISIBLE else View.GONE
        refreshers.clear()
        body.removeAllViews()
        when (next) {
            Page.MAIN -> buildMain()
            Page.TEXT -> buildText()
            Page.FONT -> buildFonts()
            Page.ICONS -> buildIcons()
            Page.COLOR -> buildColors()
            Page.HOME -> buildHome()
            Page.PINS -> buildPins()
            Page.BACKUP -> buildBackup()
            Page.LAYOUT -> buildLayout()
            Page.WEATHER -> buildWeather()
            Page.APPS -> buildApps()
            Page.HIDDEN -> buildHidden()
            Page.ABOUT -> buildAbout()
        }
        scroll.scrollTo(0, 0)
        update()
        if (Build.VERSION.SDK_INT >= 33 && handlesBack != (next.parent != null)) {
            handlesBack = !handlesBack
            if (handlesBack) onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, goUp)
            else onBackInvokedDispatcher.unregisterOnBackInvokedCallback(goUp)
        }
    }

    // --- pages ---

    private fun buildMain() {
        row(Page.TEXT, "${fontName()} · ${getString(textSizes[look.text.ordinal])}")
        row(Page.ICONS, iconName())
        row(Page.LAYOUT, getString(R.string.layout_is, getString(spacings[look.spacing.ordinal]),
            getString(if (look.railLeft) R.string.left else R.string.right).lowercase()))
        row(Page.HOME, getString(R.string.home_screen_hint))
        row(Page.WEATHER, weatherName())
        row(getString(R.string.widgets), getString(R.string.widgets_hint)) {
            startActivity(Intent(this, HomeActivity::class.java).putExtra(HomeActivity.EDIT, true))
            finish()
        }
        row(Page.APPS, getString(R.string.apps_hint))
        row(Page.BACKUP, getString(R.string.backup_hint))
        row(Page.ABOUT, getString(R.string.version, version()))
    }

    private fun buildText() {
        row(Page.FONT, fontName())
        row(Page.COLOR, getString(inks[look.ink.ordinal]))
        segments(R.string.text_size, textSizes, { look.text.ordinal }) { set(look.copy(text = TextSize.entries[it])) }
        switch(R.string.bold, { look.bold }) { set(look.copy(bold = it)) }
        switch(R.string.high_contrast, { look.contrast }) { set(look.copy(contrast = it)) }
    }

    private fun buildFonts() {
        Fonts.groups.forEach { (name, choices) -> addGroup(name, choices.map(::fontTile)) }
        val import = tile(getString(R.string.import_font)).apply { setOnClickListener { pickFont() } }
        addGroup(getString(R.string.your_fonts), Fonts.imported(this).map(::fontTile) + import)
    }

    private fun buildIcons() {
        val packs = Icons.packs(this)
        if (packs.isEmpty()) note(R.string.no_packs) else addGroup(getString(R.string.icon_packs), packs.map { (id, name) ->
            tile(name).apply {
                setOnClickListener { set(look.copy(icons = id)) }
                refreshers += { mark(this, look.icons == id) }
            }
        })
        segments(R.string.style, listOf(R.string.calm, R.string.lines, R.string.original, R.string.none),
            { iconStyles.indexOf(look.icons) }) { set(look.copy(icons = iconStyles[it])) }
        segments(R.string.widget_colors, listOf(R.string.calm, R.string.original), { if (look.calmWidgets) 0 else 1 }) { at ->
            app.save(app.config.copy(tiles = app.config.tiles.map { it.copy(mono = at == 0, flip = it.flip && at == 0) }))
            set(look.copy(calmWidgets = at == 0))
        }
    }

    private fun buildLayout() {
        segments(R.string.spacing, spacings, { look.spacing.ordinal }) { set(look.copy(spacing = Spacing.entries[it])) }
        segments(R.string.letters_side, listOf(R.string.left, R.string.right),
            { if (look.railLeft) 0 else 1 }) { set(look.copy(railLeft = it == 0)) }
        segments(R.string.letters_height, listOf(R.string.normal, R.string.high),
            { look.railHeight.ordinal }) { set(look.copy(railHeight = RailHeight.entries[it])) }
        switch(R.string.vibration, { look.haptics }) { set(look.copy(haptics = it)) }
    }

    private fun buildColors() = addGroup(getString(R.string.color), Ink.entries.map { ink ->
        tile(getString(inks[ink.ordinal])).apply {
            setTextColor(ink.color)
            setOnClickListener { set(look.copy(ink = ink)) }
            refreshers += { mark(this, look.ink == ink) }
        }
    })

    private fun buildHome() {
        segments(R.string.background, listOf(R.string.black, R.string.dimmed, R.string.wallpaper),
            { look.backdrop.ordinal }) { set(look.copy(backdrop = Backdrop.entries[it])) }
        if (look.backdrop != Backdrop.BLACK) row(getString(R.string.change_wallpaper), null) {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), null))
        }
        switch(R.string.battery, { look.battery }) { set(look.copy(battery = it)) }
        switch(R.string.next_alarm, { look.alarm }) { set(look.copy(alarm = it)) }
        switch(R.string.next_event, { look.events }) {
            if (!it || app.tidbits.mayReadCalendar()) set(look.copy(events = it))
            else requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), CALENDAR)
        }
        segments(R.string.swipe_down, listOf(R.string.alerts, R.string.search, R.string.off),
            { look.swipeDown.ordinal }) { set(look.copy(swipeDown = SwipeDown.entries[it])) }
    }

    private fun buildPins() {
        val installed = app.installed.mapTo(HashSet()) { it.key }
        val pins = app.config.pins.filter { it in installed }
        note(if (pins.isEmpty()) R.string.no_pins else R.string.pins_hint)
        fun save(next: List<String>) {
            // Pins of apps that are only away for a moment stay, at the end.
            app.save(app.config.copy(pins = next + app.config.pins.filter { it !in installed }))
            val at = scroll.scrollY
            show(Page.PINS)
            scroll.post { scroll.scrollTo(0, at) }
        }
        pins.forEachIndexed { i, key ->
            val name = app.label(key)
            body.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(label(17f, name).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(dp(4), 0, 0, 0) },
                    LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                fun button(sign: String, says: Int, on: Boolean, action: () -> Unit) = addView(label(18f, sign).apply {
                    gravity = Gravity.CENTER
                    contentDescription = getString(says, name)
                    isEnabled = on
                    alpha = if (on) 1f else 0.25f
                    Style.touchable(this)
                    setOnClickListener { action() }
                }, LinearLayout.LayoutParams(dp(48), dp(52)))
                button("↑", R.string.move_up, i > 0) { save(pins.toMutableList().apply { add(i - 1, removeAt(i)) }) }
                button("↓", R.string.move_down, i < pins.lastIndex) { save(pins.toMutableList().apply { add(i + 1, removeAt(i)) }) }
                button("×", R.string.unpin_named, true) { save(pins - key) }
            })
        }
        switch(R.string.fill, { app.config.fill }) {
            app.save(app.config.copy(fill = it))
            update()
        }
    }

    private fun buildBackup() {
        note(R.string.backup_note)
        row(getString(R.string.export), null) {
            pick(Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json").putExtra(Intent.EXTRA_TITLE, "znbed.json"), EXPORT)
        }
        row(getString(R.string.import_settings), null) {
            pick(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "application/octet-stream", "text/plain")), IMPORT)
        }
    }

    private fun export(uri: Uri) = app.io.execute {
        val ok = try {
            contentResolver.openOutputStream(uri, "wt")?.use { it.write(app.config.toJson().toByteArray()) } != null
        } catch (e: IOException) {
            Log.w("znbed", "Export failed", e)
            false
        } catch (e: RuntimeException) { // whatever the other app's file provider throws
            Log.w("znbed", "Export failed", e)
            false
        }
        runOnUiThread { Toast.makeText(this, if (ok) R.string.exported else R.string.export_failed, Toast.LENGTH_LONG).show() }
    }

    internal fun import(uri: Uri) = app.io.execute {
        val next = try {
            contentResolver.openInputStream(uri)?.use { app.widgets.keepKnown(Config.fromBackup(readBackup(it))) }
        } catch (e: IOException) {
            Log.w("znbed", "Import failed", e)
            null
        } catch (e: JSONException) {
            Log.w("znbed", "Not a znbed file", e)
            null
        } catch (e: RuntimeException) {
            Log.w("znbed", "Import failed", e)
            null
        }
        runOnUiThread { if (!isDestroyed) confirmImport(next) }
    }

    /** Android 12 has no readNBytes. */
    private fun readBackup(from: InputStream): String {
        val out = ByteArrayOutputStream()
        val part = ByteArray(8192)
        while (true) {
            val n = from.read(part)
            if (n < 0) return out.toString("UTF-8")
            out.write(part, 0, n)
            if (out.size() > Config.MAX_BACKUP) throw IOException("too big for a backup")
        }
    }

    private fun confirmImport(found: Pair<Config, Int>?) {
        if (found == null) return Toast.makeText(this, R.string.import_settings_failed, Toast.LENGTH_LONG).show()
        val (next, lost) = found
        val extra = if (lost == 0) "" else "\n\n" + resources.getQuantityString(R.plurals.widgets_lost, lost, lost)
        AlertDialog.Builder(this).setTitle(R.string.import_settings).setMessage(getString(R.string.import_question) + extra)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.replace) { _, _ -> app.save(next); show(Page.MAIN) }.show()
    }

    private fun buildWeather() {
        note(R.string.weather_note)
        if (weather.at == WeatherAt.CITY) row(getString(R.string.city), weather.city) { askCity() }
        segments(R.string.show, listOf(R.string.off, R.string.my_area, R.string.city), { weather.at.ordinal }) {
            when (WeatherAt.entries[it]) {
                WeatherAt.OFF -> setWeather(weather.copy(at = WeatherAt.OFF))
                WeatherAt.HERE -> if (app.weather.mayLocate()) setWeather(weather.copy(at = WeatherAt.HERE))
                    else requestPermissions(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION), LOCATE)
                WeatherAt.CITY -> if (weather.city.isEmpty()) askCity() else setWeather(weather.copy(at = WeatherAt.CITY))
            }
        }
        segments(R.string.units, listOf(R.string.celsius, R.string.fahrenheit), { if (weather.fahrenheit) 1 else 0 }) {
            setWeather(weather.copy(fahrenheit = it == 1))
        }
    }

    private val weather get() = app.config.weather

    private fun weatherName() = when (weather.at) {
        WeatherAt.OFF -> getString(R.string.off)
        WeatherAt.HERE -> getString(R.string.my_area)
        WeatherAt.CITY -> weather.city
    }

    internal fun setWeather(next: WeatherPrefs) {
        app.save(app.config.copy(weather = next))
        show(Page.WEATHER)
    }

    override fun onRequestPermissionsResult(request: Int, names: Array<out String>, results: IntArray) {
        if (results.isEmpty()) return // interrupted: nothing was decided
        if (request == CALENDAR) {
            if (app.tidbits.mayReadCalendar()) set(look.copy(events = true))
            else Toast.makeText(this, R.string.calendar_denied, Toast.LENGTH_LONG).show()
        }
        if (request != LOCATE) return
        if (app.weather.mayLocate()) setWeather(weather.copy(at = WeatherAt.HERE))
        else Toast.makeText(this, R.string.location_denied, Toast.LENGTH_LONG).show()
    }

    private fun askCity() {
        val field = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            isSingleLine = true
            setHint(R.string.city)
        }
        val box = FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(field) }
        AlertDialog.Builder(this).setTitle(R.string.city).setView(box).setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.search) { _, _ ->
                val name = field.text.toString().trim()
                if (name.isNotEmpty()) app.weather.search(name) { found -> if (!isDestroyed) chooseCity(found) }
            }.show()
        field.requestFocus()
    }

    private fun chooseCity(found: List<City>?) {
        if (found.isNullOrEmpty()) {
            Toast.makeText(this, if (found == null) R.string.city_offline else R.string.city_unknown, Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this).setTitle(R.string.city)
            .setItems(found.map { "${it.name}, ${it.area}".trim(',', ' ') }.toTypedArray()) { _, i ->
                setWeather(weather.copy(at = WeatherAt.CITY, city = found[i].name, lat = found[i].lat, lon = found[i].lon))
            }.setNegativeButton(R.string.cancel, null).show()
    }

    private fun buildApps() {
        row(Page.PINS, getString(R.string.home_apps_hint))
        row(Page.HIDDEN, getString(R.string.hidden_count, hiddenKeys().size))
        row(getString(R.string.home_app), getString(R.string.home_app_hint)) { startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) }
    }

    private fun buildHidden() {
        val keys = hiddenKeys()
        note(if (keys.isEmpty()) R.string.no_hidden_apps else R.string.hidden_apps_hint)
        keys.forEach { key ->
            row(app.label(key), null, getString(R.string.show)) {
                app.save(app.config.copy(hidden = app.config.hidden - key))
                Toast.makeText(this, getString(R.string.shown_msg, app.label(key)), Toast.LENGTH_SHORT).show()
                show(Page.HIDDEN)
            }
        }
    }

    private fun buildAbout() {
        note(getString(R.string.version, version()))
        note(R.string.privacy_note)
        note(R.string.licence_note)
        row(getString(R.string.source_and_licence), null) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SOURCE)))
            } catch (_: android.content.ActivityNotFoundException) {
                Toast.makeText(this, SOURCE, Toast.LENGTH_LONG).show()
            }
        }
        row(getString(R.string.font_licences), null) { showLicences(R.string.font_licences, Fonts.licences(this)) }
        row(getString(R.string.library_licences), null) {
            showLicences(R.string.library_licences, getString(R.string.library_note) + "\n\n" +
                assets.open("apache-2.0.txt").bufferedReader().use { it.readText().trim() })
        }
    }

    // --- what is set now ---

    private val textSizes = listOf(R.string.small, R.string.medium, R.string.large, R.string.huge)
    private val inks = listOf(R.string.white, R.string.sand, R.string.peach, R.string.rose, R.string.lilac, R.string.sky, R.string.mint)
    private val spacings = listOf(R.string.compact, R.string.cozy, R.string.roomy)

    private fun fontName(): String {
        val known = Fonts.groups.flatMap { it.second } + Fonts.imported(this)
        return (known.find { it.id == look.font } ?: known[0]).label
    }

    private fun iconName() = when (look.icons) {
        Icons.ORIGINAL -> getString(R.string.original)
        Icons.LINES -> getString(R.string.lines)
        Icons.NONE -> getString(R.string.none)
        // A pack that was uninstalled is drawn as calm.
        else -> Icons.packs(this).find { it.first == look.icons }?.second ?: getString(R.string.calm)
    }

    private fun version() = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()

    private fun hiddenKeys() = app.installed.map { it.key }.filter { it in app.config.hidden }.sortedBy { app.label(it).lowercase() }

    fun set(next: Look) {
        val before = look.backdrop
        app.save(app.config.copy(look = next))
        if (page == Page.HOME && next.backdrop != before) show(page) else update()
    }

    private fun update() {
        refreshers.forEach { it() }
        // The preview stands on its own dark card, whatever home stands on.
        val style = Style(this, look.copy(backdrop = Backdrop.BLACK))
        val icons = app.iconsAt(style.icon, look.icons)
        previewLetters.typeface = style.typeface
        previewLetters.setTextColor(style.ink)
        (previewLetters.layoutParams as FrameLayout.LayoutParams).gravity =
            (if (page != Page.LAYOUT) Gravity.CENTER_VERTICAL else if (look.railHeight == RailHeight.HIGH) Gravity.TOP else Gravity.BOTTOM) or if (look.railLeft) Gravity.LEFT else Gravity.RIGHT
        previewLetters.requestLayout()
        preview.removeAllViews()
        preview.addView(style.clock(look.text.clock, "h:mm", "HH:mm").apply { setPadding(style.left, 0, 0, 0) })
        preview.addView(style.clock(15f, "EEE, MMM d", "EEE, MMM d").apply { setPadding(style.left, 0, 0, dp(4)) })
        val byKey = app.installed.filter { it.key !in app.config.hidden }.associateBy { it.key }
        topApps(app.config.pins, if (app.config.fill) app.config.auto else emptyList(), byKey.keys).ifEmpty { byKey.keys.toList() }.take(2).forEach { key ->
            val entry = byKey.getValue(key).copy(label = app.label(key))
            preview.addView(AppRow(this, icons, style).apply { bind(entry) })
        }
    }

    // --- fonts ---

    private fun addGroup(name: String, tiles: List<TextView>) {
        body.addView(label(13f, name).apply {
            setTextColor(FAINT)
            setPadding(dp(4), dp(14), 0, dp(6))
            isAccessibilityHeading = true
        })
        tiles.chunked(2).forEach { pair ->
            body.addView(LinearLayout(this).apply {
                isBaselineAligned = false // fonts have different baselines; line up the tiles instead
                pair.forEach { addView(it, cell()) }
                if (pair.size == 1) addView(View(context), cell())
            })
        }
    }

    private fun cell() = LinearLayout.LayoutParams(0, dp(48), 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }

    /** Each font's name is written in that font. */
    private fun fontTile(font: FontChoice) = tile(font.label).apply {
        typeface = Fonts.typeface(context, font.id)
        setOnClickListener { set(look.copy(font = font.id)) }
        refreshers += { mark(this, look.font == font.id) }
    }

    private fun pickFont() = pick(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
        .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("font/*", "application/x-font-ttf", "application/x-font-otf", "application/octet-stream")), PICK_FONT)

    private fun pick(intent: Intent, request: Int) = try {
        startActivityForResult(intent.addCategory(Intent.CATEGORY_OPENABLE), request)
    } catch (_: android.content.ActivityNotFoundException) {
        Toast.makeText(this, R.string.nothing_opens_this, Toast.LENGTH_LONG).show()
    }

    @Deprecated("The replacement needs another library")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        val uri = data?.data
        if (result != RESULT_OK || uri == null) return
        if (request == EXPORT) return export(uri)
        if (request == IMPORT) return import(uri)
        app.io.execute {
            val font = Fonts.import(app, uri)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (font == null) {
                    Toast.makeText(this, R.string.import_failed, Toast.LENGTH_LONG).show()
                } else {
                    set(look.copy(font = font.id))
                    show(page)
                }
            }
        }
    }

    private fun showLicences(title: Int, licences: String) {
        // The files are wrapped for a wide screen; let the phone wrap them instead.
        val flowing = licences.split(Regex("\\n\\s*\\n")).joinToString("\n\n") { it.trim().replace(Regex("\\s+"), " ") }
        val text = label(12f, flowing).apply { setPadding(dp(20), dp(12), dp(20), dp(12)) }
        AlertDialog.Builder(this).setTitle(title)
            .setView(ScrollView(this).apply { addView(text) }).setPositiveButton(R.string.close, null).show()
    }

    // --- pieces ---

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun label(sp: Float, value: String) = TextView(this).apply {
        text = value
        setTextColor(-1)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
    }

    private fun tile(value: String) = label(16f, value).apply {
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        setPadding(dp(6), 0, dp(6), 0)
        // Long names and big system text shrink to fit instead of being cut off.
        setAutoSizeTextTypeUniformWithConfiguration(8, 16, 1, TypedValue.COMPLEX_UNIT_SP)
        background = Style.rounded(context, Style.SURFACE, 14)
        Style.touchable(this)
    }

    private fun mark(view: TextView, chosen: Boolean) {
        view.isSelected = chosen // read out by screen readers
        view.background = Style.rounded(this, if (chosen) 0xFF333333.toInt() else Style.SURFACE, 14, if (chosen) -1 else 0)
    }

    private fun note(text: Int) = note(getString(text))

    private fun note(text: String) = body.addView(label(14f, text).apply {
        setTextColor(FAINT)
        setPadding(dp(4), dp(8), dp(4), dp(12))
    })

    private fun row(page: Page, now: String) = row(getString(page.title), now) { show(page) }

    /** A tappable line: what it is, and what it is set to now. */
    private fun row(name: String, now: String?, end: String = "›", action: () -> Unit) = body.addView(LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(if (now == null) 52 else 64)
        setPadding(dp(4), dp(8), dp(4), dp(8))
        Style.touchable(this)
        setOnClickListener { action() }
        addView(column().apply {
            addView(label(17f, name))
            if (now != null) addView(label(14f, now).apply { setTextColor(FAINT) })
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(label(if (end == "›") 20f else 14f, end).apply {
            setTextColor(FAINT)
            if (end == "›") importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
    })

    /** One line: what it is on the left, all the choices on the right. Big text gets two lines. */
    private fun segments(title: Int, choices: List<Int>, chosen: () -> Int, pick: (Int) -> Unit) {
        val buttons = LinearLayout(this).apply {
            isBaselineAligned = false
            background = Style.rounded(context, Style.SURFACE, 14)
        }
        choices.forEachIndexed { i, name ->
            buttons.addView(tile(getString(name)).apply {
                setPadding(dp(2), 0, dp(2), 0)
                setAutoSizeTextTypeUniformWithConfiguration(8, 14, 1, TypedValue.COMPLEX_UNIT_SP)
                contentDescription = "${getString(title)}: ${getString(name)}"
                setOnClickListener { pick(i) }
                refreshers += {
                    val on = chosen() == i
                    isSelected = on // read out by screen readers
                    setTextColor(if (on) -1 else FAINT)
                    background = if (on) Style.rounded(context, 0xFF4A4A4A.toInt(), 11) else null
                }
            }, LinearLayout.LayoutParams(0, dp(48), 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
        }
        val name = label(16f, getString(title)).apply { setPadding(dp(4), 0, 0, 0) }
        body.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
            if (resources.configuration.fontScale > 1.3f) {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.START
                addView(name)
                addView(buttons, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            } else {
                addView(name, LinearLayout.LayoutParams(dp(112), WRAP_CONTENT))
                addView(buttons, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            }
        })
    }

    /** One line that is on or off. The whole line switches it. */
    private fun switch(title: Int, isOn: () -> Boolean, turn: (Boolean) -> Unit) {
        val knob = Switch(this).apply {
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = ColorStateList(states, intArrayOf(-1, 0xFFB0B0B0.toInt()))
            trackTintList = ColorStateList(states, intArrayOf(0xFF8A8A8A.toInt(), 0xFF3A3A3A.toInt()))
        }
        val line = object : LinearLayout(this) {
            override fun getAccessibilityClassName(): CharSequence = Switch::class.java.name
        }
        body.addView(line.apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(58)
            setPadding(dp(4), 0, dp(4), 0)
            contentDescription = getString(title)
            Style.touchable(this)
            addView(label(16f, getString(title)), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(knob)
            setOnClickListener { turn(!isOn()) }
            refreshers += {
                knob.isChecked = isOn()
                stateDescription = getString(if (isOn()) R.string.on else R.string.off)
            }
        })
    }

    companion object {
        const val PAGE = "page"
        private const val SOURCE = "https://github.com/1ajh/znbed"
        private const val PICK_FONT = 1
        private const val LOCATE = 2
        private const val CALENDAR = 3
        private const val EXPORT = 4
        private const val IMPORT = 5
        private const val FAINT = 0xB3FFFFFF.toInt()
    }
}
