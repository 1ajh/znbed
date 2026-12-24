package app.znbed.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import app.znbed.data.IconStore
import app.znbed.logic.AppEntry
import app.znbed.logic.sectionOf

/** One app: a single text view with the icon as its start drawable, the cheapest row there is. */
class AppRow(context: Context, private val icons: IconStore, private val iconPx: Int, heightPx: Int) : TextView(context) {
    var app: AppEntry? = null
        private set

    init {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, heightPx)
        gravity = Gravity.CENTER_VERTICAL
        setTextColor(-1)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        compoundDrawablePadding = iconPx / 2
        isHapticFeedbackEnabled = true
    }

    fun bind(entry: AppEntry) {
        app = entry
        text = entry.label
        val bitmap = icons.ready(entry)
        setIcon(bitmap?.let { BitmapDrawable(resources, it) })
        if (bitmap == null) icons.load(entry) { if (app == entry) setIcon(BitmapDrawable(resources, it)) }
    }

    private fun setIcon(d: Drawable?) {
        val icon = d ?: android.graphics.drawable.ColorDrawable(0)
        icon.setBounds(0, 0, iconPx, iconPx)
        setCompoundDrawablesRelative(icon, null, null, null)
    }
}

class AppListAdapter(
    private val newRow: () -> AppRow,
    private val onTap: (AppRow) -> Unit,
    private val onHold: (AppRow) -> Unit,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    private var items: List<Any> = emptyList() // Char is a header, AppEntry is an app
    private var headers: Map<Char, Int> = emptyMap()

    /** [apps] in display order. Search results are shown without letter headers. */
    @SuppressLint("NotifyDataSetChanged")
    fun submit(apps: List<AppEntry>, withHeaders: Boolean) {
        val next = ArrayList<Any>(apps.size + 27)
        val at = HashMap<Char, Int>()
        for (app in apps) {
            if (withHeaders) sectionOf(app.label).let { if (it !in at) { at[it] = next.size; next += it } }
            next += app
        }
        if (next == items) return
        items = next
        headers = at
        notifyDataSetChanged()
    }

    fun positionOf(letter: Char): Int? = headers[letter]
    fun firstApp(): AppEntry? = items.firstOrNull { it is AppEntry } as AppEntry?

    override fun getItemCount() = items.size
    override fun getItemViewType(position: Int) = if (items[position] is Char) 0 else 1

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val view: View = if (viewType == 0) header(parent.context) else newRow().also { row ->
            row.setOnClickListener { onTap(row) }
            row.setOnLongClickListener { onHold(row); true }
        }
        return object : RecyclerView.ViewHolder(view) {}
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = items[position]) {
            is AppEntry -> (holder.itemView as AppRow).bind(item)
            else -> (holder.itemView as TextView).text = item.toString()
        }
    }

    private fun header(context: Context) = TextView(context).apply {
        val d = resources.displayMetrics.density
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (40 * d).toInt())
        gravity = Gravity.CENTER_VERTICAL
        setTextColor(0x99FFFFFF.toInt())
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
    }
}
