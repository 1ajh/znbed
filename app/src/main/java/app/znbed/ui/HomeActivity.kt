package app.znbed.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.SearchManager
import android.app.role.RoleManager
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.LauncherApps
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.net.ConnectivityManager
import android.net.Network
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.provider.AlarmClock
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER
import android.view.accessibility.AccessibilityManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.znbed.R
import app.znbed.ZnbedApp
import app.znbed.data.Backdrop
import app.znbed.data.Config
import app.znbed.data.IconStore
import app.znbed.data.SwipeDown
import app.znbed.data.WeatherAt
import app.znbed.logic.AGENDA_ID
import app.znbed.logic.Align
import app.znbed.logic.AppEntry
import app.znbed.logic.MAX_PINS
import app.znbed.logic.SHELF_COLUMNS
import app.znbed.logic.WEATHER_ID
import app.znbed.logic.Tile
import app.znbed.logic.fitTile
import app.znbed.logic.movePin
import app.znbed.logic.pickAuto
import app.znbed.logic.plusLaunch
import app.znbed.logic.search
import app.znbed.logic.sectionOf
import app.znbed.logic.sectionTop
import app.znbed.logic.sortApps
import app.znbed.logic.stackOnto
import app.znbed.logic.topApps
import app.znbed.logic.unitOf
import app.znbed.logic.units
import app.znbed.logic.unstack
import app.znbed.logic.without

class HomeActivity : Activity(), AppActions {
    enum class Mode { HOME, LIST, SEARCH }

    var mode = Mode.HOME
        private set
    lateinit var rail: LetterRailView
        private set
    lateinit var list: RecyclerView
        private set
    lateinit var query: EditText
        private set
    lateinit var topRows: LinearLayout
        private set
    lateinit var searchButton: View
        private set
    lateinit var settingsButton: View
        private set

    private val app get() = application as ZnbedApp
    private val config get() = app.config
    private lateinit var style: Style
    private lateinit var icons: IconStore
    private lateinit var adapter: AppListAdapter
    private lateinit var layout: LinearLayoutManager
    private lateinit var homePane: HomePane
    private lateinit var listPane: LinearLayout
    private lateinit var setHome: TextView
    private lateinit var undoBar: LinearLayout
    private lateinit var undoText: TextView
    private lateinit var editBar: LinearLayout
    private lateinit var dateLine: TextClock
    lateinit var weatherLine: TextView
        private set
    private var weatherTile: WeatherView? = null
    private var agendaTile: AgendaView? = null
    private var noteTile: NoteView? = null
    private lateinit var nextLine: TextView
    private lateinit var webSearch: TextView
    lateinit var shelf: ShelfView
        private set
    var editing = false
        private set
    private var editWhenReady = false
    internal var menu: AppMenu? = null
        private set
    private lateinit var drag: RowDrag
    private var justStacked = false
    private var pending: AppWidgetProviderInfo? = null
    private var pendingId = 0
    private var pendingOffer: LauncherApps.PinItemRequest? = null

    private var visible: List<AppEntry> = emptyList() // renamed, without hidden apps, in list order
    private var defaults: List<String> = emptyList()
    private var undo: (() -> Unit)? = null

