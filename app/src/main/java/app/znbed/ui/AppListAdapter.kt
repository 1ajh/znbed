package app.znbed.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import app.znbed.data.IconStore
import app.znbed.logic.AppEntry
import app.znbed.logic.sectionOf

/** One app: a single full-width text view with its icon, the cheapest row there is. */
class AppRow(context: Context, private val icons: IconStore, private val style: Style, heightPx: Int) : TextView(context) {
    var app: AppEntry? = null
        private set

    /** Shown in the margin on the first app of each letter, so letters take no rows of their own. */
    private var letter: Char? = null
    private val letterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x99FFFFFF.toInt()
        textAlign = Paint.Align.CENTER
        typeface = this@AppRow.style.typeface
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13f, resources.displayMetrics)
    }

    init {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, heightPx)
        setPadding(style.left, 0, style.right, 0)
        gravity = Gravity.CENTER_VERTICAL
        style.apply(this, style.look.text.row)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        compoundDrawablePadding = style.dp(14)
    }

    fun bind(entry: AppEntry, letter: Char? = null) {
        app = entry
        this.letter = letter
        text = entry.label
        val bitmap = icons.ready(entry)
        setIcon(bitmap?.let { BitmapDrawable(resources, it) } ?: ColorDrawable(0))
        if (bitmap == null) icons.load(entry) { if (app == entry) setIcon(BitmapDrawable(resources, it)) }
    }

    private fun setIcon(icon: android.graphics.drawable.Drawable) {
        icon.setBounds(0, 0, style.icon, style.icon)
        setCompoundDrawables(icon, null, null, null)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        letter?.let {
            val y = (height - letterPaint.ascent() - letterPaint.descent()) / 2
            canvas.drawText(it.toString(), (style.left - style.dp(Style.MARGIN_DP / 2)).toFloat(), y, letterPaint)
        }
    }
}

class AppListAdapter(
    private val newRow: () -> AppRow,
    private val onTap: (AppRow) -> Unit,
    private val onHold: (AppRow) -> Unit,
) : RecyclerView.Adapter<AppListAdapter.Holder>() {
    class Holder(val row: AppRow) : RecyclerView.ViewHolder(row)

    private var apps: List<AppEntry> = emptyList()
    private var sections: List<Char> = emptyList() // one per app; empty while searching

    /** Apps outside this letter are dimmed. */
    var focus: Char? = null
        private set

    /** [items] in display order. Search results have no letters. */
    @SuppressLint("NotifyDataSetChanged")
    fun submit(items: List<AppEntry>, withLetters: Boolean) {
        val next = if (withLetters) items.map { sectionOf(it.label) } else emptyList()
        if (items == apps && next == sections) return
        apps = items
        sections = next
        notifyDataSetChanged()
    }

    /** Position of the letter's first app and how many apps it has. */
    fun section(letter: Char): Pair<Int, Int>? =
        sections.indexOf(letter).takeIf { it >= 0 }?.let { it to sections.count { c -> c == letter } }

    fun first(): AppEntry? = apps.firstOrNull()

    /** Changes only the rows on screen; rows bound later pick it up themselves. */
    fun focusOn(letter: Char?, list: RecyclerView) {
        if (letter == focus) return
        focus = letter
        for (i in 0 until list.childCount) {
            val holder = list.getChildViewHolder(list.getChildAt(i)) as Holder
            holder.row.alpha = alphaAt(holder.bindingAdapterPosition)
        }
    }

    private fun alphaAt(position: Int) =
        if (focus == null || sections.getOrNull(position) == null || sections[position] == focus) 1f else 0.3f

    override fun getItemCount() = apps.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(newRow()).also { h ->
        h.row.setOnClickListener { onTap(h.row) }
        h.row.setOnLongClickListener { onHold(h.row); true }
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val letter = sections.getOrNull(position)
        holder.row.bind(apps[position], letter?.takeIf { position == 0 || sections[position - 1] != it })
        holder.row.alpha = alphaAt(position)
    }
}
