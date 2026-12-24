package app.znbed.ui

import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.net.Uri
import android.util.Log
import android.view.View
import android.widget.PopupMenu
import app.znbed.R
import app.znbed.data.AppRef
import app.znbed.data.AppSource

interface AppActions {
    fun togglePin(key: String)
    fun rename(key: String)
    fun hide(key: String)
    fun removeShortcut(key: String)
}

/** The long-press menu: the app's own shortcuts first, then what znbed can do with it. */
fun showAppMenu(anchor: View, key: String, pinned: Boolean, source: AppSource, actions: AppActions) {
    val ref = source.ref(key)
    if (ref == null && !source.isShortcut(key)) return
    val context = anchor.context
    val menu = PopupMenu(context, anchor).apply { menu.setGroupDividerEnabled(true) }

    if (ref != null) shortcuts(source.launcherApps, ref).forEach { s ->
        menu.menu.add(0, 0, 0, s.shortLabel ?: s.id).setOnMenuItemClickListener {
            attempt { source.launcherApps.startShortcut(s, null, null) }
        }
    }
    fun item(label: Int, action: () -> Unit) =
        menu.menu.add(1, 0, 1, label).setOnMenuItemClickListener { attempt(action) }

    item(if (pinned) R.string.unpin else R.string.pin) { actions.togglePin(key) }
    item(R.string.rename) { actions.rename(key) }
    if (ref == null) {
        item(R.string.remove) { actions.removeShortcut(key) }
        return menu.show()
    }
    item(R.string.hide) { actions.hide(key) }
    item(R.string.app_info) { source.launcherApps.startAppDetailsActivity(ref.component, ref.user, null, null) }
    item(R.string.uninstall) {
        // Android shows its own confirmation.
        context.startActivity(
            Intent(Intent.ACTION_DELETE, Uri.fromParts("package", ref.component.packageName, null))
                .putExtra(Intent.EXTRA_USER, ref.user),
        )
    }
    menu.show()
}

private fun attempt(action: () -> Unit): Boolean {
    try {
        action()
    } catch (e: RuntimeException) {
        Log.w("znbed", "Menu action failed", e)
    }
    return true
}

/** Android only shares shortcuts with the current home app. */
private fun shortcuts(apps: LauncherApps, ref: AppRef): List<ShortcutInfo> = try {
    if (!apps.hasShortcutHostPermission()) emptyList() else apps.getShortcuts(
        LauncherApps.ShortcutQuery().setActivity(ref.component).setPackage(ref.component.packageName).setQueryFlags(
            LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC,
        ),
        ref.user,
    ).orEmpty().filter { it.isEnabled }.sortedBy { it.rank }.take(5)
} catch (e: RuntimeException) {
    Log.w("znbed", "No shortcuts", e)
    emptyList()
}
