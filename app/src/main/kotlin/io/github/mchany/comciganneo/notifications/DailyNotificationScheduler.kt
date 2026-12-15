package io.github.mchany.comciganneo.notifications

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.work.*
import io.github.mchany.comciganneo.NeoApplication
import io.github.mchany.comciganneo.model.*
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class DailyNotificationScheduler(context: Context) {
    private val context = context.applicationContext
    private val alarms = this.context.getSystemService(AlarmManager::class.java)
    private val state = this.context.getSharedPreferences("daily_alarm_schedule", Context.MODE_PRIVATE)
    private val repository get() = (context as NeoApplication).repository

    fun canScheduleExactly() = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()

    /** Retained for previously compiled upgrade probes. Production callers read settings inside the lock. */
    fun synchronize(preferences: AppPreferences) = runBlocking {
        lock.withLock { reconcile(preferences) }
    }

    suspend fun synchronizeCurrent(clockChanged: Boolean = false) = lock.withLock {
        reconcile(repository.preferences.first(), resetClock = clockChanged)
    }

    internal suspend fun dispatch(minutes: Int, date: LocalDate) = lock.withLock {
        reconcile(repository.preferences.first(), minutes, date)
    }

    /** Share the same gate with cancellation and edits, but never hold it during a network request. */
    internal suspend fun publishIfCurrent(id: String, generation: String, date: LocalDate,
                                          publish: suspend (AppPreferences, DailyAlarm) -> Unit) = lock.withLock {
        val preferences = repository.preferences.first()
        val alarm = preferences.alarms.find { it.id == id } ?: return@withLock
        val entry = saved(id)
        if (schoolToday() == date && entry?.generation == generation && entry.signature == signature(preferences, alarm) &&
            isNotificationReady(preferences, alarm) && !repository.notificationDelivered(id, date)) {
            publish(preferences, alarm)
        }
    }

    internal suspend fun currentGeneration(id: String): String? = lock.withLock { saved(id)?.generation }

    private data class Entry(val date: LocalDate, val generation: String, val signature: String) {
        fun encode() = "$date|$generation|$signature"
    }

    private fun saved(id: String): Entry? {
        val fields = state.getString("item:$id", null)?.split('|', limit = 3) ?: return null
        return if (fields.size == 3) Entry(LocalDate.parse(fields[0]), fields[1], fields[2]) else null
    }

    private fun signature(preferences: AppPreferences, alarm: DailyAlarm): String {
        val selection = preferences.selection
        val mealSchool = preferences.mealSchool.takeIf { alarm.kind == NotificationKind.MEALS }
        return listOf(alarm.kind.name, alarm.minutes, alarm.target.name, selection?.school?.code, selection?.grade,
            selection?.classNumber, mealSchool?.officeCode, mealSchool?.schoolCode).joinToString("/") { Uri.encode(it.toString()) }
    }

    private suspend fun reconcile(preferences: AppPreferences, firedMinute: Int = -1, firedDate: LocalDate? = null,
                                  resetClock: Boolean = false) {
        val now = ZonedDateTime.now(SchoolZone)
        val today = now.toLocalDate()
        val work = WorkManager.getInstance(context)
        val edit = state.edit()
        if (!state.getBoolean("legacyCleaned", false)) {
            for (kind in NotificationKind.entries) {
                val legacy = Intent(context, DailyAlarmReceiver::class.java).setAction("${context.packageName}.daily.${kind.key}")
                cancelPending(kind.ordinal, legacy)
                work.cancelAllWorkByTag(kind.key).await()
                DailyNotificationPublisher.cancelLegacy(context, kind)
            }
            edit.putBoolean("legacyCleaned", true)
        }

        val allowedKinds = NotificationKind.entries.filter { DailyNotificationPublisher.allowed(context, it) }
        val active = preferences.alarms.filter { it.kind in allowedKinds && isNotificationReady(preferences, it) }
        val activeIds = active.mapTo(hashSetOf()) { it.id }
        for (key in state.all.keys.filter { it.startsWith("item:") }) {
            val id = key.removePrefix("item:")
            if (id !in activeIds) {
                saved(id)?.let { cancelItem(work, id, it) }
                edit.remove(key)
            }
        }

        val requests = mutableListOf<OneTimeWorkRequest>()
        val nextByMinute = mutableMapOf<Int, LocalDate>()
        for (alarm in active) {
            val old = saved(alarm.id)
            val signature = signature(preferences, alarm)
            val matching = old?.takeIf { it.signature == signature }
            if (matching == null && old != null) cancelItem(work, alarm.id, old)
            val occurrence = alarmOccurrence(alarm.minutes, now, matching?.date, resetClock, firedMinute, firedDate)
            val generation = matching?.generation ?: UUID.randomUUID().toString()
            val next = Entry(occurrence.next, generation, signature)
            if (occurrence.dispatch) {
                val builder = OneTimeWorkRequestBuilder<DailyNotificationWorker>()
                    .setInputData(workDataOf("operation" to "deliver", "id" to alarm.id, "generation" to generation,
                        "kind" to alarm.kind.name, "target" to alarm.target.name, "minutes" to alarm.minutes, "date" to today.toString()))
                    .addTag("daily-config-$generation")
                if (Build.VERSION.SDK_INT >= 31) builder.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                requests.add(builder.build())
            }
            if (next != old) edit.putString("item:${alarm.id}", next.encode())
            nextByMinute.merge(alarm.minutes, next.date, ::minOf)
        }

        // Persist the whole group to WorkManager before advancing any member's delivery date.
        if (requests.isNotEmpty()) work.enqueue(requests).await()
        val nextSlots = systemAlarmWindow(nextByMinute)
        val nextMinutes = nextSlots.mapTo(mutableSetOf()) { it.key.toString() }
        val previous = state.getStringSet("minutes", emptySet()).orEmpty()
        for (removed in previous - nextMinutes) {
            val minutes = removed.toInt()
            cancelPending(minutes, minuteIntent(minutes))
        }
        if (previous != nextMinutes) edit.putStringSet("minutes", nextMinutes)
        check(edit.commit()) { "Could not persist alarm schedule" }
        for ((minutes, date) in nextSlots) {
            val at = date.atTime(minutes / 60, minutes % 60).atZone(SchoolZone).toInstant().toEpochMilli()
            val pending = PendingIntent.getBroadcast(context, minutes, minuteIntent(minutes).putExtra("date", date.toString()),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            try {
                if (canScheduleExactly()) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
                else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
            } catch (_: SecurityException) {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
            }
        }
    }

    private suspend fun cancelItem(work: WorkManager, id: String, entry: Entry) {
        work.cancelAllWorkByTag("daily-config-${entry.generation}").await()
        DailyNotificationPublisher.cancel(context, id)
    }

    private fun minuteIntent(minutes: Int) = Intent(context, DailyAlarmReceiver::class.java)
        .setAction("${context.packageName}.daily.minute").putExtra("minutes", minutes)

    private fun cancelPending(requestCode: Int, intent: Intent) {
        val pending = PendingIntent.getBroadcast(context, requestCode, intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE) ?: return
        alarms.cancel(pending)
        pending.cancel()
    }

    private companion object {
        val lock = Mutex()
    }
}
