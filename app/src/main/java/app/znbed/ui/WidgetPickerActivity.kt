package app.znbed.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.znbed.R
import java.util.concurrent.Executors

/** Apps that have widgets, then the widgets of the app you pick. */
class WidgetPickerActivity : Activity() {
    private class Group(val name: String, val widgets: List<AppWidgetProviderInfo>)
    private class Item(val name: String, val detail: String, val art: () -> Drawable?, val action: () -> Unit)

    private var groups: List<Group> = emptyList()
    private var open: Group? = null
    private var items: List<Item> = emptyList()
    private lateinit var title: TextView
    private lateinit var list: RecyclerView
    private val loader = Executors.newSingleThreadExecutor()
    private val goUp by lazy { OnBackInvokedCallback { show(null) } }
    private val density by lazy { resources.displayMetrics.density }
    private fun dp(v: Int) = (v * density).toInt()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        title = label(22f).apply { isAccessibilityHeading = true }
        list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = Rows()
            itemAnimator = null
            clipToPadding = false
            setPadding(dp(16), 0, dp(16), dp(16))
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(ImageView(context).apply {
                    setImageResource(R.drawable.ic_back)
                    scaleType = ImageView.ScaleType.CENTER
                    contentDescription = getString(R.string.back)
                    Style.touchable(this)
                    setOnClickListener { up() }
                }, LinearLayout.LayoutParams(dp(48), dp(48)))
                addView(title)
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(dp(4), dp(4), dp(16), dp(4)) })
            addView(list, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            setOnApplyWindowInsetsListener { v, insets ->
                val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(i.left, i.top, i.right, i.bottom)
                WindowInsets.CONSUMED
            }
        })
        title.setText(R.string.add_widget)
        loader.execute {
            val found = load()
            runOnUiThread { if (!isDestroyed) { groups = found; show(null) } }
        }
    }

    override fun onDestroy() {
        loader.shutdownNow()
        super.onDestroy()
    }

    private fun load(): List<Group> {
        val manager = AppWidgetManager.getInstance(this)
        val users = getSystemService(android.content.pm.LauncherApps::class.java).profiles
        return users.flatMap { manager.getInstalledProvidersForProfile(it) }
            .filter { it.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0 }
            .filter { it.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_HIDE_FROM_PICKER == 0 }
            .groupBy { it.provider.packageName to it.profile }
            .map { (app, widgets) -> Group(packageManager.getUserBadgedLabel(appName(app.first), app.second).toString(), widgets) }
            .sortedBy { it.name.lowercase() }
    }

    private fun appName(name: String): CharSequence = try {
        packageManager.getApplicationInfo(name, 0).loadLabel(packageManager)
    } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
        name
    }

    @SuppressLint("NotifyDataSetChanged")
    private fun show(group: Group?) {
        if (Build.VERSION.SDK_INT >= 33 && (group == null) != (open == null)) {
            if (group != null) onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, goUp)
            else onBackInvokedDispatcher.unregisterOnBackInvokedCallback(goUp)
        }
        open = group
        title.text = group?.name ?: getString(R.string.add_widget)
        items = group?.widgets?.map { w ->
            Item(w.loadLabel(packageManager).orEmpty(), w.loadDescription(this)?.toString().orEmpty(),
                { w.loadPreviewImage(this, 0) ?: w.loadIcon(this, 0) }) { pick(w) }
        } ?: (Own.entries.map { own ->
            Item(getString(own.title), getString(own.detail), { getDrawable(R.drawable.ic_z) }) {
                setResult(RESULT_OK, Intent().putExtra(OWN, own.name))
                finish()
            }
        } + groups.map { g ->
            Item(g.name, resources.getQuantityString(R.plurals.widgets, g.widgets.size, g.widgets.size),
                { g.widgets[0].loadIcon(this, 0) }) { show(g) }
        })
        list.adapter!!.notifyDataSetChanged()
        list.scrollToPosition(0)
    }

    private fun up() = if (open != null) show(null) else finish()

    @Deprecated("Used on Android 12 only")
    @SuppressLint("MissingSuperCall", "GestureBackNavigation")
    override fun onBackPressed() = up()

    private fun pick(info: AppWidgetProviderInfo) {
        setResult(RESULT_OK, Intent()
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile))
        finish()
    }

    private fun label(sp: Float) = TextView(this).apply {
        setTextColor(-1)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
    }

    companion object {
        const val OWN = "own"
    }

    private inner class Row(val box: LinearLayout, val art: ImageView, val name: TextView, val detail: TextView) : RecyclerView.ViewHolder(box)

    private inner class Rows : RecyclerView.Adapter<Row>() {
        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, type: Int): Row {
            val art = ImageView(parent.context).apply { scaleType = ImageView.ScaleType.FIT_CENTER; adjustViewBounds = false }
            val name = label(17f)
            val detail = label(14f).apply { setTextColor(0xB3FFFFFF.toInt()); maxLines = 3 }
            val box = LinearLayout(parent.context).apply {
                layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(8), dp(4), dp(8))
                Style.touchable(this)
                addView(art)
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(name)
                    addView(detail)
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(16) })
            }
            return Row(box, art, name, detail)
        }

        override fun onBindViewHolder(row: Row, i: Int) {
            val item = items[i]
            val side = if (open == null) dp(40) else dp(112)
            row.art.layoutParams = LinearLayout.LayoutParams(side, side)
            row.name.text = item.name
            row.detail.text = item.detail
            row.detail.visibility = if (item.detail.isEmpty()) View.GONE else View.VISIBLE
            row.box.setOnClickListener { item.action() }
            row.art.setImageDrawable(null)
            row.art.tag = item
            loader.execute {
                val art = try { item.art() } catch (_: RuntimeException) { null }
                runOnUiThread { if (row.art.tag === item) row.art.setImageDrawable(art) }
            }
        }
    }
}
