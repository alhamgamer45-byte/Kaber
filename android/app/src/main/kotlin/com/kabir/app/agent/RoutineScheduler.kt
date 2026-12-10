package com.kabir.app.agent

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.work.*
import com.kabir.app.R
import com.kabir.app.data.SecureStore
import com.kabir.app.presentation.MainActivity
import com.kabir.core.Routine
import com.kabir.core.Routines
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.Json
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/**
 * Scheduled routines. WorkManager (inexact, battery friendly) wakes at the chosen time and posts a notification;
 * tapping it opens Kabir, which then runs the routine in the foreground. Android does not allow apps to start
 * activities or change many settings from the background, so a routine never runs silently.
 * There is no always-on service and no exact alarm.
 */
object RoutineScheduler {
    private const val CHANNEL = "routines"
    private const val PREF = "routine_scheduler"

    fun decode(json: String): List<Routine> = runCatching {
        ((Json.parseToJsonElement(json) as JsonObject)["routines"] as? JsonArray).orEmpty().mapNotNull { Routines.decodeRoutine(it) }
    }.getOrDefault(emptyList())

    /** Call whenever routines change, at app start, and after a scheduled worker fires. */
    fun refresh(context: Context, json: String) {
        val routines = decode(json)
        val work = WorkManager.getInstance(context)
        val prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val before = prefs.getStringSet("ids", emptySet()).orEmpty()
        val wanted = routines.filter { it.enabled && it.schedule != null }
        (before - wanted.map { it.id }.toSet()).forEach { work.cancelUniqueWork(name(it)) }
        wanted.forEach { r ->
            val next = r.schedule!!.nextFire(ZonedDateTime.now())
            val delay = (next.toInstant().toEpochMilli() - System.currentTimeMillis()).coerceAtLeast(1_000)
            work.enqueueUniqueWork(
                name(r.id), ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<RoutineWorker>().setInitialDelay(delay, TimeUnit.MILLISECONDS).setInputData(workDataOf("id" to r.id)).build(),
            )
        }
        prefs.edit().putStringSet("ids", wanted.map { it.id }.toSet()).apply()
        publishShortcuts(context, routines)
    }

    private fun name(id: String) = "routine-$id"

    private fun publishShortcuts(context: Context, routines: List<Routine>) {
        runCatching {
            val list = routines.filter { it.shortcut && it.enabled }.take(4).map { r ->
                ShortcutInfoCompat.Builder(context, "routine-${r.id}")
                    .setShortLabel(r.name.take(25))
                    .setIcon(IconCompat.createWithResource(context, R.drawable.ic_orb))
                    .setIntent(Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra(MainActivity.EXTRA_ROUTINE, r.id))
                    .build()
            }
            ShortcutManagerCompat.setDynamicShortcuts(context, list)
        }
    }

    fun notify(context: Context, r: Routine) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Scheduled routines", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(
            context, r.id.hashCode(),
            Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTINE, r.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        manager.notify(
            r.id.hashCode(),
            NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_orb)
                .setContentTitle("Time for ${r.name}")
                .setContentText("Tap to run it. Nothing runs until you do.")
                .setContentIntent(open).setAutoCancel(true).build(),
        )
    }
}

class RoutineWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val id = inputData.getString("id") ?: return Result.failure()
        val json = SecureStore(applicationContext).get("routines2") ?: return Result.failure()
        val routine = RoutineScheduler.decode(json).firstOrNull { it.id == id }
        // Deleted, paused or unscheduled since this was queued: do nothing.
        if (routine == null || !routine.enabled || routine.schedule == null) return Result.success()
        RoutineScheduler.notify(applicationContext, routine)
        RoutineScheduler.refresh(applicationContext, json) // queue the next occurrence
        return Result.success()
    }
}
