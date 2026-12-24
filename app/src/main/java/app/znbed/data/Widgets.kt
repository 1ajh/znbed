package app.znbed.data

import android.app.Activity
import android.app.ActivityOptions
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.util.SizeF
import android.view.Gravity
import android.view.View
import android.widget.TextView
import app.znbed.R
import app.znbed.logic.Limits
import app.znbed.logic.SHELF_COLUMNS
import app.znbed.logic.Tile
import app.znbed.logic.colsFor
import app.znbed.logic.tileWidth
import app.znbed.logic.without
import kotlin.math.ceil

/** Everything znbed asks of Android's widget system. Listens only while home is on screen. */
class Widgets(private val context: Context) {
    private val manager = AppWidgetManager.getInstance(context)
    private val density = context.resources.displayMetrics.density
    private val host = object : AppWidgetHost(context, HOST) {
        override fun onCreateView(context: Context, id: Int, info: AppWidgetProviderInfo?): AppWidgetHostView = WidgetView(context)
    }

    fun start() = attempt("listen") { host.startListening() }
    fun stop() = attempt("stop listening") { host.stopListening() }

    fun info(id: Int): AppWidgetProviderInfo? = manager.getAppWidgetInfo(id)

    fun view(context: Context, tile: Tile): View {
        val info = info(tile.id) ?: return message(context, R.string.widget_gone)
        return host.createView(context, tile.id, info)
    }

    /** Tells the widget exactly how much space it has, so its app sends a layout made for it. */
    fun resize(id: Int, widthDp: Float, heightDp: Float) = attempt("resize") {
        manager.updateAppWidgetOptions(id, sizeOptions(widthDp, heightDp))
    }

    /** What the widget declares. A direction it can't resize in is fixed at its own size. */
    fun limits(info: AppWidgetProviderInfo?, shelfDp: Float, gapDp: Float): Limits {
        if (info == null) return Limits()
        fun dp(px: Int) = px / density
        fun cols(px: Int) = colsFor(dp(px), shelfDp, gapDp)
        val wide = info.resizeMode and AppWidgetProviderInfo.RESIZE_HORIZONTAL != 0
        val tall = info.resizeMode and AppWidgetProviderInfo.RESIZE_VERTICAL != 0
        val start = startSize(info, shelfDp, gapDp)
        val least = if (info.minResizeWidth > 0) minOf(info.minResizeWidth, info.minWidth) else info.minWidth
        val low = if (info.minResizeHeight > 0) minOf(info.minResizeHeight, info.minHeight) else info.minHeight
        return Limits(
            minCols = if (wide) cols(least) else start.first,
            maxCols = if (!wide) start.first else if (info.maxResizeWidth >= info.minWidth && info.maxResizeWidth > 0) cols(info.maxResizeWidth) else SHELF_COLUMNS,
            minHeight = if (tall) ceil(dp(low)).toInt().coerceAtLeast(40) else start.second,
            maxHeight = if (!tall) start.second else if (info.maxResizeHeight >= info.minHeight && info.maxResizeHeight > 0) dp(info.maxResizeHeight).toInt().coerceAtLeast(40) else 1000,
            // A square is one size for both directions, so it may go as far as the more flexible one.
            minSide = ceil(maxOf(dp(if (wide) least else info.minWidth), dp(if (tall) low else info.minHeight))).toInt().coerceAtLeast(40),
            maxSide = maxOf(
                if (!wide) tileWidth(start.first, shelfDp, gapDp).toInt() else if (info.maxResizeWidth > 0) dp(info.maxResizeWidth).toInt() else Int.MAX_VALUE,
                if (!tall) start.second else if (info.maxResizeHeight > 0) dp(info.maxResizeHeight).toInt() else Int.MAX_VALUE,
            ),
        )
    }

    /** A widget made for as many cells across as down starts out square. */
    fun startTile(id: Int, info: AppWidgetProviderInfo, shelfDp: Float, gapDp: Float): Tile {
        val (cols, height) = startSize(info, shelfDp, gapDp)
        val square = info.targetCellWidth > 0 && info.targetCellWidth == info.targetCellHeight &&
            (limits(info, shelfDp, gapDp).minSide ?: 0) <= shelfDp
        return Tile(id, info.provider.flattenToString(), cols, if (square) tileWidth(cols, shelfDp, gapDp).toInt() else height, square = square)
    }

