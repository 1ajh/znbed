package app.znbed.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.Log
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.io.IOException

/** How icons are drawn. The setting is one of these, or [PACK] followed by a package name. */
object Icons {
    const val CALM = "calm"
    const val ORIGINAL = "original"
    const val NONE = "none"
    const val PACK = "pack:"

    /** The markers icon packs declare so launchers can find them. Also listed in the manifest. */
    private val packActions = listOf(
        "com.novalauncher.THEME", "org.adw.launcher.THEMES", "com.gau.go.launcherex.theme", "com.anddoes.launcher.THEME",
    )

    /** Installed icon packs: setting value to name. */
    fun packs(context: Context): List<Pair<String, String>> = packActions
        .flatMap { context.packageManager.queryIntentActivities(Intent(it), 0) }
        .distinctBy { it.activityInfo.packageName }
        .map { PACK + it.activityInfo.packageName to it.activityInfo.applicationInfo.loadLabel(context.packageManager).toString() }
        .sortedBy { it.second.lowercase() }

    fun original(icon: Drawable, size: Int): Bitmap = bitmap(size) { icon.drawIn(it, 0, size) }

    /**
     * No color, one shape: a light symbol on a dark disc. Uses the app's own single-color symbol
     * where it has one, otherwise makes one from the front layer of its icon.
     */
    fun calm(icon: Drawable, size: Int): Bitmap {
        val adaptive = icon as? AdaptiveIconDrawable
        // Icon layers have a 25% bleed on each side; a little more zoom keeps symbols legible.
        val bleed = size * 3 / 10
        val own = if (Build.VERSION.SDK_INT >= 33) adaptive?.monochrome else null
        val symbol = when {
            own != null -> bitmap(size) { own.mutate().setTint(Color.WHITE); own.drawIn(it, -bleed, size + bleed) }
            adaptive?.foreground != null -> soften(bitmap(size) { adaptive.foreground.drawIn(it, -bleed, size + bleed) })
            else -> soften(original(icon, size))
        }
        return bitmap(size) { canvas ->
            val smooth = Paint(Paint.ANTI_ALIAS_FLAG)
            canvas.drawCircle(size / 2f, size / 2f, size / 2f, smooth.apply { color = DISC })
            canvas.saveLayer(null, null)
            canvas.drawBitmap(symbol, 0f, 0f, null)
            val outside = Path().apply {
                addCircle(size / 2f, size / 2f, size / 2f, Path.Direction.CW)
                fillType = Path.FillType.INVERSE_WINDING
            }
            canvas.drawPath(outside, smooth.apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) })
            canvas.restore()
        }
    }

    /**
     * Grays a picture so it reads on the dark disc: dark symbols are flipped to light, and
     * pictures that fill the whole disc are toned down so they don't glare next to the others.
     */
    private fun soften(picture: Bitmap): Bitmap {
        val w = picture.width
        val px = IntArray(w * w).also { picture.getPixels(it, 0, w, 0, 0, w, w) }
        fun light(c: Int) = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000
        var solid = 0
        var sum = 0L
        for (c in px) if (Color.alpha(c) > 128) { solid++; sum += light(c) }
        if (solid == 0) return picture
        val mean = (sum / solid).toInt()
        val fills = solid > px.size * 0.7 // a circle covers 78% of its square
        val flip = !fills && mean < 110
        val target = if (fills) 90f else 225f
        val base = (if (flip) 255 - mean else mean).coerceAtLeast(1)
        for (i in px.indices) {
            val value = if (flip) 255 - light(px[i]) else light(px[i])
            val gray = (value * target / base).toInt().coerceIn(0, if (fills) 200 else 255)
            px[i] = Color.argb(Color.alpha(px[i]), gray, gray, gray)
        }
        return Bitmap.createBitmap(px, w, w, Bitmap.Config.ARGB_8888)
    }

    private const val DISC = 0xFF262626.toInt()

    fun Drawable.drawIn(canvas: Canvas, from: Int, to: Int) {
        setBounds(from, from, to, to)
        draw(canvas)
    }

    inline fun bitmap(size: Int, draw: (Canvas) -> Unit): Bitmap =
        Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { draw(Canvas(it)) }
}

