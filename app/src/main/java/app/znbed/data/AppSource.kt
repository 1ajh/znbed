package app.znbed.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.os.UserManager
import android.provider.MediaStore
import android.util.DisplayMetrics
import android.util.Log
import app.znbed.logic.AppEntry
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.Executor

/** Something an app put on home itself, such as a website from your browser. */
data class ShortcutRef(val pkg: String, val id: String, val user: UserHandle)

/** A launchable app in a given profile (personal or work). */
data class AppRef(val component: ComponentName, val user: UserHandle)

/** [size] is the app itself, without its data. */
data class AppDetails(val version: String, val size: Long, val updated: Long)

class AppSource(private val context: Context, private val io: Executor) {
    val launcherApps: LauncherApps = context.getSystemService(LauncherApps::class.java)
    private val users = context.getSystemService(UserManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val snapshot = File(context.filesDir, "apps.json")

    var onPackagesChanged: () -> Unit = {}

    /** Last known apps, read from disk so the first frame doesn't wait for the system. */
    fun cached(): List<AppEntry> = try {
        val a = JSONArray(snapshot.readText())
        List(a.length()) { i -> a.getJSONObject(i).let { AppEntry(it.getString("k"), it.getString("l"), it.getString("v")) } }
    } catch (_: IOException) {
        emptyList()
    } catch (_: JSONException) {
        emptyList()
    }

    /** Reads the real list in the background, then calls [done] on the main thread. */
    fun refresh(done: (apps: List<AppEntry>, defaults: List<String>) -> Unit) = io.execute {
        try {
            val apps = launcherApps.profiles
                .flatMap { launcherApps.getActivityList(null, it) }
                .filter { it.componentName.packageName != context.packageName }
                .map { AppEntry(keyOf(it.componentName, it.user), it.label.toString(), versionOf(it)) }
                .let { if (it.isEmpty()) it else it + shortcuts() }
            // Android always has launchable apps, so an empty answer is a glitch: keep what we have.
            if (apps.isNotEmpty()) {
                if (apps != cached()) save(apps)
                val defaults = defaultApps(apps)
                main.post { done(apps, defaults) }
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "App refresh failed; keeping the last list", e)
        } catch (e: IOException) {
            Log.w(TAG, "Couldn't save the app list", e)
        }
    }

    fun ref(key: String): AppRef? {
        if (isShortcut(key)) return null
        val component = ComponentName.unflattenFromString(key.substringBeforeLast(SEP)) ?: return null
        val serial = key.substringAfterLast(SEP).toLongOrNull() ?: return null
        return users.getUserForSerialNumber(serial)?.let { AppRef(component, it) }
    }

    fun isShortcut(key: String) = key.startsWith(SHORTCUT)

    fun shortcut(key: String): ShortcutRef? {
        if (!isShortcut(key)) return null
        val flat = key.removePrefix(SHORTCUT).substringBeforeLast(SEP)
        val user = key.substringAfterLast(SEP).toLongOrNull()?.let(users::getUserForSerialNumber) ?: return null
        return ShortcutRef(flat.substringBefore('/'), flat.substringAfter('/'), user)
    }

    fun shortcutKey(s: ShortcutInfo) = "$SHORTCUT${s.`package`}/${s.id}$SEP${users.getSerialNumberForUser(s.userHandle)}"

    /** Android only tells the current home app about these. */
    private fun shortcuts(): List<AppEntry> = pinned(null, null).map {
        AppEntry(shortcutKey(it), (it.shortLabel ?: it.longLabel ?: it.id).toString(), Integer.toHexString(it.lastChangedTimestamp.hashCode()))
    }

    private fun pinned(pkg: String?, id: String?): List<ShortcutInfo> = try {
        if (!launcherApps.hasShortcutHostPermission()) emptyList() else launcherApps.profiles.flatMap { user ->
            val query = LauncherApps.ShortcutQuery().setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED)
            if (pkg != null) query.setPackage(pkg)
            if (id != null) query.setShortcutIds(listOf(id))
            launcherApps.getShortcuts(query, user).orEmpty()
        }.filter { it.isEnabled }
    } catch (e: RuntimeException) { // locked work profile, or no longer the home app
        Log.w(TAG, "No pinned shortcuts", e)
        emptyList()
    }

    fun icon(key: String): Drawable? {
        val s = shortcut(key)
        if (s != null) return pinned(s.pkg, s.id).find { it.userHandle == s.user }?.let { launcherApps.getShortcutIconDrawable(it, 0) }
        val ref = ref(key) ?: return null
        return launcherApps.resolveActivity(Intent().setComponent(ref.component), ref.user)?.getIcon(0)
    }

    /** The icon inside the app itself, before the phone or its theme changes it. Null if it can't be read. */
    fun plainIcon(key: String): Drawable? {
        val ref = ref(key) ?: return null
        return try {
            val info = launcherApps.resolveActivity(Intent().setComponent(ref.component), ref.user)?.activityInfo ?: return null
            val res = context.packageManager.getResourcesForApplication(info.applicationInfo)
            info.iconResource.takeIf { it != 0 }?.let { res.getDrawableForDensity(it, DisplayMetrics.DENSITY_XXXHIGH, null) }
        } catch (e: PackageManager.NameNotFoundException) {
            Log.w(TAG, "No own icon for $key", e)
            null
        } catch (e: RuntimeException) { // missing or broken resources
            Log.w(TAG, "No own icon for $key", e)
            null
        }
    }