    /** Columns and height in dp to begin with. Apps describe sizes in cells of a 4-column home screen. */
    fun startSize(info: AppWidgetProviderInfo, shelfDp: Float, gapDp: Float): Pair<Int, Int> {
        val cols = if (info.targetCellWidth > 0) ceil(info.targetCellWidth * SHELF_COLUMNS / 4f).toInt().coerceAtMost(SHELF_COLUMNS) else 0
        val height = if (info.targetCellHeight > 0) info.targetCellHeight * CELL_DP else 0
        return maxOf(cols, colsFor(info.minWidth / density, shelfDp, gapDp)) to
            maxOf(height, ceil(info.minHeight / density).toInt()).coerceAtLeast(40)
    }

    // --- adding ---

    fun allocate() = host.allocateAppWidgetId()

    fun bind(id: Int, info: AppWidgetProviderInfo) = try {
        manager.bindAppWidgetIdIfAllowed(id, info.profile, info.provider, null)
    } catch (e: RuntimeException) {
        Log.w("znbed", "Couldn't add a widget", e)
        false
    }

    /** Android's own question whether znbed may show widgets. */
    fun bindRequest(id: Int, info: AppWidgetProviderInfo): Intent = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile)

    fun mustConfigure(info: AppWidgetProviderInfo): Boolean {
        val optional = AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL or AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE
        return info.configure != null && info.widgetFeatures and optional != optional
    }

    /** Opens the widget's own setup screen. False if it can't be opened. */
    fun configure(activity: Activity, id: Int, request: Int): Boolean = attempt("set up") {
        val options = if (Build.VERSION.SDK_INT < 34) null else ActivityOptions.makeBasic()
            .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle()
        host.startAppWidgetConfigureActivityForResult(activity, id, 0, request, options)
    }

    /** App widgets belong to one phone, so a backup keeps only those that are still set up here. And how many it dropped. */
    fun keepKnown(config: Config): Pair<Config, Int> {
        val gone = config.tiles.filter { it.id >= 0 && info(it.id)?.provider?.flattenToString() != it.provider }
        return config.copy(tiles = gone.fold(config.tiles) { left, t -> without(left, t.id) }) to gone.size
    }

    /** Every widget Android keeps for znbed. Slow. */
    fun held(): List<Int> {
        var ids = emptyList<Int>()
        attempt("list") { ids = host.appWidgetIds.toList() }
        return ids
    }

    /** Lets go of widgets that are no longer on home. */
    fun free(ids: List<Int>) = ids.filter { it >= 0 }.forEach { attempt("clean up") { host.deleteAppWidgetId(it) } }

    private fun attempt(what: String, action: () -> Unit) = try {
        action()
        true
    } catch (e: RuntimeException) {
        Log.w("znbed", "Widgets: couldn't $what", e)
        false
    }

    companion object {
        private const val HOST = 1
        private const val CELL_DP = 72

        fun sizeOptions(w: Float, h: Float) = Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, w.toInt())
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, w.toInt())
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, h.toInt())
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, h.toInt())
            putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, arrayListOf(SizeF(w, h)))
        }

        fun message(context: Context, text: Int) = TextView(context).apply {
            setText(text)
            setTextColor(0xB3FFFFFF.toInt())
            textSize = 13f
            gravity = Gravity.CENTER
            setBackgroundColor(0xFF1C1C1C.toInt())
        }
    }
}

/** Android's widget view without its built-in margins, and unable to take home down with it. */
private class WidgetView(context: Context) : AppWidgetHostView(context) {
    override fun setAppWidget(id: Int, info: AppWidgetProviderInfo?) {
        super.setAppWidget(id, info)
        setPadding(0, 0, 0, 0)
    }

    override fun getErrorView(): View = Widgets.message(context, R.string.widget_broken)

    override fun onMeasure(widthSpec: Int, heightSpec: Int) = try {
        super.onMeasure(widthSpec, heightSpec)
    } catch (e: RuntimeException) {
        Log.w("znbed", "A widget failed to measure", e)
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), MeasureSpec.getSize(heightSpec))
    }
}
