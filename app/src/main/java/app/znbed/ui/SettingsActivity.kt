package app.znbed.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import app.znbed.R
import app.znbed.ZnbedApp
import app.znbed.data.FontChoice
import app.znbed.data.Fonts
import app.znbed.data.Look
import app.znbed.data.Spacing
import app.znbed.data.TextSize
import app.znbed.logic.topApps

/**
 * Every choice applies at once and shows in the preview, which stays in view. The controls
 * keep the system font, so no font choice can make this screen hard to read.
 */
class SettingsActivity : Activity() {
    private val app get() = application as ZnbedApp
    private val look get() = app.config.look
    private lateinit var preview: LinearLayout
    private lateinit var previewLetters: TextView
    private lateinit var fonts: LinearLayout
    private val refreshers = ArrayList<() -> Unit>()

    private val density by lazy { resources.displayMetrics.density }
    private fun dp(v: Int) = (v * density).toInt()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        preview = column()
        previewLetters = label(14f, "★\nA\nB\nC\n·\nZ").apply { gravity = Gravity.CENTER }
        val previewBox = FrameLayout(this).apply {
            background = Style.rounded(context, 0xFF0C0C0C.toInt(), 20, 0xFF2A2A2A.toInt())
            setPadding(0, dp(8), 0, dp(8))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            addView(preview)
            addView(previewLetters, FrameLayout.LayoutParams(dp(Style.RAIL_DP), WRAP_CONTENT))
        }
        fonts = column()