    private fun dp(v: Int) = style.dp(v)

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        rebuild()
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { show(Mode.HOME) }
        }
    }

    /** Builds every view for the current look. Runs at start and after the look changes. */
    private fun rebuild() {
        style = Style(this, config.look)
        icons = app.iconsAt(style.icon, style.look.icons)
        mode = Mode.HOME
        editing = false
        weatherTile = null
        agendaTile = null
        noteTile = null
        // See-through windows must say so, or Android leaves old frames behind new ones.
        window.setFormat(if (style.look.backdrop == Backdrop.BLACK) PixelFormat.OPAQUE else PixelFormat.TRANSLUCENT)
        window.setBackgroundDrawable(ColorDrawable(style.scrim))
        if (style.look.backdrop == Backdrop.BLACK) window.clearFlags(FLAG_SHOW_WALLPAPER) else window.addFlags(FLAG_SHOW_WALLPAPER)
        setContentView(build())
        render()
        // After the first frame, lay the list out invisibly so the first rail slide is already smooth.
        list.post {
            if (mode == Mode.HOME) listPane.visibility = View.INVISIBLE
            preload()
            squareUp()
            // Asking Android which widgets it holds is slow, so not before home is on screen.
            app.io.execute {
                val held = app.widgets.held()
                runOnUiThread { app.widgets.free(held.filter { id -> id != pendingId && id !in removed && config.tiles.none { it.id == id } }) }
            }
        }
    }

    /** Once: widgets added before there were squares, but made to be one, stop floating in a wider tile. */
    private fun squareUp() {
        if (config.squared) return
        app.save(config.copy(squared = true))
        config.tiles.filter { it.id > 0 && !it.square && it.stack == 0 }.forEach { tile ->
            val info = app.widgets.info(tile.id) ?: return@forEach
            if (info.targetCellWidth > 0 && info.targetCellWidth == info.targetCellHeight) shelf.square(tile.id, true)
        }
    }

    private fun preload() {
        if (style.showsIcons) icons.preload(visible)
    }

    override fun onStart() {
        super.onStart()
        if (style.look != config.look) rebuild() else render()
        app.widgets.start()
        if (style.look.battery) registerReceiver(battery, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        // Also fires right away if there is a connection, so this is the first refresh too.
        if (config.weather.at != WeatherAt.OFF) {
            getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(online, Handler(Looper.getMainLooper()))
            listening = true
        }
        app.source.onPackagesChanged = ::refresh
        app.source.start()
        refresh()
        app.tidbits.refresh(style.look.alarm, wantsEvents()) { if (!isDestroyed) renderNext() }
        val held = getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_HOME)
        setHome.visibility = if (held) View.GONE else View.VISIBLE
    }

    override fun onStop() {
        app.source.stop()
        app.widgets.stop()
        if (listening) getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(online)
        listening = false
        if (style.look.battery) unregisterReceiver(battery)
        menu?.dismiss()
        menu = null
        hideUndo()
        show(Mode.HOME) // coming back always lands on the same view
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        show(Mode.HOME)
        editWhenReady = intent.getBooleanExtra(EDIT, false)
    }

    override fun onResume() {
        super.onResume()
        if (editWhenReady) edit(null)
        editWhenReady = false
        app.offeredWidget?.let { offer ->
            app.offeredWidget = null
            offer.getAppWidgetProviderInfo(this)?.let { info -> shelf.post { addWidget(info, offer) } }
        }
    }

    private fun wantsEvents() = style.look.events || config.tiles.any { it.id == AGENDA_ID }

    /** Your next alarm and event, if they are within a day. */
    private fun renderNext() {
        val now = System.currentTimeMillis()
        val soon = now + DAY_MS
        val alarm = app.tidbits.alarm?.takeIf { style.look.alarm && it in now..soon }
            ?.let { getString(R.string.alarm_at, whenText(this, it, false, now)) }
        val event = app.tidbits.events.firstOrNull { it.begin < soon }
            ?.takeIf { style.look.events && config.tiles.none { t -> t.id == AGENDA_ID } }
            ?.let { "${whenText(this, it.begin, it.allDay, now)} ${it.title.ifBlank { getString(R.string.untitled) }}" }
        nextLine.text = listOfNotNull(event, alarm).joinToString(" · ")
        nextLine.visibility = if (nextLine.text.isEmpty()) View.GONE else View.VISIBLE
        agendaTile?.show(app.tidbits.events, now, getString(if (app.tidbits.mayReadCalendar()) R.string.nothing_planned else R.string.agenda_setup))
    }

    /** Arrives with the current level straight away, then only when it changes. */
    private val battery = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            if (level < 0 || scale <= 0) return
            val format = "$DATE '· ${level * 100 / scale}%'"
            dateLine.format12Hour = format
            dateLine.format24Hour = format
            refreshWeather() // a cheap moment to notice that an hour has passed
        }
    }

    private var listening = false
    private val online = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            app.weather.connected(network.networkHandle)
            refreshWeather()
        }
    }

    private fun refreshWeather() {
        renderWeather()
        app.weather.refresh(config.weather) { if (!isDestroyed) renderWeather() }
    }

    private fun renderWeather() {
        val prefs = config.weather
        val now = app.weather.now()
        val w = app.weather.current(prefs)
        val hint = getString(when {
            prefs.at == WeatherAt.OFF -> R.string.weather_setup
            prefs.at == WeatherAt.HERE && !app.weather.mayLocate() -> R.string.weather_no_location
            else -> R.string.weather_waiting
        })
        // The widget already says it.
        weatherLine.visibility = if (prefs.at == WeatherAt.OFF || config.tiles.any { it.id == WEATHER_ID }) View.GONE else View.VISIBLE
        weatherLine.text = w?.let { weatherLine(this, it, now, prefs.fahrenheit) } ?: hint
        weatherLine.setTextColor(if (w == null) style.faint else style.ink)
        weatherTile?.show(w, now, prefs.fahrenheit, hint)
    }

    @Deprecated("Used on Android 12 only")
    @SuppressLint("MissingSuperCall", "GestureBackNavigation")
    override fun onBackPressed() = show(Mode.HOME)

    // --- state ---

    private fun refresh() = app.source.refresh { apps, fallback ->
        val changed = apps != app.installed
        app.installed = apps
        defaults = fallback
        refreshAuto()
        if (!isDestroyed) {
            render()
            if (changed) preload()
        }
    }

    /** At most once a day, or when a pick was uninstalled, so rows stay where you expect them. */
    private fun refreshAuto() {
        val now = System.currentTimeMillis()
        val keys = shownKeys()
        val stale = now - config.autoAt !in 0..DAY_MS || config.auto.isEmpty() || config.auto.any { it !in keys }
        if (stale) app.save(config.copy(auto = pickAuto(config.pins, config.usage, defaults, keys, now), autoAt = now))
    }

    private fun shownKeys() = app.installed.mapTo(HashSet()) { it.key }.apply { removeAll(config.hidden) }

    private fun change(next: Config, message: String) {
        val before = config
        app.save(next)
        render()
        undoText.text = message
        undoBar.visibility = View.VISIBLE
        undo = {
            app.save(config.copy(pins = before.pins, hidden = before.hidden, names = before.names, tiles = before.tiles))
            render()
        }
        undoBar.removeCallbacks(hideUndoLater)
        // People who need longer to read or reach can ask Android for more time.
        val time = getSystemService(AccessibilityManager::class.java).getRecommendedTimeoutMillis(
            6000, AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_CONTROLS,
        )
        undoBar.postDelayed(hideUndoLater, time.toLong())
    }

    private val removed = ArrayList<Int>()
    private val hideUndoLater = Runnable { hideUndo() }
    private fun hideUndo() {
        undo = null
        undoBar.visibility = View.GONE
        // A removed widget is only let go once it can't be undone any more.
        app.widgets.free(removed.filter { id -> config.tiles.none { it.id == id } })
        removed.clear()
    }

    private fun render() {
        visible = sortApps(
            app.installed.filter { it.key !in config.hidden }.map { a -> config.names[a.key]?.let { a.copy(label = it) } ?: a },
        )
        rail.letters = listOf(HOME_LETTER) + visible.map { sectionOf(it.label) }.distinct()
        renderTop()
        renderList()
        shelf.submit(config.tiles, config.tileAlign)
        noteTile?.show(config.note)
        renderNext()
        renderWeather()
    }

    private fun topKeys(): List<String> =
        topApps(config.pins, if (config.fill) config.auto else emptyList(), visible.mapTo(HashSet()) { it.key })

    private fun renderTop() {
        if (drag.active) return // drawn again when you let go
        val byKey = visible.associateBy { it.key }
        val apps = topKeys().map(byKey::getValue)
        while (topRows.childCount > apps.size) topRows.removeViewAt(topRows.childCount - 1)
        while (topRows.childCount < apps.size) topRows.addView(AppRow(this, icons, style).also { row ->
            row.setOnClickListener { open(row) }
            row.setOnLongClickListener { if (menu(row, true)) drag.hold(row); true }
            row.setOnTouchListener(drag)
        })
        apps.forEachIndexed { i, a -> (topRows.getChildAt(i) as AppRow).bind(a) }
    }

    private fun renderList() {
        if (mode != Mode.SEARCH) return adapter.submit(visible, true)
        val now = System.currentTimeMillis()
        val score = { key: String -> config.usage[key]?.decayed(now) ?: 0.0 }
        val typed = query.text.toString()
        // Before you type, the apps you use most are nearest your thumb.
        val found = if (typed.isBlank()) visible.sortedByDescending { score(it.key) } else search(visible, typed, score)
        adapter.submit(found, false)
        webSearch.visibility = if (found.isEmpty() && typed.isNotBlank()) View.VISIBLE else View.GONE
        webSearch.text = getString(R.string.search_web, typed.trim())
    }

    private fun show(next: Mode) {
        val keyboard = getSystemService(InputMethodManager::class.java)
        if (mode == Mode.SEARCH && next != Mode.SEARCH) {
            keyboard.hideSoftInputFromWindow(query.windowToken, 0)
            query.text.clear()
            query.clearFocus()
        }
        if (editing) stopEditing()
        val changed = mode != next
        mode = next
        listPane.accessibilityPaneTitle = getString(if (next == Mode.SEARCH) R.string.search else R.string.all_apps)
        homePane.visibility = if (next == Mode.HOME) View.VISIBLE else View.INVISIBLE
        listPane.visibility = if (next == Mode.HOME) View.INVISIBLE else View.VISIBLE
        webSearch.visibility = View.GONE
        query.visibility = if (next == Mode.SEARCH) View.VISIBLE else View.GONE
        // A full list is hard to read on a photo.
        if (style.look.backdrop != Backdrop.BLACK) window.setBackgroundDrawable(ColorDrawable(if (next == Mode.HOME) style.scrim else LIST_SCRIM))
        settingsButton.visibility = if (next == Mode.HOME) View.VISIBLE else View.GONE
        rail.visibility = if (next == Mode.SEARCH) View.GONE else View.VISIBLE
        if (next != Mode.LIST) {
            rail.selected = null
            adapter.focusOn(null, list)
        }
        if (!changed) return
        // Results grow up from the search field, so the best match is right above the keyboard.
        layout.reverseLayout = next == Mode.SEARCH
        val screen = resources.displayMetrics.heightPixels
        if (next == Mode.SEARCH) list.setPadding(0, 0, 0, dp(4))
        else list.setPadding(0, screen * 45 / 100, 0, screen * 55 / 100) // lets every letter reach the same height
        renderList()
        if (next == Mode.SEARCH) {
            list.scrollToPosition(0)
            query.requestFocus()
            query.post { keyboard.showSoftInput(query, 0) }
        }
    }

    private fun jumpTo(letter: Char) {
        if (letter == HOME_LETTER) {
            show(Mode.HOME)
            rail.selected = letter
            return
        }
        show(Mode.LIST)
        adapter.focusOn(letter, list)
        adapter.section(letter)?.let { (start, count) ->
            val height = list.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
            layout.scrollToPositionWithOffset(start, sectionTop(height, count * style.row) - list.paddingTop)
        }
    }

    // --- actions ---

    private fun open(row: AppRow) {
        if (editing) return stopEditing()
        if (rail.blocksTaps) return
        row.app?.let { open(it.key, Rect().also(row::getGlobalVisibleRect)) }
    }

    private fun open(key: String, from: Rect?) {
        if (app.source.launch(key, from)) {
            val used = config.usage[key].plusLaunch(System.currentTimeMillis())
            app.save(config.copy(usage = config.usage + (key to used)))
        } else {
            Toast.makeText(this, getString(R.string.open_failed, app.label(key)), Toast.LENGTH_SHORT).show()
            refresh()
        }
    }

    /** False if this isn't the moment for a menu. */
    private fun menu(row: AppRow, onHome: Boolean): Boolean {
        if (rail.blocksTaps || editing) return false
        // The rest of this touch belongs to the menu; it must not turn into a swipe.
        row.parent.requestDisallowInterceptTouchEvent(true)
        menu?.dismiss()
        menu = row.app?.let { AppMenu(row, it.key, it.key in config.pins, onHome, app.source, this).show() }
        return menu != null
    }

    private fun dropped(from: Int, to: Int) {
        val rows = topKeys()
        if (from == to || from !in rows.indices || to !in rows.indices) return renderTop()
        change(config.copy(pins = movePin(rows, config.pins, from, to)), getString(R.string.moved_msg, app.label(rows[from])))
    }

    override fun reorder() = openSettings(SettingsActivity.Page.PINS)

    private fun openSettings(page: SettingsActivity.Page = SettingsActivity.Page.MAIN) {
        if (!rail.blocksTaps) startActivity(Intent(this, SettingsActivity::class.java).putExtra(SettingsActivity.PAGE, page.name))
    }

    /** Opens something outside znbed that this phone may not have. */
    private fun tryOpen(intent: Intent) = try {
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: RuntimeException) { // nothing to open it with, or it isn't allowed
        Log.w("znbed", "Couldn't open ${intent.action}", e)
        Toast.makeText(this, R.string.nothing_opens_this, Toast.LENGTH_SHORT).show()
    }

    private fun openWeather() {
        if (rail.blocksTaps) return
        if (app.weather.current(config.weather) == null) openSettings(SettingsActivity.Page.WEATHER)
        else startActivity(Intent(this, WeatherActivity::class.java))
    }

    private fun searchWeb() = tryOpen(Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, query.text.toString().trim()))

    private fun openCalendar() = tryOpen(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR))

    /** Android's own question if it will ask one, otherwise its settings. */
    private fun becomeHome() {
        val roles = getSystemService(RoleManager::class.java)
        if (!roles.isRoleAvailable(RoleManager.ROLE_HOME)) return tryOpen(Intent(Settings.ACTION_HOME_SETTINGS))
        startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_HOME), HOME_ROLE)
    }

    override fun removeShortcut(key: String) = app.source.removeShortcut(key)

    override fun togglePin(key: String) {
        if (key in config.pins) {
            change(config.copy(pins = config.pins - key), getString(R.string.unpinned_msg, app.label(key)))
            return
        }
        val keys = shownKeys()
        if (config.pins.count { it in keys } >= MAX_PINS) {
            Toast.makeText(this, R.string.pins_full, Toast.LENGTH_LONG).show()
            return
        }
        // Drop pins of uninstalled apps only when adding, so a brief unavailability loses nothing.
        change(config.copy(pins = config.pins.filter { it in keys } + key), getString(R.string.pinned_msg, app.label(key)))
    }

    override fun hide(key: String) =
        change(config.copy(hidden = config.hidden + key), getString(R.string.hidden_msg, app.label(key)))

    override fun rename(key: String) {
        val own = app.installed.firstOrNull { it.key == key }?.label.orEmpty()
        val field = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            setText(app.label(key))
            hint = own
            selectAll()
        }
        val box = FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(field) }
        AlertDialog.Builder(this).setTitle(R.string.rename).setView(box)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save) { _, _ ->
                val name = field.text.toString().trim()
                // An empty name goes back to the app's own.
                val names = if (name.isEmpty()) config.names - key else config.names + (key to name)
                change(config.copy(names = names), getString(R.string.renamed_msg, name.ifEmpty { own }))
            }.show()
    }

    /** Android has no public call for this. If the phone refuses, the swipe simply does nothing. */
    @SuppressLint("WrongConstant", "PrivateApi")
    private fun openNotifications() {
        try {
            Class.forName("android.app.StatusBarManager").getMethod("expandNotificationsPanel")
                .invoke(getSystemService("statusbar"))
        } catch (e: ReflectiveOperationException) {
            Log.w("znbed", "This phone doesn't let apps open notifications", e)
        }
    }

    // --- widgets ---

    private fun edit(id: Int?) {
        if (mode != Mode.HOME) return
        hideUndo()
        editing = true
        shelf.editing = true
        shelf.selected = id
        renderEditBar()
    }

    private fun stopEditing() {
        editing = false
        if (justStacked) Toast.makeText(this, R.string.stacked, Toast.LENGTH_SHORT).show()
        justStacked = false
        shelf.editing = false
        shelf.selected = null
        renderEditBar()
    }

    /** While editing, only the widgets and this bar do anything. */
    private fun renderEditBar() {
        val shown = if (editing) View.INVISIBLE else View.VISIBLE
        searchButton.visibility = shown
        rail.visibility = if (mode == Mode.SEARCH) View.GONE else shown
        settingsButton.visibility = if (mode == Mode.HOME) shown else View.GONE
        topRows.alpha = if (editing) 0.3f else 1f
        editBar.visibility = if (editing) View.VISIBLE else View.GONE
        editBar.removeAllViews()
        if (!editing) return
        val tile = config.tiles.find { it.id == shelf.selected }
        fun button(text: String, weight: Float = 1f, name: String = text, action: () -> Unit) = editBar.addView(style.text(15f).apply {
            this.text = text
            contentDescription = name
            gravity = Gravity.CENTER
            maxLines = 1
            setPadding(dp(6), 0, dp(6), 0)
            setAutoSizeTextTypeUniformWithConfiguration(9, 15, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
            background = Style.rounded(context, 0xFF303030.toInt(), 24)
            Style.touchable(this)
            setOnClickListener { action() }
        }, LinearLayout.LayoutParams(0, MATCH_PARENT, weight).apply { setMargins(dp(3), 0, dp(3), 0) })
        if (tile == null) {
            button(getString(R.string.add_widget), 2f) { startActivityForResult(Intent(this, WidgetPickerActivity::class.java), PICK) }
            if (config.tiles.isNotEmpty()) {
                val side = getString(listOf(R.string.left, R.string.center, R.string.right)[config.tileAlign.ordinal])
                button(side, 1f, getString(R.string.align_is, side)) {
                    app.save(config.copy(tileAlign = Align.entries[(config.tileAlign.ordinal + 1) % Align.entries.size]))
                    shelf.submit(config.tiles, config.tileAlign)
                    renderEditBar()
                }
            }
        } else {
            button(getString(R.string.style)) { styleTile(tile) }
            if (unitOf(config.tiles, tile.id).size > 1) button(getString(R.string.unstack)) { arrange(unstack(config.tiles, tile.id)) }
            else if (units(config.tiles).size > 1) button(getString(R.string.stack)) { stackTile(tile) }
            button(getString(R.string.remove)) {
                stopEditing()
                removed += tile.id
                change(config.copy(tiles = without(config.tiles, tile.id)), getString(R.string.widget_removed))
            }
        }
        button(getString(R.string.done)) { stopEditing() }
    }

    private fun arrange(tiles: List<Tile>) {
        app.save(config.copy(tiles = tiles))
        shelf.submit(config.tiles, config.tileAlign)
        renderEditBar()
    }

    /** Puts a widget in the same place as another one, to swipe between. */
    private fun stackTile(tile: Tile) {
        val others = units(config.tiles).map { it[0] }.filter { it.id != tile.id }
        fun onto(other: Tile) {
            val next = stackOnto(config.tiles, tile.id, other.id)
            next.find { it.id == tile.id }?.let { app.fronts[it.stack] = it.id }
            arrange(next)
            justStacked = true
        }
        if (others.size == 1) return onto(others[0])
        AlertDialog.Builder(this).setTitle(R.string.stack_with)
            .setItems(others.map(::nameOf).toTypedArray()) { _, i -> onto(others[i]) }
            .setNegativeButton(R.string.cancel, null).show()
    }

    private fun nameOf(tile: Tile): String =
        Own.of(tile.id)?.let { getString(it.title) } ?: app.widgets.info(tile.id)?.loadLabel(packageManager) ?: getString(R.string.widget)

    private fun styleTile(tile: Tile) {
        // znbed's own widgets have one color already.
        val names = (listOf(R.string.square, R.string.card, R.string.round, R.string.padding) +
            if (tile.id > 0) listOf(R.string.mono, R.string.flip) else emptyList()).map(::getString).toTypedArray()
        val on = booleanArrayOf(tile.square, tile.card, tile.round, tile.pad, tile.mono, tile.flip).copyOf(names.size)
        fun apply(all: Boolean) {
            app.save(config.copy(tiles = config.tiles.map {
                if (!all && it.id != tile.id) return@map it
                val framed = it.copy(card = on[1], round = on[2], pad = on[3])
                if (on.size > 4) framed.copy(mono = on[4], flip = on[5]) else framed
            }))
            shelf.submit(config.tiles, config.tileAlign)
            renderEditBar()
        }
        AlertDialog.Builder(this).setTitle(R.string.style)
            .setMultiChoiceItems(names, on) { dialog, i, now ->
                on[i] = now
                if (i > 0) apply(false) else if (!shelf.square(tile.id, now)) {
                    on[i] = !now
                    (dialog as AlertDialog).listView.setItemChecked(i, !now)
                    Toast.makeText(this, R.string.no_room, Toast.LENGTH_LONG).show()
                }
            }
            .setPositiveButton(R.string.done, null)
            .apply { if (config.tiles.size > 1) setNeutralButton(R.string.use_for_all) { _, _ -> apply(true) } }
            .show()
    }

    /** The new tile at a size home has room for, or null. */
    private fun fit(id: Int, info: AppWidgetProviderInfo): Tile? {
        val width = shelf.widthDp
        val tile = app.widgets.startTile(id, info, width, ShelfView.GAP).copy(mono = style.look.calmWidgets)
        return fitTile(tile, { config.tiles + it }, app.widgets.limits(info, width, ShelfView.GAP), width, shelf.roomDp, ShelfView.GAP)
    }

    internal fun addWidget(info: AppWidgetProviderInfo, offer: LauncherApps.PinItemRequest? = null) {
        // Find out before Android asks you anything.
        if (fit(0, info) == null) {
            Toast.makeText(this, R.string.no_room, Toast.LENGTH_LONG).show()
            return
        }
        pending = info
        pendingOffer = offer
        pendingId = app.widgets.allocate()
        if (app.widgets.bind(pendingId, info)) setUpWidget() else try {
            startActivityForResult(app.widgets.bindRequest(pendingId, info), BIND)
        } catch (e: ActivityNotFoundException) {
            Log.w("znbed", "This phone can't add widgets", e)
            finishAdding(false)
        }
    }

    internal fun addOwn(own: Own) {
        if (config.tiles.none { it.id == own.id }) {
            val tile = fitTile(Tile(own.id, "znbed", SHELF_COLUMNS, own.height, round = false), { config.tiles + it }, own.limits, shelf.widthDp, shelf.roomDp, ShelfView.GAP)
            if (tile == null) {
                Toast.makeText(this, R.string.no_room, Toast.LENGTH_LONG).show()
                return
            }
            app.save(config.copy(tiles = config.tiles + tile))
            render()
        }
        if (own == Own.AGENDA) app.tidbits.refresh(style.look.alarm, true) { if (!isDestroyed) renderNext() }
        edit(own.id)
    }

    private fun setUpWidget() {
        val info = pending ?: return
        if (!app.widgets.mustConfigure(info) || !app.widgets.configure(this, pendingId, CONFIGURE)) finishAdding(true)
    }

    private fun finishAdding(ok: Boolean) {
        val id = pendingId
        val tile = pending?.takeIf { ok }?.let { fit(id, it) }
        val offer = pendingOffer
        pending = null
        pendingId = 0
        pendingOffer = null
        if (tile != null) offer?.takeIf { it.isValid }?.accept(Bundle().apply { putInt(AppWidgetManager.EXTRA_APPWIDGET_ID, id) })
        if (tile == null) {
            app.widgets.free(listOf(id))
            return
        }
        app.save(config.copy(tiles = config.tiles + tile))
        render()
        edit(id) // ready to resize
    }

    @Deprecated("The replacement needs another library")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        val ok = result == RESULT_OK
        when (request) {
            PICK -> {
                val own = Own.entries.find { it.name == data?.getStringExtra(WidgetPickerActivity.OWN) }
                if (ok && own != null) return addOwn(own)
                @Suppress("DEPRECATION") val provider = data?.getParcelableExtra<ComponentName>(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER)
                @Suppress("DEPRECATION") val user = data?.getParcelableExtra<UserHandle>(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE)
                if (!ok || provider == null || user == null) return
                AppWidgetManager.getInstance(this).getInstalledProvidersForPackage(provider.packageName, user)
                    .find { it.provider == provider }?.let(::addWidget)
            }
            BIND -> if (ok) setUpWidget() else finishAdding(false)
            CONFIGURE -> finishAdding(ok)
        }
    }

    override fun onRequestPermissionsResult(request: Int, names: Array<out String>, results: IntArray) {
        if (request == CALENDAR && app.tidbits.mayReadCalendar()) app.tidbits.refresh(style.look.alarm, true) { if (!isDestroyed) renderNext() }
    }

    private fun writeNote() {
        val field = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            maxLines = 10
            setText(config.note)
            setSelection(text.length)
        }
        val box = FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(field) }
        AlertDialog.Builder(this).setTitle(R.string.note).setView(box)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save) { _, _ -> app.save(config.copy(note = field.text.toString().trim())); render() }
            .show()
        field.requestFocus()
    }

    // --- views ---

    private fun build(): View = HomeRoot(this).apply {
        homePane = buildHome()
        listPane = buildList()
        rail = LetterRailView(this@HomeActivity, style).apply {
            onLetter = ::jumpTo
            onRelease = { if (mode == Mode.HOME) selected = null }
        }
        undoBar = buildUndo()
        settingsButton = ImageView(context).apply {
            setImageResource(R.drawable.ic_settings)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = getString(R.string.settings)
            Style.touchable(this)
            setOnClickListener { openSettings() }
        }

        swipesEnabled = { mode == Mode.HOME && !editing }
        scrollsAt = { x, y -> mode == Mode.HOME && shelf.scrollsAt(x, y) }
        editBar = LinearLayout(context).apply { visibility = View.GONE; isBaselineAligned = false }
        onSwipeUp = { show(Mode.SEARCH) }
        onSwipeDown = {
            when (style.look.swipeDown) {
                SwipeDown.NOTIFICATIONS -> openNotifications()
                SwipeDown.SEARCH -> show(Mode.SEARCH)
                SwipeDown.NOTHING -> Unit
            }
        }
        addView(homePane, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        addView(listPane, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        addView(rail, FrameLayout.LayoutParams(dp(Style.RAIL_DP), MATCH_PARENT, if (style.look.railLeft) Gravity.LEFT else Gravity.RIGHT))
        // Under the last letter, in line with the search bar.
        val side = if (style.look.railLeft) Gravity.LEFT else Gravity.RIGHT
        addView(settingsButton, FrameLayout.LayoutParams(dp(BAR_DP), dp(BAR_DP), Gravity.BOTTOM or side).apply {
            val edge = dp(LetterRailView.CENTER_DP - BAR_DP / 2)
            setMargins(edge, 0, edge, dp(BAR_GAP_DP))
        })
        addView(editBar, FrameLayout.LayoutParams(MATCH_PARENT, dp(BAR_DP), Gravity.BOTTOM).apply { setMargins(dp(12), 0, dp(12), dp(BAR_GAP_DP)) })
        // Covers the search bar, never the rail or an app.
        addView(undoBar, FrameLayout.LayoutParams(MATCH_PARENT, dp(BAR_DP), Gravity.BOTTOM).apply {
            setMargins(style.left, 0, style.right, dp(BAR_GAP_DP))
        })
        setOnApplyWindowInsetsListener { v, insets ->
            val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
            v.setPadding(i.left, i.top, i.right, i.bottom)
            WindowInsets.CONSUMED
        }
    }

    /** Time at the top to look at; everything you touch at the bottom, within thumb reach. */
    private fun buildHome() = HomePane(this, style).apply {
        accessibilityPaneTitle = getString(R.string.home)
        fun aligned(v: View) = v.apply { setPadding(style.left, 0, style.right, 0) }

        setHome = style.text(14f).apply {
            setText(R.string.set_home)
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(48)
            paint.isUnderlineText = true
            setOnClickListener { becomeHome() }
        }
        topRows = rows
        drag = RowDrag(rows, { menu?.dismiss() }, ::dropped)
        shelf = ShelfView(context, style) {
            when (Own.of(it.id)) {
                Own.WEATHER -> WeatherView(this@HomeActivity, style).also { v ->
                    weatherTile = v
                    v.setOnClickListener { openWeather() }
                }
                Own.AGENDA -> AgendaView(this@HomeActivity, style).also { v ->
                    agendaTile = v
                    v.setOnClickListener {
                        if (rail.blocksTaps) return@setOnClickListener
                        if (app.tidbits.mayReadCalendar()) openCalendar() else requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), CALENDAR)
                    }
                }
                Own.NOTE -> NoteView(this@HomeActivity, style).also { v ->
                    noteTile = v
                    v.setOnClickListener { if (!rail.blocksTaps) writeNote() }
                }
                null -> app.widgets.view(this@HomeActivity, it)
            }
        }.apply {
            fronts = app.fronts
            setPadding(style.left, dp(12), style.right, dp(12))
            limits = { Own.of(it.id)?.limits ?: app.widgets.limits(app.widgets.info(it.id), widthDp, ShelfView.GAP) }
            onSize = { id, w, h -> if (id >= 0) app.widgets.resize(id, w, h) }
            onHold = { id -> if (!rail.blocksTaps) edit(id) }
            onSelect = { renderEditBar() }
            onResized = { app.save(config.copy(tiles = it)) }
        }
        filler = shelf

        searchButton = style.text(15f).apply {
            setText(R.string.search)
            setTextColor(style.faint)
            gravity = Gravity.CENTER_VERTICAL
            background = Style.rounded(context, Style.SURFACE, 24)
            setPadding(dp(14), 0, dp(14), 0)
            compoundDrawablePadding = dp(10)
            setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0)
            setOnClickListener { if (!rail.blocksTaps) show(Mode.SEARCH) }
        }

        // As wide as the text, so only the text itself reacts.
        fun line() = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
        val clock = style.clock(style.look.text.clock, "h:mm", "HH:mm")
        clock.setOnClickListener { if (editing) stopEditing() else if (!rail.blocksTaps) tryOpen(Intent(AlarmClock.ACTION_SHOW_ALARMS)) }
        addView(aligned(clock), line().apply { topMargin = dp(16) })
        dateLine = style.clock(15f, DATE, DATE)
        dateLine.setOnClickListener { if (editing) stopEditing() else if (!rail.blocksTaps) openCalendar() }
        addView(aligned(dateLine), line())
        weatherLine = style.text(15f).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setOnClickListener { openWeather() }
        }
        addView(aligned(weatherLine), line())
        nextLine = style.text(15f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; visibility = View.GONE }
        addView(aligned(nextLine), line())
        addView(aligned(setHome))
        addView(filler, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        addView(topRows, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        addView(searchButton, LinearLayout.LayoutParams(MATCH_PARENT, dp(BAR_DP)).apply { setMargins(style.left, dp(8), style.right, dp(BAR_GAP_DP)) })
        defaultFocusHighlightEnabled = false // with a keyboard, Android would grey out all of home
        setOnLongClickListener { if (!rail.blocksTaps) edit(null); true }
        setOnClickListener { if (editing) stopEditing() }
    }

    private fun buildList() = LinearLayout(this).apply {
        query = EditText(context).apply {
            style.apply(this, 16f)
            setHint(R.string.search_hint)
            setHintTextColor(style.faint)
            background = Style.rounded(context, Style.SURFACE, 24)
            setPadding(dp(14), 0, dp(14), 0)
            compoundDrawablePadding = dp(10)
            setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_GO
            visibility = View.GONE
            setOnEditorActionListener { _, _, _ ->
                if (text.isNotBlank()) adapter.first().let { if (it != null) open(it.key, null) else searchWeb() }
                true
            }
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable) {
                    if (mode == Mode.SEARCH) { renderList(); list.scrollToPosition(0) }
                }
                override fun beforeTextChanged(s: CharSequence, a: Int, b: Int, c: Int) = Unit
                override fun onTextChanged(s: CharSequence, a: Int, b: Int, c: Int) = Unit
            })
        }
        adapter = AppListAdapter(style.dimmed, { AppRow(this@HomeActivity, icons, style) }, ::open) { menu(it, false) }
        layout = LinearLayoutManager(context)
        list = RecyclerView(context).apply {
            layoutManager = layout
            adapter = this@HomeActivity.adapter
            itemAnimator = null
            clipToPadding = false
            setHasFixedSize(true)
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrollStateChanged(view: RecyclerView, state: Int) {
                    // Browsing by hand: every app matters again.
                    if (state == RecyclerView.SCROLL_STATE_DRAGGING) {
                        this@HomeActivity.adapter.focusOn(null, view)
                        rail.selected = null
                    }
                }
            })
        }
        webSearch = style.text(16f).apply {
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(28), 0, dp(28), 0)
            visibility = View.GONE
            Style.touchable(this)
            setOnClickListener { searchWeb() }
        }
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        addView(list, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        addView(webSearch, LinearLayout.LayoutParams(MATCH_PARENT, dp(56)))
        addView(query, LinearLayout.LayoutParams(MATCH_PARENT, dp(BAR_DP)).apply { setMargins(dp(16), dp(4), dp(16), dp(BAR_GAP_DP)) })
    }

    private fun buildUndo() = LinearLayout(this).apply {
        background = Style.rounded(context, 0xFF303030.toInt(), 24)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), 0, 0, 0)
        visibility = View.GONE
        isClickable = true // a near miss does nothing instead of reaching the search bar underneath
        undoText = style.text(15f).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        addView(undoText, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(style.text(15f).apply {
            setText(R.string.undo)
            gravity = Gravity.CENTER
            paint.isFakeBoldText = true
            setPadding(dp(16), 0, dp(16), 0)
            setOnClickListener { undo?.invoke(); hideUndo() }
        }, LinearLayout.LayoutParams(WRAP_CONTENT, MATCH_PARENT))
    }

    companion object {
        const val EDIT = "edit"
        private const val DATE = "EEE, MMM d"
        private const val PICK = 1
        private const val BIND = 2
        private const val CONFIGURE = 3
        private const val HOME_ROLE = 4
        private const val CALENDAR = 5
        private const val LIST_SCRIM = 0xCC000000.toInt()
        private const val DAY_MS = 24 * 60 * 60 * 1000L
        private const val BAR_DP = 48
        private const val BAR_GAP_DP = 10
    }
}
