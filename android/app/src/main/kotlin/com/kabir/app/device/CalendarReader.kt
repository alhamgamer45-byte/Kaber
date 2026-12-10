package com.kabir.app.device

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Reads today's events, only after the user granted Calendar access and asked for a briefing. Read-only. */
object CalendarReader {
    fun allowed(context: Context) =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    fun today(context: Context): List<JsonObject> {
        if (!allowed(context)) return emptyList()
        val begin = System.currentTimeMillis()
        val end = begin + 24 * 60 * 60 * 1000L
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            android.content.ContentUris.appendId(it, begin)
            android.content.ContentUris.appendId(it, end)
        }.build()
        val out = mutableListOf<JsonObject>()
        val time = SimpleDateFormat("EEE HH:mm", Locale.getDefault())
        context.contentResolver.query(
            uri,
            arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.EVENT_LOCATION),
            null, null, "${CalendarContract.Instances.BEGIN} ASC",
        )?.use { c ->
            while (c.moveToNext() && out.size < 15) {
                val title = c.getString(0).orEmpty()
                if (title.isBlank()) continue
                out += buildJsonObject {
                    put("title", title)
                    put("start", time.format(Date(c.getLong(1))))
                    put("location", c.getString(2).orEmpty())
                }
            }
        }
        return out
    }
}
