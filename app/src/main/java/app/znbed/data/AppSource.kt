package app.znbed.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.os.UserManager
import android.provider.MediaStore
import android.util.Log
import app.znbed.logic.AppEntry
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.Executor

/** A launchable app in a given profile (personal or work). */
data class AppRef(val component: ComponentName, val user: UserHandle)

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
        val component = ComponentName.unflattenFromString(key.substringBeforeLast(SEP)) ?: return null
        val serial = key.substringAfterLast(SEP).toLongOrNull() ?: return null
        return users.getUserForSerialNumber(serial)?.let { AppRef(component, it) }
    }

    /** False if the app can't be opened, for example because it was just removed. */
    fun launch(key: String, from: Rect?): Boolean {
        val ref = ref(key) ?: return false
        return try {
            launcherApps.startMainActivity(ref.component, ref.user, from, null)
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
        const val TAG = "znbed"
    }
}
