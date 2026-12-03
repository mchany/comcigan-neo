package io.github.mchany.comciganneo.notifications

import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AlarmOccurrenceTest {
    private val now = ZonedDateTime.parse("2026-12-03T12:12+09:00[Asia/Seoul]")
    private val today = now.toLocalDate()
    private val tomorrow = today.plusDays(1)
    private val minutes = 720

    @Test fun delayedBroadcastDispatchesAllMatchingItemsOnce() {
        val occurrences = listOf(today, today, tomorrow).map { saved ->
            alarmOccurrence(minutes, now, saved, false, minutes, today)
        }
        assertEquals(listOf(true, true, false), occurrences.map { it.dispatch })
        assertTrue(occurrences.all { it.next == tomorrow })
        assertFalse(alarmOccurrence(minutes, now, occurrences.first().next, false, minutes, today).dispatch)
    }

    @Test fun editedRemovedAndStaleOccurrencesCannotConsumeANewAlarm() {
        assertEquals(AlarmOccurrence(false, tomorrow), alarmOccurrence(minutes, now, null, false, minutes, today))
        assertEquals(AlarmOccurrence(false, tomorrow), alarmOccurrence(minutes, now, today, true, minutes, today))
        assertEquals(AlarmOccurrence(false, today), alarmOccurrence(minutes, now, today, false, minutes + 1, today))
        assertEquals(AlarmOccurrence(false, today), alarmOccurrence(minutes, now, today, false, minutes, today.minusDays(1)))
    }

    @Test fun limitedSystemWindowKeepsTodaysDelayedAlarmsAheadOfTomorrow() {
        val groups = (0..40).associateWith { today } + (0 to tomorrow)
        val window = systemAlarmWindow(groups)
        assertEquals((1..32).toList(), window.map { it.key })
        assertTrue(window.all { it.value == today })
        val advanced = groups + (1 to tomorrow)
        assertEquals((2..33).toList(), systemAlarmWindow(advanced).map { it.key })
    }
}