    /** What's worth knowing about an app before you change it. Read in the background, given on the main thread. */
    fun details(key: String, done: (AppDetails) -> Unit) = io.execute {
        val ref = ref(key) ?: return@execute
        try {
            val pkg = ref.component.packageName
            val app = launcherApps.getApplicationInfo(pkg, 0, ref.user)
            val files = listOfNotNull(app.sourceDir) + app.splitSourceDirs.orEmpty()
            val info = context.packageManager.getPackageInfo(pkg, 0)
            val d = AppDetails(info.versionName.orEmpty(), files.sumOf { File(it).length() }, info.lastUpdateTime)
            main.post { done(d) }
        } catch (e: PackageManager.NameNotFoundException) {
            Log.w(TAG, "No details for $key", e)
        } catch (e: RuntimeException) {
            Log.w(TAG, "No details for $key", e)
        }
    }

    /** Apps that came with the phone can't be uninstalled. */
    fun canUninstall(ref: AppRef): Boolean = try {
        launcherApps.getApplicationInfo(ref.component.packageName, 0, ref.user).flags and ApplicationInfo.FLAG_SYSTEM == 0
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    /** An app's own shortcuts with their pictures, for its menu. Android only shares them with the current home app. */
    fun actions(key: String, done: (List<Pair<ShortcutInfo, Drawable?>>) -> Unit) = io.execute {
        val ref = ref(key) ?: return@execute
        try {
            if (!launcherApps.hasShortcutHostPermission()) return@execute
            val query = LauncherApps.ShortcutQuery().setActivity(ref.component).setPackage(ref.component.packageName)
                .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC)
            // What the app always offers comes before what it adds as you use it, such as recent chats.
            val found = launcherApps.getShortcuts(query, ref.user).orEmpty().filter { it.isEnabled }
                .sortedWith(compareBy({ !it.isDeclaredInManifest }, { it.rank })).take(MAX_ACTIONS)
                .map { it to launcherApps.getShortcutIconDrawable(it, 0) }
            if (found.isNotEmpty()) main.post { done(found) }
        } catch (e: RuntimeException) {
            Log.w(TAG, "No shortcuts", e)
        }
    }

    fun user(key: String): UserHandle? = shortcut(key)?.user ?: ref(key)?.user

    fun removeShortcut(key: String) {
        val s = shortcut(key) ?: return
        val keep = pinned(s.pkg, null).filter { it.userHandle == s.user && it.id != s.id }.map { it.id }
        launcherApps.pinShortcuts(s.pkg, keep, s.user)
        onPackagesChanged()
    }

    /** False if the app can't be opened, for example because it was just removed. */
    fun launch(key: String, from: Rect?): Boolean {
        val s = shortcut(key)
        val ref = ref(key)
        if (s == null && ref == null) return false
        return try {
            if (s != null) launcherApps.startShortcut(s.pkg, s.id, from, null, s.user)
            else launcherApps.startMainActivity(ref!!.component, ref.user, from, null)
            true
        } catch (e: RuntimeException) {
            Log.w(TAG, "Couldn't open $key", e)
            false
        }
    }

    fun start() = launcherApps.registerCallback(callback, main)
    fun stop() = launcherApps.unregisterCallback(callback)

    private fun save(apps: List<AppEntry>) = writeAtomically(
        snapshot,
        JSONArray(apps.map { JSONObject().put("k", it.key).put("l", it.label).put("v", it.iconVersion) }).toString(),
    )

    private fun keyOf(c: ComponentName, user: UserHandle) =
        c.flattenToString() + SEP + users.getSerialNumberForUser(user)

    /** The install path changes on every app update; the fingerprint covers system updates. */
    private fun versionOf(info: LauncherActivityInfo) =
        Integer.toHexString((info.applicationInfo.sourceDir + Build.FINGERPRINT).hashCode())

    /** Phone, messages, browser and camera, so home is useful before you've launched anything. */
    private fun defaultApps(apps: List<AppEntry>): List<String> = listOf(
        Intent(Intent.ACTION_DIAL),
        Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")),
        Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE),
        Intent(MediaStore.ACTION_IMAGE_CAPTURE),
    ).mapNotNull { intent ->
        val pkg = context.packageManager.resolveActivity(intent, 0)?.activityInfo?.packageName
        apps.firstOrNull { it.key.startsWith("$pkg/") }?.key
    }.distinct()

    private val callback = object : LauncherApps.Callback() {
        override fun onPackageRemoved(packageName: String, user: UserHandle) = onPackagesChanged()
        override fun onPackageAdded(packageName: String, user: UserHandle) = onPackagesChanged()
        override fun onPackageChanged(packageName: String, user: UserHandle) = onPackagesChanged()
        override fun onPackagesAvailable(names: Array<String>, user: UserHandle, replacing: Boolean) = onPackagesChanged()
        override fun onPackagesUnavailable(names: Array<String>, user: UserHandle, replacing: Boolean) = onPackagesChanged()
    }

    private companion object {
        const val SEP = '#'
        const val MAX_ACTIONS = 4
        const val SHORTCUT = "shortcut:"
        const val TAG = "znbed"
    }
}
