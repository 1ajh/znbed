package app.znbed.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.role.RoleManager
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.net.ConnectivityManager
import android.net.Network
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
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
import app.znbed.data.Config
import app.znbed.data.IconStore
import app.znbed.data.WeatherAt
import app.znbed.logic.Align
import app.znbed.logic.AppEntry
import app.znbed.logic.Limits
import app.znbed.logic.MAX_PINS
import app.znbed.logic.SHELF_COLUMNS
import app.znbed.logic.WEATHER_ID
import app.znbed.logic.Tile
import app.znbed.logic.fitTile
import app.znbed.logic.pickAuto
import app.znbed.logic.plusLaunch
import app.znbed.logic.search
import app.znbed.logic.sectionOf
import app.znbed.logic.sectionTop
import app.znbed.logic.sortApps
import app.znbed.logic.topApps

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
    lateinit var shelf: ShelfView
        private set
    var editing = false
        private set
    private var editWhenReady = false
    private var pending: AppWidgetProviderInfo? = null
    private var pendingId = 0

    private var visible: List<AppEntry> = emptyList() // renamed, without hidden apps, in list order
    private var defaults: List<String> = emptyList()
    private var undo: (() -> Unit)? = null

    private fun dp(v: Int) = style.dp(v)

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        app.widgets.keepOnly(config.tiles.mapTo(HashSet()) { it.id })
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
        setContentView(build())
        render()
        // After the first frame, lay the list out invisibly so the first rail slide is already smooth.
        list.post {
            if (mode == Mode.HOME) listPane.visibility = View.INVISIBLE
            preload()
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
        val held = getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_HOME)
        setHome.visibility = if (held) View.GONE else View.VISIBLE
    }

    override fun onStop() {
        app.source.stop()
        app.widgets.stop()
        if (listening) getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(online)
        listening = false
        if (style.look.battery) unregisterReceiver(battery)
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
        override fun onAvailable(network: Network) = refreshWeather()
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
        weatherLine.setTextColor(if (w == null) style.faint else -1)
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

    private val hideUndoLater = Runnable { hideUndo() }
    private fun hideUndo() {
        undo = null
        undoBar.visibility = View.GONE
        // A removed widget is only let go once it can't be undone any more.
        app.widgets.keepOnly(config.tiles.mapTo(HashSet()) { it.id } + pendingId)
    }

    private fun render() {
        visible = sortApps(
            app.installed.filter { it.key !in config.hidden }.map { a -> config.names[a.key]?.let { a.copy(label = it) } ?: a },
        )
        rail.letters = listOf(HOME_LETTER) + visible.map { sectionOf(it.label) }.distinct()
        renderTop()
        renderList()
        shelf.submit(config.tiles, config.tileAlign)
        renderWeather()
    }

    private fun renderTop() {
        val byKey = visible.associateBy { it.key }
        val apps = topApps(config.pins, config.auto, byKey.keys).map(byKey::getValue)
        while (topRows.childCount > apps.size) topRows.removeViewAt(topRows.childCount - 1)
        while (topRows.childCount < apps.size) topRows.addView(AppRow(this, icons, style).also { row ->
            row.setOnClickListener { open(row) }
            row.setOnLongClickListener { menu(row); true }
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
        query.visibility = if (next == Mode.SEARCH) View.VISIBLE else View.GONE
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

    private fun menu(row: AppRow) {
        if (rail.blocksTaps || editing) return
        // The rest of this touch belongs to the menu; it must not turn into a swipe.
        row.parent.requestDisallowInterceptTouchEvent(true)
        row.app?.let { showAppMenu(row, it.key, it.key in config.pins, app.source, this) }
    }

    private fun openSettings(page: SettingsActivity.Page = SettingsActivity.Page.MAIN) {
        if (!rail.blocksTaps) startActivity(Intent(this, SettingsActivity::class.java).putExtra(SettingsActivity.PAGE, page.name))
    }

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
            val at = config.tiles.indexOf(tile)
            if (at > 0) button("‹", 0.6f, getString(R.string.move_back)) { move(at, at - 1) }
            if (at < config.tiles.lastIndex) button("›", 0.6f, getString(R.string.move_on)) { move(at, at + 1) }
            button(getString(R.string.style)) { styleTile(tile) }
            button(getString(R.string.remove)) {
                stopEditing()
                change(config.copy(tiles = config.tiles - tile), getString(R.string.widget_removed))
            }
        }
        button(getString(R.string.done)) { stopEditing() }
    }

    private fun move(from: Int, to: Int) {
        app.save(config.copy(tiles = config.tiles.toMutableList().apply { add(to, removeAt(from)) }))
        shelf.submit(config.tiles, config.tileAlign)
        renderEditBar()
    }

    private fun styleTile(tile: Tile) {
        val names = arrayOf(R.string.mono, R.string.card, R.string.round, R.string.padding).map(::getString).toTypedArray()
        val on = booleanArrayOf(tile.mono, tile.card, tile.round, tile.pad)
        fun apply(all: Boolean) {
            app.save(config.copy(tiles = config.tiles.map {
                if (all || it.id == tile.id) it.copy(mono = on[0], card = on[1], round = on[2], pad = on[3]) else it
            }))
            shelf.submit(config.tiles, config.tileAlign)
            renderEditBar()
        }
        AlertDialog.Builder(this).setTitle(R.string.style)
            .setMultiChoiceItems(names, on) { _, i, now -> on[i] = now; apply(false) }
            .setPositiveButton(R.string.done, null)
            .apply { if (config.tiles.size > 1) setNeutralButton(R.string.use_for_all) { _, _ -> apply(true) } }
            .show()
    }

    /** The new tile at a size home has room for, or null. */
    private fun fit(id: Int, info: AppWidgetProviderInfo): Tile? {
        val width = shelf.widthDp
        val (cols, height) = app.widgets.startSize(info, width, ShelfView.GAP)
        val tile = Tile(id, info.provider.flattenToString(), cols, height)
        return fitTile(tile, { config.tiles + it }, app.widgets.limits(info, width, ShelfView.GAP), shelf.roomDp, ShelfView.GAP)
    }

    internal fun addWidget(info: AppWidgetProviderInfo) {
        // Find out before Android asks you anything.
        if (fit(0, info) == null) {
            Toast.makeText(this, R.string.no_room, Toast.LENGTH_LONG).show()
            return
        }
        pending = info
        pendingId = app.widgets.allocate()
        if (app.widgets.bind(pendingId, info)) setUpWidget() else try {
            startActivityForResult(app.widgets.bindRequest(pendingId, info), BIND)
        } catch (e: ActivityNotFoundException) {
            Log.w("znbed", "This phone can't add widgets", e)
            finishAdding(false)
        }
    }

    internal fun addWeather() {
        if (config.tiles.none { it.id == WEATHER_ID }) {
            val tile = fitTile(Tile(WEATHER_ID, "znbed", SHELF_COLUMNS, 112, round = false), { config.tiles + it }, WEATHER_LIMITS, shelf.roomDp, ShelfView.GAP)
            if (tile == null) {
                Toast.makeText(this, R.string.no_room, Toast.LENGTH_LONG).show()
                return
            }
            app.save(config.copy(tiles = config.tiles + tile))
            render()
        }
        edit(WEATHER_ID)
    }

    private fun setUpWidget() {
        val info = pending ?: return
        if (!app.widgets.mustConfigure(info) || !app.widgets.configure(this, pendingId, CONFIGURE)) finishAdding(true)
    }

    private fun finishAdding(ok: Boolean) {
        val id = pendingId
        val tile = pending?.takeIf { ok }?.let { fit(id, it) }
        pending = null
        pendingId = 0
        if (tile == null) {
            app.widgets.keepOnly(config.tiles.mapTo(HashSet()) { it.id })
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
                if (ok && data?.hasExtra(WidgetPickerActivity.WEATHER) == true) return addWeather()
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
        onSwipeDown = ::openNotifications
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
            setOnClickListener { startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) }
        }
        topRows = rows
        shelf = ShelfView(context, style) {
            if (it.id == WEATHER_ID) WeatherView(this@HomeActivity, style).also { v ->
                weatherTile = v
                v.setOnClickListener { if (!rail.blocksTaps) openSettings(SettingsActivity.Page.WEATHER) }
                renderWeather()
            } else app.widgets.view(this@HomeActivity, it)
        }.apply {
            setPadding(style.left, dp(12), style.right, dp(12))
            limits = { if (it.id == WEATHER_ID) WEATHER_LIMITS else app.widgets.limits(app.widgets.info(it.id), widthDp, ShelfView.GAP) }
            onSize = { id, w, h -> if (id != WEATHER_ID) app.widgets.resize(id, w, h) }
            onHold = { id -> if (!rail.blocksTaps) edit(id) }
            onSelect = { renderEditBar() }
            onResized = { t -> app.save(config.copy(tiles = config.tiles.map { if (it.id == t.id) t else it })) }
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

        addView(aligned(style.clock(style.look.text.clock, "h:mm", "HH:mm")), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(16) })
        dateLine = style.clock(15f, DATE, DATE)
        addView(aligned(dateLine))
        weatherLine = style.text(15f).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setOnClickListener { if (!rail.blocksTaps) openSettings(SettingsActivity.Page.WEATHER) }
        }
        addView(aligned(weatherLine))
        addView(aligned(setHome))
        addView(filler, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        addView(topRows, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        addView(searchButton, LinearLayout.LayoutParams(MATCH_PARENT, dp(BAR_DP)).apply { setMargins(style.left, dp(8), style.right, dp(BAR_GAP_DP)) })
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
                if (text.isNotBlank()) adapter.first()?.let { open(it.key, null) }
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
        adapter = AppListAdapter(style.dimmed, { AppRow(this@HomeActivity, icons, style) }, ::open, ::menu)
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
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        addView(list, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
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
        private val WEATHER_LIMITS = Limits(minCols = 2, minHeight = 48)
        private const val BIND = 2
        private const val CONFIGURE = 3
        private const val DAY_MS = 24 * 60 * 60 * 1000L
        private const val BAR_DP = 48
        private const val BAR_GAP_DP = 10
    }
}
