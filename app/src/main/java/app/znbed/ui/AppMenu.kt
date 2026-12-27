package app.znbed.ui

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.net.Uri
import android.text.TextUtils
import android.text.format.DateUtils
import android.text.format.Formatter
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import app.znbed.R
import app.znbed.data.AppSource

interface AppActions {
    fun togglePin(key: String)
    fun rename(key: String)
    fun hide(key: String)
    fun removeShortcut(key: String)
    fun reorder()
}

/**
 * What you get by holding an app: which one it is, what the app itself offers, and what znbed can do with
 * it in one short row, so the whole menu always fits on screen.
 */
class AppMenu(private val row: AppRow, private val key: String, private val pinned: Boolean, private val onHome: Boolean,
    private val source: AppSource, private val actions: AppActions) {
    private val context: Context = row.context
    private val density = context.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()
    private val ref = source.ref(key)
    private val offers = column()
    private val about = label(13f, " ").apply { setTextColor(FAINT) }
    private val content = column().apply { setPadding(dp(6), dp(6), dp(6), dp(6)) }
    private val popup = PopupWindow(ScrollView(context).apply { isVerticalScrollBarEnabled = false; addView(content) }, 0, WRAP_CONTENT, true).apply {
        setBackgroundDrawable(context.getDrawable(R.drawable.menu))
        elevation = 8 * density
    }

    fun show(): AppMenu? {
        if (ref == null && !source.isShortcut(key)) return null
        content.accessibilityPaneTitle = row.text
        content.addView(header())
        content.addView(offers)
        content.addView(buttons())
        place()
        if (ref == null) return this
        source.details(key) { d ->
            about.text = listOf(Formatter.formatShortFileSize(context, d.size), context.getString(R.string.updated,
                DateUtils.formatDateTime(context, d.updated, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH))).joinToString(" · ")
        }
        source.actions(key) { found ->
            if (!popup.isShowing) return@actions
            found.forEach { (s, icon) ->
                offers.addView(offer(s.shortLabel ?: s.id, icon) { source.launcherApps.startShortcut(s, null, null) })
            }
            place()
        }
        return this
    }

    fun dismiss() = popup.dismiss()

    val view: View get() = content

    /** Beside the app, never over it if there is room: below, or else above. */
    private fun place() {
        val screen = Rect().also(row::getWindowVisibleDisplayFrame)
        val at = IntArray(2).also(row::getLocationInWindow)
        val gap = dp(4)
        val width = minOf(dp(WIDTH), row.rootView.width - 2 * dp(8))
        content.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        val room = screen.height() - 2 * gap
        val height = minOf(content.measuredHeight, room)
        val y = when {
            at[1] + row.height + gap + height <= screen.bottom -> at[1] + row.height + gap
            at[1] - gap - height >= screen.top -> at[1] - gap - height
            else -> screen.bottom - gap - height
        }
        val x = (row.paddingLeft - dp(14)).coerceIn(dp(8), maxOf(dp(8), row.rootView.width - width - dp(8)))
        if (popup.isShowing) return popup.update(x, y, width, height)
        popup.width = width
        popup.height = height
        popup.showAtLocation(row, Gravity.TOP or Gravity.LEFT, x, y)
    }

    private fun header() = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(10), dp(8), dp(10), dp(8))
        row.compoundDrawables[0]?.constantState?.newDrawable(resources)?.let { icon ->
            addView(ImageView(context).apply { setImageDrawable(icon) }, LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(12) })
        }
        addView(column().apply {
            addView(label(16f, row.text).apply { isAccessibilityHeading = true })
            if (ref != null) addView(about)
            if (onHome) addView(label(13f, context.getString(R.string.drag_hint)).apply { setTextColor(FAINT) })
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    }

    /** Something the app itself can do. */
    private fun offer(name: CharSequence, icon: Drawable?, action: () -> Unit) = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(10), 0, dp(10), 0)
        minimumHeight = dp(48)
        addView(ImageView(context).apply { setImageDrawable(icon) }, LinearLayout.LayoutParams(dp(26), dp(26)).apply { setMargins(dp(2), 0, dp(14), 0) })
        addView(label(15f, name), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        Style.touchable(this)
        setOnClickListener { run(action) }
    }

    private fun buttons() = LinearLayout(context).apply {
        isBaselineAligned = false
        fun button(name: Int, icon: Int, action: () -> Unit) = addView(column().apply {
            gravity = Gravity.CENTER
            setPadding(dp(2), dp(8), dp(2), dp(8))
            addView(ImageView(context).apply { setImageResource(icon) }, LinearLayout.LayoutParams(dp(22), dp(22)))
            addView(label(12f, context.getString(name)).apply {
                gravity = Gravity.CENTER
                setAutoSizeTextTypeUniformWithConfiguration(7, 12, 1, TypedValue.COMPLEX_UNIT_SP)
            }, LinearLayout.LayoutParams(MATCH_PARENT, dp(20)).apply { topMargin = dp(4) })
            Style.touchable(this)
            setOnClickListener { run(action) }
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))

        button(if (pinned) R.string.unpin else R.string.pin, R.drawable.ic_pin) { actions.togglePin(key) }
        if (onHome) button(R.string.reorder, R.drawable.ic_reorder) { actions.reorder() }
        button(R.string.rename, R.drawable.ic_rename) { actions.rename(key) }
        if (ref == null) return@apply button(R.string.remove, R.drawable.ic_uninstall) { actions.removeShortcut(key) }
        button(R.string.hide, R.drawable.ic_hide) { actions.hide(key) }
        button(R.string.app_info, R.drawable.ic_info) { source.launcherApps.startAppDetailsActivity(ref.component, ref.user, null, null) }
        if (source.canUninstall(ref)) button(R.string.uninstall, R.drawable.ic_uninstall) {
            // Android shows its own confirmation.
            context.startActivity(Intent(Intent.ACTION_DELETE, Uri.fromParts("package", ref.component.packageName, null)).putExtra(Intent.EXTRA_USER, ref.user))
        }
    }

    private fun run(action: () -> Unit) {
        dismiss()
        try {
            action()
        } catch (e: RuntimeException) {
            Log.w("znbed", "Menu action failed", e)
        }
    }

    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    private fun label(sp: Float, value: CharSequence) = TextView(context).apply {
        text = value
        setTextColor(ColorStateList.valueOf(-1))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private companion object {
        const val WIDTH = 332
        const val FAINT = 0xB3FFFFFF.toInt()
    }
}
