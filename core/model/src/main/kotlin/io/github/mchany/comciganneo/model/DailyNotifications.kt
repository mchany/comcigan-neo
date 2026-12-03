package io.github.mchany.comciganneo.model

import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.Instant
import java.time.format.DateTimeFormatter

@Serializable
enum class NotificationKind(val key: String, val label: String, val defaultMinutes: Int) {
    TIMETABLE("timetable", "시간표 알림", 450), MEALS("meals", "급식 알림", 690);
}

@Serializable
enum class NotificationTarget(val label: String) {
    TODAY("오늘"), TOMORROW("내일");

    fun contentDate(deliveryDate: LocalDate): LocalDate = when (this) {
        TODAY -> deliveryDate
        TOMORROW -> deliveryDate.plusDays(1)
    }
}

@Serializable
data class DailyAlarm(
    val id: String,
    val kind: NotificationKind,
    val minutes: Int = kind.defaultMinutes,
    val target: NotificationTarget = NotificationTarget.TODAY,
    val enabled: Boolean = true,
) {
    init {
        require(id.isNotBlank())
        require(minutes in 0..1439)
    }

    val timeLabel: String get() = "%02d:%02d".format(minutes / 60, minutes % 60)
}

/**
 * 역할: 초기 설정 완료 여부와 종류별 필수 정보가 준비됐는지 확인한다.
 * 입력: 앱 환경 설정과 확인할 알림 종류.
 * 출력: Boolean 값.
 */
fun isNotificationReady(preferences: AppPreferences, alarm: DailyAlarm): Boolean {
    val selection = preferences.selection ?: return false
    return !preferences.initialSetupPending && !preferences.notificationSetupPending && alarm.enabled &&
        (alarm.kind != NotificationKind.MEALS || (preferences.mealKeyConfigured && preferences.mealSchools.containsKey(selection.school.code.toString())))
}

/**
 * 역할: 한국 시간대에서 다음 일일 알림 시각을 계산한다.
 * 입력: 하루 중 분 단위 알림 시각과 현재 시각.
 * 출력: ZonedDateTime 값.
 */
fun nextDailyNotification(minutes: Int, now: ZonedDateTime): ZonedDateTime {
    require(minutes in 0..1439)
    val koreaNow = now.withZoneSameInstant(SchoolZone)
    val today = koreaNow.toLocalDate().atTime(minutes / 60, minutes % 60).atZone(SchoolZone)
    return if (today.isAfter(koreaNow)) today else today.plusDays(1)
}

data class DailyNotificationText(val title: String, val summary: String, val body: String)

/**
 * 역할: 저장 자료의 마지막 조회 시각을 안내하는 문구를 만든다.
 * 입력: 자료를 조회한 시각의 epoch 밀리초 값.
 * 출력: String 값.
 */
private fun cachedNotice(fetchedAt: Long): String =
    "\n\n저장된 자료 · 마지막 조회 " + Instant.ofEpochMilli(fetchedAt).atZone(SchoolZone)
        .format(DateTimeFormatter.ofPattern("M.d HH:mm"))

/**
 * 역할: 해당 날짜의 수업과 교사 표시 설정으로 시간표 알림 문구를 만든다.
 * 입력: 시간표 스냅샷, 날짜, 교사 표시 여부, 저장 자료 사용 여부.
 * 출력: DailyNotificationText 값.
 */
fun timetableNotificationText(snapshot: TimetableSnapshot, date: LocalDate, showTeachers: Boolean, cached: Boolean = false,
                             target: NotificationTarget = NotificationTarget.TODAY): DailyNotificationText {
    val lessons = snapshot.slots.filter { it.date == date.toString() && it.current != null }.sortedBy { it.period }
    val body = lessons.joinToString("\n") { slot ->
        listOfNotNull("${slot.period}교시", slot.startTime, slot.current?.subject,
            slot.current?.teacher?.takeIf { showTeachers && it.isNotBlank() }).joinToString(" ")
    }.ifBlank { "${target.label} 등록된 수업이 없어요." }
    return DailyNotificationText("${target.label}의 시간표에요", "${snapshot.selection.school.name} · ${snapshot.selection.label} · 수업 ${lessons.size}개",
        body + if (cached) cachedNotice(snapshot.fetchedAt) else "")
}

/**
 * 역할: 해당 날짜의 메뉴를 식사 순으로 정렬해 급식 알림 문구를 만든다.
 * 입력: 급식 스냅샷, 날짜, 저장 자료 사용 여부.
 * 출력: DailyNotificationText 값.
 */
fun mealNotificationText(snapshot: MealSnapshot, date: LocalDate, cached: Boolean = false,
                        target: NotificationTarget = NotificationTarget.TODAY): DailyNotificationText {
    val meals = snapshot.forDate(date).filter { entry -> entry.menu.any { it.isNotBlank() } }
        .sortedWith(compareBy({ it.typeCode.toIntOrNull() ?: Int.MAX_VALUE }, { it.typeName }))
    val body = meals.joinToString("\n\n") { entry ->
        entry.typeName.ifBlank { entry.type.label } + "\n" + entry.menu.filter { it.isNotBlank() }.joinToString("\n")
    }.ifBlank { "${target.label} 등록된 급식 정보가 없어요." }
    return DailyNotificationText("${target.label}의 급식이에요", "${snapshot.school.name} · ${target.label} 급식 ${meals.size}건",
        body + if (cached) cachedNotice(snapshot.fetchedAt) else "")
}
