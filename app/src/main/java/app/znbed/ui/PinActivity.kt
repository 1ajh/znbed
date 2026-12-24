package app.znbed.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.drawable.InsetDrawable
import android.os.Bundle
import app.znbed.R
import app.znbed.ZnbedApp
import app.znbed.logic.MAX_PINS

/**
 * Android opens this when an app asks to put something on home, such as a website from your
 * browser. Nothing is added until you say so.
 */
class PinActivity : Activity() {
    private val app get() = application as ZnbedApp

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val request = getSystemService(LauncherApps::class.java).getPinItemRequest(intent)
        if (request == null || !request.isValid) return finish()
        val shortcut = request.shortcutInfo
        val widget = request.getAppWidgetProviderInfo(this)
        val name = shortcut?.let { it.shortLabel ?: it.longLabel ?: it.id } ?: widget?.loadLabel(packageManager) ?: return finish()
        val icon = if (shortcut != null) app.source.launcherApps.getShortcutIconDrawable(shortcut, 0) else widget?.loadIcon(this, 0)
        AlertDialog.Builder(this)
            .setTitle(name)
            .setIcon(icon?.let { InsetDrawable(it, 0) })
            .setMessage(R.string.add_to_home)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.add) { _, _ -> if (request.isValid) { if (shortcut != null) add(request) else offer(request) } }
            .setOnDismissListener { finish() }
            .show()
    }

    private fun add(request: LauncherApps.PinItemRequest) {
        val key = app.source.shortcutKey(request.shortcutInfo ?: return)
        if (!request.accept()) return
        val config = app.config
        // With home already full it still lands in the list, under its letter.
        if (key !in config.pins && config.pins.count { k -> app.installed.any { it.key == k } } < MAX_PINS) app.save(config.copy(pins = config.pins + key))
        app.source.onPackagesChanged()
    }

    /** Widgets need a size and a place, which is home's job. */
    private fun offer(request: LauncherApps.PinItemRequest) {
        app.offeredWidget = request
        startActivity(Intent(this, HomeActivity::class.java))
    }
}
