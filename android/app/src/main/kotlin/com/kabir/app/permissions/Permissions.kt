package com.kabir.app.permissions

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.kabir.core.Access

data class PermissionItem(val title: String, val why: String, val runtime: String?, val access: Access?)

object Permissions {
    val items = listOf(
        PermissionItem("Microphone", "Used only after you tap the mic button, and released when you finish speaking.", Manifest.permission.RECORD_AUDIO, null),
        PermissionItem("Contacts", "Finds people for calls and messages. Matching happens on your phone.", Manifest.permission.READ_CONTACTS, Access.CONTACTS),
        PermissionItem("Calendar (optional)", "Reads today's events for your daily briefing. Read-only, asked only when you switch it on.", Manifest.permission.READ_CALENDAR, null),
        PermissionItem("Notifications", "Shows the reminders you ask for.", Manifest.permission.POST_NOTIFICATIONS, Access.NOTIFICATIONS),
        PermissionItem("Brightness", "Android's 'Modify system settings' access, used only to set brightness.", null, Access.WRITE_SETTINGS),
        PermissionItem("Direct calling (optional)", "Lets Kabir place a call after you confirm, instead of opening the dialer.", Manifest.permission.CALL_PHONE, Access.CALL_PHONE),
    )

    fun granted(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun granted(context: Context, item: PermissionItem): Boolean =
        item.access?.let { has(context, it) } ?: granted(context, item.runtime!!)

    fun has(context: Context, access: Access): Boolean = when (access) {
        Access.CONTACTS -> granted(context, Manifest.permission.READ_CONTACTS)
        Access.CALL_PHONE -> granted(context, Manifest.permission.CALL_PHONE)
        Access.WRITE_SETTINGS -> Settings.System.canWrite(context)
        Access.NOTIFICATIONS ->
            (Build.VERSION.SDK_INT < 33 || granted(context, Manifest.permission.POST_NOTIFICATIONS)) &&
                NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun writeSettingsIntent(context: Context) =
        Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}"))

    fun appDetailsIntent(context: Context) =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
}
