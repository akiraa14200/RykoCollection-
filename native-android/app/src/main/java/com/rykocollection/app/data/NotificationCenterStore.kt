package com.rykocollection.app.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

data class RykoNotificationRecord(
    val id: String,
    val title: String,
    val message: String,
    val mediaId: Int,
    val episode: Int,
    val createdAt: Long,
    val isRead: Boolean
)

object NotificationCenterStore {
    private const val PREFS = "ryko_notification_center"
    private const val HISTORY = "history"
    private const val AIRING_ENABLED = "airing_enabled"
    private const val LEAD_MINUTES = "lead_minutes"

    @Synchronized
    fun addAiring(context: Context, title: String, episode: Int, mediaId: Int) {
        if (!airingEnabled(context)) return
        val records = all(context).toMutableList()
        val now = System.currentTimeMillis()
        records.add(
            0,
            RykoNotificationRecord(
                id = "${mediaId}_${episode}_$now",
                title = "$title · Episode $episode",
                message = "Your followed anime episode is airing now.",
                mediaId = mediaId,
                episode = episode,
                createdAt = now,
                isRead = false
            )
        )
        save(context, records.take(100))
    }

    @Synchronized
    fun all(context: Context): List<RykoNotificationRecord> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(HISTORY, "[]") ?: "[]"
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                RykoNotificationRecord(
                    id = item.optString("id"),
                    title = item.optString("title"),
                    message = item.optString("message"),
                    mediaId = item.optInt("mediaId"),
                    episode = item.optInt("episode"),
                    createdAt = item.optLong("createdAt"),
                    isRead = item.optBoolean("isRead")
                )
            }.sortedByDescending { it.createdAt }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun markRead(context: Context, id: String) =
        save(context, all(context).map { if (it.id == id) it.copy(isRead = true) else it })

    @Synchronized
    fun markAllRead(context: Context) =
        save(context, all(context).map { it.copy(isRead = true) })

    @Synchronized
    fun delete(context: Context, id: String) =
        save(context, all(context).filterNot { it.id == id })

    @Synchronized
    fun clear(context: Context) = save(context, emptyList())

    fun airingEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(AIRING_ENABLED, true)

    fun setAiringEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(AIRING_ENABLED, enabled).apply()
    }

    fun leadMinutes(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(LEAD_MINUTES, 15)
            .coerceIn(5, 60)

    fun setLeadMinutes(context: Context, minutes: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(LEAD_MINUTES, minutes.coerceIn(5, 60)).apply()
    }

    private fun save(context: Context, records: List<RykoNotificationRecord>) {
        val array = JSONArray()
        records.forEach { record ->
            array.put(
                JSONObject()
                    .put("id", record.id)
                    .put("title", record.title)
                    .put("message", record.message)
                    .put("mediaId", record.mediaId)
                    .put("episode", record.episode)
                    .put("createdAt", record.createdAt)
                    .put("isRead", record.isRead)
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(HISTORY, array.toString()).apply()
    }
}

class AiringNotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val mediaId = intent.getIntExtra("media_id", 0)
        val episode = intent.getIntExtra("episode", 0)
        val title = intent.getStringExtra("title") ?: "Your anime"
        when (intent.action) {
            ACTION_SNOOZE -> {
                androidx.core.app.NotificationManagerCompat.from(context)
                    .cancel((mediaId * 31 + episode).hashCode())
                val input = Data.Builder()
                    .putString("title", title)
                    .putInt("episode", episode)
                    .putInt("media_id", mediaId)
                    .build()
                val request = OneTimeWorkRequestBuilder<AiringReminderWorker>()
                    .setInputData(input)
                    .setInitialDelay(15, TimeUnit.MINUTES)
                    .build()
                WorkManager.getInstance(context).enqueueUniqueWork(
                    "airing-snooze-$mediaId-$episode",
                    ExistingWorkPolicy.REPLACE,
                    request
                )
            }
            ACTION_DISMISS -> Unit
        }
    }

    companion object {
        const val ACTION_SNOOZE = "com.rykocollection.app.action.SNOOZE_AIRING"
        const val ACTION_DISMISS = "com.rykocollection.app.action.DISMISS_AIRING"
    }
}
