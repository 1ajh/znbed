package app.znbed.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.role.RoleManager
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.znbed.R
import app.znbed.data.AppSource
import app.znbed.data.Config
import app.znbed.data.ConfigStore
import app.znbed.data.IconStore
import app.znbed.logic.AppEntry
import app.znbed.logic.MAX_PINS
import app.znbed.logic.pickAuto
import app.znbed.logic.plusLaunch
import app.znbed.logic.search
import app.znbed.logic.sectionOf
import app.znbed.logic.sortApps
import app.znbed.logic.topApps
import java.util.concurrent.Executors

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

    private val io = Executors.newSingleThreadExecutor()
    private lateinit var store: ConfigStore
    private lateinit var source: AppSource
    private lateinit var icons: IconStore
    private lateinit var adapter: AppListAdapter
    private lateinit var homePane: LinearLayout
    private lateinit var listPane: LinearLayout
    private lateinit var setHome: TextView
    private lateinit var undoBar: LinearLayout
    private lateinit var undoText: TextView

    private var config = Config()
    private var installed: List<AppEntry> = emptyList()
    private var visible: List<AppEntry> = emptyList() // renamed, without hidden apps, in list order
    private var defaults: List<String> = emptyList()
    private var undo: (() -> Unit)? = null

    private val d by lazy { resources.displayMetrics.density }
    private fun dp(v: Int) = (v * d).toInt()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        store = ConfigStore(filesDir)
        source = AppSource(this, io)
        icons = IconStore(applicationContext, source, dp(40))
        config = store.load()
        installed = source.cached()

        setContentView(build())
        render()
        source.onPackagesChanged = ::refresh
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { show(Mode.HOME) }
        }
        // After the first frame, lay the list out invisibly so the first rail slide is already smooth.
        list.post {
            if (mode == Mode.HOME) listPane.visibility = View.INVISIBLE
            icons.preload(visible)
        }
    }

    override fun onStart() {
        super.onStart()
        source.start()
        refresh()
        val held = getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_HOME)
        setHome.visibility = if (held) View.GONE else View.VISIBLE
    }

    override fun onStop() {
        source.stop()
        hideUndo()
        show(Mode.HOME) // coming back always lands on the same view
        super.onStop()
    }

    override fun onDestroy() {
        io.shutdown() // queued saves still finish
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        show(Mode.HOME)
    }

    @Deprecated("Used on Android 12 only")
    @SuppressLint("MissingSuperCall", "GestureBackNavigation")
    override fun onBackPressed() = show(Mode.HOME)

    // --- state ---

    private fun refresh() {
        if (io.isShutdown) return
        source.refresh { apps, fallback ->
            val changed = apps != installed
            installed = apps
            defaults = fallback
            refreshAuto()
            render()
            if (changed) icons.preload(visible)
        }
    }

    /** At most once a day, or when a pick was uninstalled, so rows stay where you expect them. */
    private fun refreshAuto() {
        val now = System.currentTimeMillis()
        val keys = shownKeys()
        val stale = now - config.autoAt !in 0..DAY_MS || config.auto.isEmpty() || config.auto.any { it !in keys }
        if (stale) save(config.copy(auto = pickAuto(config.pins, config.usage, defaults, keys, now), autoAt = now))
    }

    private fun shownKeys() = installed.mapTo(HashSet()) { it.key }.apply { removeAll(config.hidden) }

    private fun save(next: Config) {
        if (next == config) return
        config = next
        if (io.isShutdown) return
        io.execute {
            try {
                store.save(next)
            } catch (e: java.io.IOException) {
                Log.w("znbed", "Couldn't save settings", e)
            }
        }
    }

    private fun change(next: Config, message: String) {
        val before = config
        save(next)
        render()
        undoText.text = message
        undoBar.visibility = View.VISIBLE
        undo = {
            save(config.copy(pins = before.pins, hidden = before.hidden, names = before.names))
            render()
        }
        undoBar.removeCallbacks(hideUndoLater)
        undoBar.postDelayed(hideUndoLater, 6000)
    }

    private val hideUndoLater = Runnable { hideUndo() }
    private fun hideUndo() {
        undo = null
        undoBar.visibility = View.GONE
    }

    private fun label(key: String) = config.names[key] ?: installed.firstOrNull { it.key == key }?.label.orEmpty()

    private fun render() {
        visible = sortApps(
            installed.filter { it.key !in config.hidden }.map { a -> config.names[a.key]?.let { a.copy(label = it) } ?: a },
        )
        rail.letters = listOf(HOME_LETTER) + visible.map { sectionOf(it.label) }.distinct()
        renderTop()
        renderList()
    }

    private fun renderTop() {
        val byKey = visible.associateBy { it.key }
        val apps = topApps(config.pins, config.auto, byKey.keys).map(byKey::getValue)
        while (topRows.childCount > apps.size) topRows.removeViewAt(topRows.childCount - 1)
        while (topRows.childCount < apps.size) topRows.addView(newRow().also { row ->
            row.setOnClickListener { open(row) }
            row.setOnLongClickListener { menu(row); true }
        })
        apps.forEachIndexed { i, app -> (topRows.getChildAt(i) as AppRow).bind(app) }
    }

    private fun renderList() {
        if (mode == Mode.SEARCH) {
            val now = System.currentTimeMillis()
            adapter.submit(search(visible, query.text.toString()) { config.usage[it]?.decayed(now) ?: 0.0 }, false)
        } else {
            adapter.submit(visible, true)
        }
    }

    private fun show(next: Mode) {
        val keyboard = getSystemService(InputMethodManager::class.java)
        if (mode == Mode.SEARCH && next != Mode.SEARCH) {
            keyboard.hideSoftInputFromWindow(query.windowToken, 0)
            query.text.clear()
            query.clearFocus()
        }
        val changed = mode != next
        mode = next
        homePane.visibility = if (next == Mode.HOME) View.VISIBLE else View.INVISIBLE
        listPane.visibility = if (next == Mode.HOME) View.INVISIBLE else View.VISIBLE
        query.visibility = if (next == Mode.SEARCH) View.VISIBLE else View.GONE
        rail.visibility = if (next == Mode.SEARCH) View.GONE else View.VISIBLE
        if (next != Mode.LIST) rail.selected = null
        if (changed) renderList()
        if (changed && next == Mode.SEARCH) {
            list.scrollToPosition(0)
            query.requestFocus()
            query.post { keyboard.showSoftInput(query, InputMethodManager.SHOW_IMPLICIT) }
        }
    }

    private fun jumpTo(letter: Char) {
        if (letter == HOME_LETTER) {
            show(Mode.HOME)
            rail.selected = letter
            return
        }
        show(Mode.LIST)
        adapter.positionOf(letter)?.let {
            (list.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(it, list.height / 5)
        }
    }

    // --- actions ---

    private fun open(row: AppRow) {
        if (rail.blocksTaps) return
        row.app?.let { open(it.key, Rect().also(row::getGlobalVisibleRect)) }
    }

    private fun open(key: String, from: Rect?) {
        if (source.launch(key, from)) {
            save(config.copy(usage = config.usage + (key to config.usage[key].plusLaunch(System.currentTimeMillis()))))
        } else {
            Toast.makeText(this, getString(R.string.open_failed, label(key)), Toast.LENGTH_SHORT).show()
            refresh()
        }
    }

    private fun menu(row: AppRow) {
        if (rail.blocksTaps) return
        row.app?.let { showAppMenu(row, it.key, it.key in config.pins, source, this) }
    }

    override fun togglePin(key: String) {
        if (key in config.pins) {
            change(config.copy(pins = config.pins - key), getString(R.string.unpinned_msg, label(key)))
            return
        }
        val keys = shownKeys()
        if (config.pins.count { it in keys } >= MAX_PINS) {
            Toast.makeText(this, R.string.pins_full, Toast.LENGTH_LONG).show()
            return
        }
        // Drop pins of uninstalled apps only when adding, so a brief unavailability loses nothing.
        change(config.copy(pins = config.pins.filter { it in keys } + key), getString(R.string.pinned_msg, label(key)))
    }

    override fun hide(key: String) =
        change(config.copy(hidden = config.hidden + key), getString(R.string.hidden_msg, label(key)))

    override fun rename(key: String) {
        val field = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            setText(label(key))
            hint = installed.firstOrNull { it.key == key }?.label
            selectAll()
        }
        val box = FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(field) }
        AlertDialog.Builder(this).setTitle(R.string.rename).setView(box)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save) { _, _ ->
                val name = field.text.toString().trim()
                // An empty name goes back to the app's own.
                val names = if (name.isEmpty()) config.names - key else config.names + (key to name)
                val shown = name.ifEmpty { installed.firstOrNull { it.key == key }?.label.orEmpty() }
                change(config.copy(names = names), getString(R.string.renamed_msg, shown))
            }.show()
    }

    private fun homeMenu(): Boolean {
        if (rail.blocksTaps) return true
        AlertDialog.Builder(this)
            .setItems(arrayOf(getString(R.string.hidden_apps), getString(R.string.set_home))) { _, i ->
                if (i == 0) hiddenApps() else chooseHome()
            }.show()
        return true
    }

    private fun hiddenApps() {
        val keys = installed.map { it.key }.filter { it in config.hidden }.sortedBy { label(it).lowercase() }
        if (keys.isEmpty()) {
            Toast.makeText(this, R.string.no_hidden_apps, Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this).setTitle(R.string.hidden_apps_hint)
            .setItems(keys.map(::label).toTypedArray()) { _, i ->
                change(config.copy(hidden = config.hidden - keys[i]), getString(R.string.shown_msg, label(keys[i])))
            }.setNegativeButton(R.string.cancel, null).show()
    }

    private fun chooseHome() = startActivity(Intent(Settings.ACTION_HOME_SETTINGS))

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

    // --- views ---

    /** Eight rows plus the clock always fit, because home never scrolls. */
    private val rowHeight by lazy { dp(((resources.configuration.screenHeightDp - 220) / MAX_PINS).coerceIn(44, 56)) }
    private fun newRow() = AppRow(this, icons, dp(40), rowHeight)

    private fun text(sp: Float) = TextView(this).apply {
        setTextColor(-1)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
    }

    private fun build(): View {
        val margin = dp(48)
        fun clock(sp: Float, h12: String, h24: String) = TextClock(this).apply {
            setTextColor(-1)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            format12Hour = h12
            format24Hour = h24
        }

        setHome = text(14f).apply {
            setText(R.string.set_home)
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(48)
            paint.isUnderlineText = true
            setOnClickListener { chooseHome() }
        }
        topRows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        homePane = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPaddingRelative(margin, dp(40), dp(56), 0)
            addView(clock(64f, "h:mm", "HH:mm"))
            addView(clock(16f, "EEE, MMM d", "EEE, MMM d"))
            addView(setHome)
            addView(topRows, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(16) })
            setOnLongClickListener { homeMenu() }
        }

        query = EditText(this).apply {
            setHint(R.string.search_hint)
            setTextColor(-1)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_GO
            visibility = View.GONE
            setOnEditorActionListener { _, _, _ ->
                adapter.firstApp()?.let { open(it.key, null) }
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
        adapter = AppListAdapter(::newRow, ::open, ::menu)
        list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = this@HomeActivity.adapter
            itemAnimator = null
            clipToPadding = false
            setHasFixedSize(true)
            // Room below the last app, so Z can sit at the same height as every other letter.
            setPadding(0, 0, 0, dp(resources.configuration.screenHeightDp * 7 / 10))
        }
        listPane = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPaddingRelative(margin, 0, dp(56), 0)
            visibility = View.GONE
            addView(query, LinearLayout.LayoutParams(MATCH_PARENT, dp(56)))
            addView(list, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }

        rail = LetterRailView(this).apply {
            onLetter = ::jumpTo
            onRelease = { if (mode == Mode.HOME) selected = null }
        }

        undoText = text(15f)
        undoBar = LinearLayout(this).apply {
            setBackgroundColor(0xFF2A2A2A.toInt())
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), 0, dp(4), 0)
            visibility = View.GONE
            addView(undoText, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(text(15f).apply {
                setText(R.string.undo)
                gravity = Gravity.CENTER
                paint.isFakeBoldText = true
                minWidth = dp(72)
                minHeight = dp(52)
                setOnClickListener { undo?.invoke(); hideUndo() }
            })
        }

        return HomeRoot(this).apply {
            swipesEnabled = { mode == Mode.HOME }
            onSwipeUp = { show(Mode.SEARCH) }
            onSwipeDown = ::openNotifications
            addView(homePane, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(listPane, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(rail, FrameLayout.LayoutParams(dp(200), MATCH_PARENT, Gravity.RIGHT))
            // Stops short of the rail, so reaching for a low letter can't press Undo.
            addView(undoBar, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply { rightMargin = dp(56) })
            setOnApplyWindowInsetsListener { v, insets ->
                val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                v.setPadding(i.left, i.top, i.right, i.bottom)
                WindowInsets.CONSUMED
            }
        }
    }

    private companion object {
        const val DAY_MS = 24 * 60 * 60 * 1000L
    }
}
