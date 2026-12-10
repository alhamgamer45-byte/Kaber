package com.kabir.app.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.kabir.app.R
import com.kabir.app.presentation.MainActivity
import java.util.concurrent.TimeUnit

class ReminderWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val text = inputData.getString(KEY) ?: return Result.failure()
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Reminders", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(
            applicationContext, 0, Intent(applicationContext, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val note = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(R.drawable.ic_orb)
            .setContentTitle("Kabir reminder")
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        // Silently dropped by Android if notification permission was revoked.
        manager.notify(id.hashCode(), note)
        return Result.success()
    }

    companion object {
        private const val CHANNEL = "reminders"
        private const val KEY = "text"

        fun schedule(context: Context, inMinutes: Int, text: String) {
            val request = OneTimeWorkRequestBuilder<ReminderWorker>()
                .setInitialDelay(inMinutes.toLong(), TimeUnit.MINUTES)
                .setInputData(workDataOf(KEY to text))
                .build()
            WorkManager.getInstance(context).enqueue(request)
        }
    }
}
