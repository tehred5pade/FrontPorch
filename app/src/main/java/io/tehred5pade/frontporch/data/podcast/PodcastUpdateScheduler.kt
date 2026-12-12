package io.tehred5pade.frontporch.data.podcast

import android.app.AlarmManager
import android.content.Context
import android.app.PendingIntent
import android.content.Intent
import java.util.Calendar
import java.util.TimeZone

/** Schedules the next subscription refresh at noon or midnight; the receiver chains the next one. */
object PodcastUpdateScheduler {
    const val ACTION_REFRESH = "io.tehred5pade.frontporch.podcast.REFRESH"
    private const val REQUEST_CODE = 4401

    fun nextNoonOrMidnight(
        nowMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault()
    ): Long {
        val calendar = Calendar.getInstance(timeZone).apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, 12)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (calendar.timeInMillis <= nowMillis) calendar.add(Calendar.HOUR_OF_DAY, 12)
        return calendar.timeInMillis
    }

    fun configure(context: Context, enabled: Boolean) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        alarmManager.cancel(refreshPendingIntent(context))
        if (!enabled) return
        // Use non-wakeup RTC with a 30-minute window so Android Doze mode can batch
        // background syncs when the device is maintenance-idle or screen turns on,
        // avoiding battery drain from forced CPU wakeups.
        val triggerTime = nextNoonOrMidnight()
        alarmManager.setWindow(
            AlarmManager.RTC,
            triggerTime,
            30 * 60 * 1000L, // 30-minute window for Doze batching
            refreshPendingIntent(context)
        )
    }

    private fun refreshPendingIntent(context: Context): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            Intent(context, PodcastRefreshReceiver::class.java).setAction(ACTION_REFRESH),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
}
