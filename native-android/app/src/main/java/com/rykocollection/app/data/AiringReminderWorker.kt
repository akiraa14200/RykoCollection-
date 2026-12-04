package com.rykocollection.app.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

object AiringFollowStore {
    private const val PREFS = "ryko_airing_preferences"
    private const val FOLLOWED = "followed_media"

    fun followedIds(context: Context): Set<Int> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(FOLLOWED, emptySet()).orEmpty()
            .mapNotNull { it.toIntOrNull() }.toSet()

    fun toggleFollow(context: Context, mediaId: Int): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val ids = prefs.getStringSet(FOLLOWED, emptySet()).orEmpty().toMutableSet()
        val key = mediaId.toString()
        val nowFollowing = if (ids.contains(key)) { ids.remove(key); false } else { ids.add(key); true }
        prefs.edit().putStringSet(FOLLOWED, ids).apply()
        return nowFollowing
    }
}

object AiringReminderScheduler {
    private const val PREFS = "ryko_airing_preferences"
    private const val REMINDERS = "scheduled_reminders"
    private const val CHANNEL_ID = "weekly_airing_reminders"

    private fun uniqueName(mediaId: Int, episode: Int) = "airing-reminder-$mediaId-$episode"
    private fun reminderKey(mediaId: Int, episode: Int) = "$mediaId:$episode"

    fun scheduledKeys(context: Context): Set<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(REMINDERS, emptySet()).orEmpty().toSet()

    fun schedule(context: Context, airing: AniListAiring) {
        if (!NotificationCenterStore.airingEnabled(context)) return
        val now = System.currentTimeMillis() / 1000L
        val leadSeconds = NotificationCenterStore.leadMinutes(context).toLong() * 60L
        val delaySeconds = (airing.airingAt - leadSeconds - now).coerceAtLeast(0L)
        val request = OneTimeWorkRequestBuilder<AiringReminderWorker>()
            .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
            .setInputData(workDataOf(
                "title" to airing.media.title.display,
                "episode" to airing.episode,
                "media_id" to airing.media.id
            )).build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            uniqueName(airing.media.id, airing.episode),
            ExistingWorkPolicy.REPLACE,
            request
        )
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val keys = prefs.getStringSet(REMINDERS, emptySet()).orEmpty().toMutableSet()
        keys.add(reminderKey(airing.media.id, airing.episode))
        prefs.edit().putStringSet(REMINDERS, keys).apply()
    }

    fun cancel(context: Context, airing: AniListAiring) {
        WorkManager.getInstance(context).cancelUniqueWork(uniqueName(airing.media.id, airing.episode))
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val keys = prefs.getStringSet(REMINDERS, emptySet()).orEmpty().toMutableSet()
        keys.remove(reminderKey(airing.media.id, airing.episode))
        prefs.edit().putStringSet(REMINDERS, keys).apply()
    }

    fun cancelAll(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val keys = prefs.getStringSet(REMINDERS, emptySet()).orEmpty().toSet()
        keys.forEach { key ->
            val parts = key.split(":")
            val mediaId = parts.getOrNull(0)?.toIntOrNull() ?: return@forEach
            val episode = parts.getOrNull(1)?.toIntOrNull() ?: return@forEach
            WorkManager.getInstance(context).cancelUniqueWork(uniqueName(mediaId, episode))
        }
        prefs.edit().putStringSet(REMINDERS, emptySet()).apply()
    }

    fun markCompleted(context: Context, mediaId: Int, episode: Int) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val keys = prefs.getStringSet(REMINDERS, emptySet()).orEmpty().toMutableSet()
        keys.remove(reminderKey(mediaId, episode))
        prefs.edit().putStringSet(REMINDERS, keys).apply()
    }

    fun key(airing: AniListAiring) = reminderKey(airing.media.id, airing.episode)

    internal fun channelId() = CHANNEL_ID
}

class AiringReminderWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        if (!NotificationCenterStore.airingEnabled(applicationContext)) return Result.success()
        val title = inputData.getString("title") ?: return Result.failure()
        val episode = inputData.getInt("episode", 0)
        val mediaId = inputData.getInt("media_id", 0)
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    AiringReminderScheduler.channelId(),
                    "Anime airing reminders",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply { description = "Reminders before followed anime episodes air" }
            )
        }
        val notificationId = (mediaId * 31 + episode).hashCode()
        val openAppIntent = android.content.Intent(
            applicationContext,
            com.rykocollection.app.MainActivity::class.java
        ).apply {
            flags = android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or
                android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("airing_media_id", mediaId)
            putExtra("airing_episode", episode)
        }
        val contentIntent = android.app.PendingIntent.getActivity(
            applicationContext,
            notificationId,
            openAppIntent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                android.app.PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(applicationContext, AiringReminderScheduler.channelId())
            .setSmallIcon(com.rykocollection.app.R.drawable.ic_stat_ryko)
            .setContentTitle("Episode airing soon")
            .setContentText("$title · Episode $episode starts in about ${NotificationCenterStore.leadMinutes(applicationContext)} minutes")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "$title · Episode $episode is scheduled to air in about ${NotificationCenterStore.leadMinutes(applicationContext)} minutes."
                )
            )
            .setContentIntent(contentIntent)
            .addAction(
                android.R.drawable.ic_lock_idle_alarm,
                "Snooze 15 min",
                android.app.PendingIntent.getBroadcast(
                    applicationContext,
                    notificationId + 1,
                    android.content.Intent(applicationContext, AiringNotificationActionReceiver::class.java).apply {
                        action = AiringNotificationActionReceiver.ACTION_SNOOZE
                        putExtra("title", title)
                        putExtra("episode", episode)
                        putExtra("media_id", mediaId)
                    },
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
                )
            )
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setOnlyAlertOnce(true)
            .build()
        return try {
            NotificationCenterStore.addAiring(applicationContext, title, episode, mediaId)
            NotificationManagerCompat.from(applicationContext)
                .notify((mediaId * 31 + episode).hashCode(), notification)
            AiringReminderScheduler.markCompleted(applicationContext, mediaId, episode)
            Result.success()
        } catch (_: SecurityException) {
            AiringReminderScheduler.markCompleted(applicationContext, mediaId, episode)
            Result.success()
        }
    }
}
