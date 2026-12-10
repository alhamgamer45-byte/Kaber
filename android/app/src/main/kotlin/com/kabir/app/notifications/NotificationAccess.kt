package com.kabir.app.notifications

import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.kabir.core.NotifItem
import com.kabir.core.NotifPrefs

/** Per-app opt-in stored on the phone. Default: off, no apps. */
class NotifPrefsRepository(context: Context) {
    private val p = context.getSharedPreferences("notif", Context.MODE_PRIVATE)
    var enabled: Boolean get() = p.getBoolean("enabled", false); set(v) { p.edit().putBoolean("enabled", v).apply() }
    var allowed: Set<String> get() = p.getStringSet("allowed", emptySet()) ?: emptySet(); set(v) { p.edit().putStringSet("allowed", v).apply() }
    var blocked: String get() = p.getString("blocked", "") ?: ""; set(v) { p.edit().putString("blocked", v.take(300)).apply() }
    fun toCore() = NotifPrefs(enabled, allowed, blocked.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet())
}

/** Notification text lives in memory only (never written to disk) and only for apps the user allowed. */
object NotificationStore {
    private val items = ArrayDeque<NotifItem>()
    private val apps = linkedMapOf<String, String>()

    @Synchronized fun seenApp(pkg: String, label: String) { apps[pkg] = label }
    @Synchronized fun knownApps(): Map<String, String> = apps.toMap()
    @Synchronized fun add(n: NotifItem) { items.addLast(n); while (items.size > 60) items.removeFirst() }
    @Synchronized fun snapshot(): List<NotifItem> = items.toList()
    @Synchronized fun clear() { items.clear() }
    @Synchronized fun forget(pkg: String) { items.removeAll { it.pkg == pkg } }

    fun listenerEnabled(context: Context): Boolean =
        Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")?.contains(context.packageName) == true
}

class KabirNotificationListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.isOngoing || sbn.packageName == packageName) return
        val label = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString() }.getOrDefault(sbn.packageName)
        NotificationStore.seenApp(sbn.packageName, label)
        val prefs = NotifPrefsRepository(this)
        if (!prefs.enabled || sbn.packageName !in prefs.allowed) return
        val extras = sbn.notification.extras
        val title = extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString().orEmpty()
        NotificationStore.add(NotifItem(sbn.packageName, label, title, text, sbn.postTime))
    }

    override fun onListenerDisconnected() = NotificationStore.clear()
    override fun onDestroy() { NotificationStore.clear(); super.onDestroy() }
}
