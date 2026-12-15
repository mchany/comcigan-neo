package io.github.mchany.comciganneo.model

import java.time.Instant
import java.time.LocalDate

/** Available published periods, not an assumption that server requests 1/2 mean calendar weeks. */
fun TimetableSnapshot.publishedWeekStarts(date: LocalDate = schoolToday()): List<String> =
    if (publishedWeeks.isEmpty()) (0..1).map { weekStart(date, it).toString() }
    else publishedWeeks.map { it.start }.filter { it >= weekStart(date).toString() }.sorted().take(2)

fun TimetableSnapshot.matchesPublishedWeek(week: Int, date: LocalDate = schoolToday()): Boolean =
    weekStart == publishedWeekStarts(date).getOrNull(week)

fun TimetableSnapshot.isFreshTimetable(week: Int, now: Long = System.currentTimeMillis()): Boolean {
    val today = Instant.ofEpochMilli(now).atZone(SchoolZone).toLocalDate()
    return matchesPublishedWeek(week, today) && now - fetchedAt in 0L..299_999L &&
        Instant.ofEpochMilli(fetchedAt).atZone(SchoolZone).toLocalDate() == today
}

fun TimetableSnapshot.isFreshTimetableForDate(target: LocalDate, now: Long = System.currentTimeMillis()): Boolean {
    val today = Instant.ofEpochMilli(now).atZone(SchoolZone).toLocalDate()
    val week = publishedWeekStarts(today).indexOf(weekStart(target).toString())
    return week >= 0 && isFreshTimetable(week, now)
}

/** Use the newest catalog for both cache slots; never fall back to another period's snapshot. */
fun cachedTimetableSnapshot(
    snapshots: List<TimetableSnapshot>, selection: ClassSelection, week: Int, date: LocalDate = schoolToday(),
): TimetableSnapshot? {
    require(week in 0..1)
    return cachedPublishedSnapshot(snapshots, selection) { it.publishedWeekStarts(date).getOrNull(week) }
}

fun cachedTimetableSnapshotForDate(
    snapshots: List<TimetableSnapshot>, selection: ClassSelection, target: LocalDate, today: LocalDate = schoolToday(),
): TimetableSnapshot? {
    val start = weekStart(target).toString()
    return cachedPublishedSnapshot(snapshots, selection) { catalog ->
        start.takeIf { it in catalog.publishedWeekStarts(today) }
    }
}

private fun cachedPublishedSnapshot(
    snapshots: List<TimetableSnapshot>, selection: ClassSelection, requestedStart: (TimetableSnapshot) -> String?,
): TimetableSnapshot? {
    val matching = snapshots.filter { it.selection == selection }
    val catalog = matching.maxByOrNull { it.fetchedAt } ?: return null
    val start = requestedStart(catalog) ?: return null
    return matching.filter { it.weekStart == start }.maxByOrNull { it.fetchedAt }
        ?.copy(publishedWeeks = catalog.publishedWeeks)
}