        val options = column().apply {
            setPadding(dp(16), dp(8), dp(16), dp(24))
            addView(segments(R.string.text_size, listOf(R.string.small, R.string.medium, R.string.large),
                { look.text.ordinal }) { set(look.copy(text = TextSize.entries[it])) })
            addView(segments(R.string.spacing, listOf(R.string.compact, R.string.cozy, R.string.roomy),
                { look.spacing.ordinal }) { set(look.copy(spacing = Spacing.entries[it])) })
            addView(segments(R.string.letters_side, listOf(R.string.left, R.string.right),
                { if (look.railLeft) 0 else 1 }) { set(look.copy(railLeft = it == 0)) })
            addView(segments(R.string.vibration, listOf(R.string.on, R.string.off),
                { if (look.haptics) 0 else 1 }) { set(look.copy(haptics = it == 0)) })
            addView(link(R.string.hidden_apps) { hiddenApps() })
            addView(link(R.string.home_app) { startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) })
            addView(fonts)
            addView(link(R.string.font_licences) { showLicences() })
        }
        setContentView(column().apply {
            addView(previewBox, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(dp(16), dp(8), dp(16), 0) })
            addView(ScrollView(context).apply { addView(options) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            setOnApplyWindowInsetsListener { v, insets ->
                val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(i.left, i.top, i.right, i.bottom)
                WindowInsets.CONSUMED
            }
        })
        buildFonts()
        update()
    }

    fun set(next: Look) {
        app.save(app.config.copy(look = next))
        update()
    }

    private fun update() {
        refreshers.forEach { it() }
        val style = Style(this, look)
        val icons = app.iconsAt(style.icon)
        previewLetters.typeface = style.typeface
        (previewLetters.layoutParams as FrameLayout.LayoutParams).gravity =
            Gravity.CENTER_VERTICAL or if (look.railLeft) Gravity.LEFT else Gravity.RIGHT
        previewLetters.requestLayout()
        preview.removeAllViews()
        preview.addView(style.clock(look.text.clock, "h:mm", "HH:mm").apply { setPadding(style.left, 0, 0, 0) })
        preview.addView(style.clock(15f, "EEE, MMM d", "EEE, MMM d").apply { setPadding(style.left, 0, 0, dp(4)) })
        val byKey = app.installed.filter { it.key !in app.config.hidden }.associateBy { it.key }
        topApps(app.config.pins, app.config.auto, byKey.keys).ifEmpty { byKey.keys.toList() }.take(2).forEach { key ->
            val entry = byKey.getValue(key).copy(label = app.label(key))
            preview.addView(AppRow(this, icons, style, style.homeRow).apply { bind(entry) })
        }
    }

    // --- fonts ---

    private fun buildFonts() {
        fonts.removeAllViews()
        refreshers.removeAll(fontRefreshers.toSet())
        fontRefreshers.clear()
        Fonts.groups.forEach { (name, choices) -> addGroup(name, choices.map(::fontTile)) }
        val import = tile(getString(R.string.import_font)).apply { setOnClickListener { pickFont() } }
        addGroup(getString(R.string.your_fonts), Fonts.imported(this).map(::fontTile) + import)
        refreshers += fontRefreshers
    }

    private val fontRefreshers = ArrayList<() -> Unit>()

    private fun addGroup(name: String, tiles: List<TextView>) {
        fonts.addView(label(13f, name).apply {
            setTextColor(FAINT)
            setPadding(dp(4), dp(14), 0, dp(6))
            isAccessibilityHeading = true
        })
        tiles.chunked(2).forEach { pair ->
            fonts.addView(LinearLayout(this).apply {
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
        fontRefreshers += { mark(this, look.font == font.id) }
    }

    private fun pickFont() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("font/*", "application/x-font-ttf", "application/x-font-otf", "application/octet-stream"))
        try {
            startActivityForResult(intent, PICK_FONT)
        } catch (_: android.content.ActivityNotFoundException) {
            Toast.makeText(this, R.string.import_failed, Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("The replacement needs another library")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        val uri = data?.data
        if (request != PICK_FONT || result != RESULT_OK || uri == null) return
        app.io.execute {
            val font = Fonts.import(app, uri)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (font == null) {
                    Toast.makeText(this, R.string.import_failed, Toast.LENGTH_LONG).show()
                } else {
                    buildFonts()
                    set(look.copy(font = font.id))
                }
            }
        }
    }

    private fun showLicences() {
        val text = label(12f, Fonts.licences(this)).apply { setPadding(dp(20), dp(12), dp(20), dp(12)) }
        AlertDialog.Builder(this).setTitle(R.string.font_licences)
            .setView(ScrollView(this).apply { addView(text) }).setPositiveButton(R.string.close, null).show()
    }

    // --- apps ---

    private fun hiddenApps() {
        val keys = app.installed.map { it.key }.filter { it in app.config.hidden }.sortedBy { app.label(it).lowercase() }
        if (keys.isEmpty()) {
            Toast.makeText(this, R.string.no_hidden_apps, Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this).setTitle(R.string.hidden_apps_hint)
            .setItems(keys.map(app::label).toTypedArray()) { _, i ->
                app.save(app.config.copy(hidden = app.config.hidden - keys[i]))
                Toast.makeText(this, getString(R.string.shown_msg, app.label(keys[i])), Toast.LENGTH_SHORT).show()
            }.setNegativeButton(R.string.cancel, null).show()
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
        background = Style.rounded(context, Style.SURFACE, 14)
    }

    private fun mark(view: TextView, chosen: Boolean) {
        view.isSelected = chosen // read out by screen readers
        view.background = Style.rounded(this, if (chosen) 0xFF333333.toInt() else Style.SURFACE, 14, if (chosen) -1 else 0)
    }

    private fun link(title: Int, action: () -> Unit) = label(16f, getString(title)).apply {
        gravity = Gravity.CENTER_VERTICAL
        minHeight = dp(48)
        setPadding(dp(4), 0, dp(4), 0)
        setOnClickListener { action() }
    }

    /** One line: what it is on the left, all the choices on the right. */
    private fun segments(title: Int, choices: List<Int>, chosen: () -> Int, pick: (Int) -> Unit) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(label(16f, getString(title)).apply { setPadding(dp(4), 0, 0, 0) }, LinearLayout.LayoutParams(dp(88), WRAP_CONTENT))
        choices.forEachIndexed { i, name ->
            addView(tile(getString(name)).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                contentDescription = "${getString(title)}: ${getString(name)}"
                setOnClickListener { pick(i) }
                refreshers += { mark(this, chosen() == i) }
            }, cell())
        }
    }

    private companion object {
        const val PICK_FONT = 1
        const val FAINT = 0xB3FFFFFF.toInt()
    }
}