/** What an icon pack's appfilter.xml says. */
class PackFilter(
    val icons: Map<ComponentName, String>,
    val backs: List<String>, val masks: List<String>, val overs: List<String>, val scale: Float,
) {
    companion object {
        /** Packs list tens of thousands of apps, so only the ones [keep] accepts are held. */
        fun parse(xml: XmlPullParser, keep: (packageName: String) -> Boolean): PackFilter {
            val icons = HashMap<ComponentName, String>()
            val backs = ArrayList<String>(); val masks = ArrayList<String>(); val overs = ArrayList<String>()
            var scale = 1f
            fun images(into: MutableList<String>) {
                for (i in 0 until xml.attributeCount) if (xml.getAttributeName(i).startsWith("img")) into += xml.getAttributeValue(i)
            }
            while (xml.next() != XmlPullParser.END_DOCUMENT) {
                if (xml.eventType != XmlPullParser.START_TAG) continue
                when (xml.name) {
                    "item" -> {
                        val component = xml.getAttributeValue(null, "component") ?: continue
                        val drawable = xml.getAttributeValue(null, "drawable") ?: continue
                        val flat = component.substringAfter('{', "").substringBefore('}')
                        if (!keep(flat.substringBefore('/'))) continue
                        ComponentName.unflattenFromString(flat)?.let { icons.putIfAbsent(it, drawable) }
                    }
                    "iconback" -> images(backs)
                    "iconmask" -> images(masks)
                    "iconupon" -> images(overs)
                    "scale" -> scale = xml.getAttributeValue(null, "factor")?.toFloatOrNull()?.coerceIn(0.2f, 1.5f) ?: 1f
                }
            }
            return PackFilter(icons, backs, masks, overs, scale)
        }
    }
}

/** An installed icon pack. Used from background threads only. */
class IconPack private constructor(private val name: String, private val res: Resources, private val installed: () -> Set<String>) {
    private var known: Set<String> = emptySet()
    private var filter = PackFilter(emptyMap(), emptyList(), emptyList(), emptyList(), 1f)

    /** The pack's icon for an app, its frame around the app's own icon, or null if it has neither. */
    @Synchronized fun draw(component: ComponentName, own: Drawable, size: Int): Bitmap? {
        if (component.packageName !in known) load(installed() + component.packageName)
        filter.icons[component]?.let(::drawable)?.let { return Icons.original(it, size) }
        val pick = component.hashCode() and Int.MAX_VALUE
        fun image(from: List<String>) = if (from.isEmpty()) null else drawable(from[pick % from.size])
        val back = image(filter.backs) ?: return null
        val icon = Icons.bitmap(size) { c ->
            val inset = (size * (1 - filter.scale) / 2).toInt()
            with(Icons) { own.drawIn(c, inset, size - inset) }
            image(filter.masks)?.let { c.drawBitmap(Icons.original(it, size), 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) }) }
        }
        return Icons.bitmap(size) { c ->
            with(Icons) {
                back.drawIn(c, 0, size)
                c.drawBitmap(icon, 0f, 0f, null)
                image(filter.overs)?.drawIn(c, 0, size)
            }
        }
    }

    private fun load(packages: Set<String>) {
        known = packages
        try {
            filter = open { PackFilter.parse(it) { pkg -> pkg in packages } } ?: filter
        } catch (e: XmlPullParserException) {
            Log.w("znbed", "Can't read icon pack $name", e)
        } catch (e: IOException) {
            Log.w("znbed", "Can't read icon pack $name", e)
        }
    }

    /** Packs keep the list in res/xml or in assets. */
    private fun <T> open(read: (XmlPullParser) -> T): T? {
        @Suppress("DiscouragedApi") val id = res.getIdentifier("appfilter", "xml", name)
        if (id != 0) return res.getXml(id).use(read)
        return res.assets.open("appfilter.xml").use { stream -> read(Xml.newPullParser().apply { setInput(stream, null) }) }
    }

    @Suppress("DiscouragedApi")
    private fun drawable(image: String): Drawable? = try {
        res.getIdentifier(image, "drawable", name).takeIf { it != 0 }?.let { res.getDrawable(it, null) }
    } catch (_: Resources.NotFoundException) {
        null
    }

    companion object {
        /** Null if the pack isn't installed. The version makes cached icons refresh when it updates. */
        fun open(context: Context, name: String, installed: () -> Set<String>): Pair<IconPack, Long>? = try {
            val pm = context.packageManager
            IconPack(name, pm.getResourcesForApplication(name), installed) to pm.getPackageInfo(name, 0).lastUpdateTime
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
    }
}
