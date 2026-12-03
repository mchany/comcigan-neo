package io.github.mchany.comciganneo.notifications

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import io.github.mchany.comciganneo.NeoApplication
import io.github.mchany.comciganneo.data.isConfirmedUnpublished
import io.github.mchany.comciganneo.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.time.LocalDate

class DailyNotificationWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    private val scheduler = DailyNotificationScheduler(context)
    private val repository get() = (applicationContext as NeoApplication).repository

    override suspend fun doWork(): Result {
        val date = inputData.getString("date")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        return try {
            when (inputData.getString("operation")) {
                "synchronize" -> scheduler.synchronizeCurrent(inputData.getBoolean("clockChanged", false))
                "dispatch" -> if (date != null) scheduler.dispatch(inputData.getInt("minutes", -1), date)
                "deliver" -> if (date != null && date == schoolToday()) deliver(date)
                // Pre-upgrade work carries no alarm identity. The migrated alarms are rescheduled separately.
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isConfirmedUnpublished(e)) return Result.success()
            if (runAttemptCount < 2 && (date == null || date == schoolToday())) Result.retry() else Result.failure()
        }
    }

    private suspend fun deliver(deliveryDate: LocalDate) {
        val alarmId = inputData.getString("id") ?: return
        val generation = inputData.getString("generation") ?: return
        val preferences = repository.preferences.first()
        val alarm = preferences.alarms.find { it.id == alarmId } ?: return
        if (alarm.minutes != inputData.getInt("minutes", -1) || alarm.kind.name != inputData.getString("kind") ||
            alarm.target.name != inputData.getString("target") || !isNotificationReady(preferences, alarm) ||
            !DailyNotificationPublisher.allowed(applicationContext, alarm.kind) ||
            scheduler.currentGeneration(alarmId) != generation || repository.notificationDelivered(alarmId, deliveryDate)) return
        val selection = preferences.selection ?: return
        val school = preferences.mealSchool
        val date = alarm.target.contentDate(deliveryDate)
        var fallback = false
        val timetable = if (alarm.kind == NotificationKind.TIMETABLE) {
            val cache = repository.cachedForDate(selection, date)
            if (cache?.isFreshTimetableForDate(date) == true) cache
            else fetch { repository.refreshForDate(selection, date) }.also { fallback = it == null } ?: cache
        } else null
        val meals = if (alarm.kind == NotificationKind.MEALS && school != null) {
            val cache = repository.cachedMeals(school, date)
            if (cache?.isFresh(date) == true) cache
            else fetch { repository.refreshMeals(school, date) }.also { fallback = it == null } ?: cache
        } else null
        if (timetable != null && timetable.slots.none { it.date == date.toString() && it.current != null }) return
        if (meals != null && meals.forDate(date).none { entry -> entry.menu.any(String::isNotBlank) }) return

        currentCoroutineContext().ensureActive()
        scheduler.publishIfCurrent(alarmId, generation, deliveryDate) { current, latest ->
            if (latest != alarm || current.selection != selection || (alarm.kind == NotificationKind.MEALS && current.mealSchool != school))
                return@publishIfCurrent
            val text = when {
                timetable != null -> timetableNotificationText(timetable, date, current.showTeachers, fallback, target = alarm.target)
                meals != null -> mealNotificationText(meals, date, fallback, target = alarm.target)
                else -> DailyNotificationText(
                    if (alarm.kind == NotificationKind.TIMETABLE) "${alarm.target.label}의 시간표에요" else "${alarm.target.label}의 급식이에요",
                    if (alarm.kind == NotificationKind.TIMETABLE) selection.school.name else school?.name.orEmpty(),
                    "자료를 가져오지 못했어요. 인터넷 연결을 확인하고 앱에서 다시 조회해 주세요.")
            }
            if (DailyNotificationPublisher.post(applicationContext, alarm, text, date)) {
                repository.markNotificationDelivered(alarmId, deliveryDate)
            }
        }
    }

    private suspend fun <T> fetch(block: suspend () -> T): T? = withTimeoutOrNull(45_000) {
        try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) {
            if (isConfirmedUnpublished(e)) throw e
            null
        }
    }
}
