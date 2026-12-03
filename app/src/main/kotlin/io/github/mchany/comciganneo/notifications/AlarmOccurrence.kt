package io.github.mchany.comciganneo.notifications

import io.github.mchany.comciganneo.model.nextDailyNotification
import java.time.LocalDate
import java.time.ZonedDateTime

internal data class AlarmOccurrence(val dispatch: Boolean, val next: LocalDate)

/** Retain delayed alarms on their delivery day. A new or edited configuration starts at its next occurrence. */
internal fun alarmOccurrence(minutes: Int, now: ZonedDateTime, saved: LocalDate?, resetClock: Boolean,
                             firedMinute: Int, firedDate: LocalDate?): AlarmOccurrence {
    val today = now.toLocalDate()
    if (resetClock || saved == null || saved < today || saved > today.plusDays(1)) {
        return AlarmOccurrence(false, nextDailyNotification(minutes, now).toLocalDate())
    }
    val due = firedMinute == minutes && firedDate == today && saved == today
    return AlarmOccurrence(due, if (due) today.plusDays(1) else saved)
}

/** Reserve one system alarm per minute, ahead of later dates, with room for WorkManager and widget alarms. */
internal fun systemAlarmWindow(earliestByMinute: Map<Int, LocalDate>): List<Map.Entry<Int, LocalDate>> =
    earliestByMinute.entries.sortedWith(compareBy({ it.value }, { it.key })).take(32)
