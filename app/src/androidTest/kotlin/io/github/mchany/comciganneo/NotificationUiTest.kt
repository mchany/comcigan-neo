package io.github.mchany.comciganneo

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.os.SystemClock
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.mchany.comciganneo.data.*
import io.github.mchany.comciganneo.model.*
import io.github.mchany.comciganneo.notifications.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/** Start with cleared .smoke data and exact-alarm access; POST_NOTIFICATIONS starts denied. */
@RunWith(AndroidJUnit4::class)
class NotificationUiTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    private fun resumedActivity(): MainActivity? =
        ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
            .filterIsInstance<MainActivity>().singleOrNull()

    private fun recreateActivity() {
        val previous = compose.runOnIdle { checkNotNull(resumedActivity()).also { it.recreate() } }
        compose.waitUntil(30_000) {
            var recreated = false
            instrumentation.runOnMainSync {
                val current = resumedActivity()
                recreated = previous.isDestroyed && current != null && current !== previous
            }
            recreated
        }
    }

    @After fun finishActivities() {
        if (!instrumentation.targetContext.packageName.endsWith(".smoke")) return
        instrumentation.runOnMainSync {
            val monitor = ActivityLifecycleMonitorRegistry.getInstance()
            Stage.values().filterNot { it == Stage.DESTROYED }
                .flatMap { monitor.getActivitiesInStage(it) }
                .filterIsInstance<MainActivity>()
                .forEach { it.finish() }
        }
        instrumentation.waitForIdleSync()
    }

    /**
     * 역할: 화면에서 지정한 요소나 문구가 나타날 때까지 기다린다.
     * 입력: matcher: SemanticsMatcher.
     * 출력: 없음(Unit).
     */
    private fun waitFor(matcher: SemanticsMatcher) {
        compose.waitUntil(30_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    }
    /**
     * 역할: 조건이 참이 될 때까지 제한 시간 동안 반복 확인한다.
     * 입력: check: () -> Boolean.
     * 출력: 없음(Unit).
     */
    private fun eventually(check: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 45_000
        while (!check()) {
            if (SystemClock.elapsedRealtime() >= deadline) error("Timed out waiting for notification state")
            SystemClock.sleep(100)
        }
    }

    private fun showGroup(kind: NotificationKind) {
        val group = hasTestTag("alarm-group-${kind.key}")
        compose.onNodeWithTag("settings-list").performScrollToNode(group)
        if (compose.onAllNodesWithTag("alarm-add-${kind.key}").fetchSemanticsNodes().isEmpty()) {
            compose.onNode(group).performScrollTo().performClick()
        }
    }

    private fun enterTime(hour: String, minute: String) {
        compose.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement(hour)
        compose.onAllNodes(hasSetTextAction()).onLast().performTextReplacement(minute)
    }

    /**
     * 역할: 테스트 시나리오의 기대 결과를 검증한다.
     * 입력: 없음.
     * 출력: 없음(Unit).
     */
    @Test fun permissionTimesBackgroundDeliveryAndTapDestinations() = runBlocking<Unit> {
        val context = instrumentation.targetContext
        check(context.packageName.endsWith(".smoke"))
        val repository = (context.applicationContext as NeoApplication).repository
        check(repository.preferences.first().mealKeyConfigured) {
            "Build the isolated APK with a synthetic NEIS key for the cached meal notifications"
        }
        instrumentation.startActivitySync(Intent.makeMainActivity(ComponentName(context, MainActivity::class.java)))
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.cancelAll()
        val today = schoolToday()
        val tomorrow = today.plusDays(1)
        val selection = ClassSelection(School(424242, "알림검증고등학교", "대전"), 2, 1)
        val school = NeisSchoolRef("G10", "fixture", "급식알림검증고등학교", "검증교육청", "검증 주소")
        val now = System.currentTimeMillis()
        val timetable = TimetableSnapshot(selection, weekStart(today).toString(), fetchedAt = now, classCounts = listOf(1, 1), slots = listOf(
            LessonSlot(today.toString(), 2, "09:10", Lesson("알림영어", "김선생")),
            LessonSlot(today.toString(), 1, "08:10", Lesson("알림수학", "이선생")),
        ))
        val meals = MealSnapshot(school, weekStart(today).toString(), now, listOf(
            MealEntry(today.toString(), "3", "석식", "", listOf("검증저녁밥", "검증저녁국")),
            MealEntry(today.toString(), "2", "중식", "", listOf("검증점심밥", "검증점심국")),
        ))
        val database = Room.databaseBuilder(context, TimetableDatabase::class.java, "timetables.db").addMigrations(Migration1To2).build()
        try {
            val nextLesson = LessonSlot(tomorrow.toString(), 1, "08:10", Lesson("내일과학", "박선생"))
            for ((week, slots) in (timetable.slots + nextLesson).groupBy { weekStart(LocalDate.parse(it.date)).toString() }) {
                val snapshot = timetable.copy(weekStart = week, slots = slots)
                database.snapshots().save(SnapshotEntity(selection.school.code, 2, 1, week, Json.encodeToString(snapshot)))
            }
            val nextMeal = MealEntry(tomorrow.toString(), "2", "중식", "", listOf("검증내일밥"))
            for ((week, entries) in (meals.meals + nextMeal).groupBy { weekStart(LocalDate.parse(it.date)).toString() }) {
                val snapshot = meals.copy(weekStart = week, meals = entries)
                database.meals().save(MealSnapshotEntity(school.officeCode, school.schoolCode, week, Json.encodeToString(snapshot)))
            }
        } finally { database.close() }
        repository.select(selection)
        repository.setMealSchool(selection.school.code, school)
        repository.finishInitialSetup()
        val timetableAlarm = DailyAlarm("test-timetable", NotificationKind.TIMETABLE, 450)
        val mealAlarm = DailyAlarm("test-meals", NotificationKind.MEALS, 690)
        repository.saveAlarm(timetableAlarm)
        repository.saveAlarm(mealAlarm)
        waitFor(hasContentDescription("오늘"))
        compose.onNodeWithContentDescription("설정").performClick()
        compose.onNodeWithTag("settings-list").performScrollToNode(hasTestTag("alarm-group-timetable"))
        compose.onNodeWithTag("alarm-group-timetable").assertTextContains("켜짐 1개")
        compose.onNodeWithTag("alarm-group-meals").assertTextContains("켜짐 1개")
        compose.onNodeWithTag("alarm-row-${timetableAlarm.id}").assertDoesNotExist()
        compose.onNodeWithText("알림 권한이 꺼져 있어요. 시스템 설정에서 허용해 주세요.").performScrollTo().assertIsDisplayed()
        assertFalse(DailyNotificationPublisher.allowed(context))
        assertTrue(manager.activeNotifications.isEmpty())

        showGroup(NotificationKind.TIMETABLE)
        compose.onNodeWithTag("alarm-row-${timetableAlarm.id}").performScrollTo().performClick()
        enterTime("24", "45")
        compose.onNodeWithText("저장").assertIsNotEnabled()
        enterTime("06", "45")
        compose.onNodeWithText("저장").performScrollTo().performClick()
        eventually { runBlocking { repository.preferences.first().alarms.any { it.id == timetableAlarm.id && it.minutes == 405 } } }
        assertTrue(mealAlarm in repository.preferences.first().alarms)

        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        recreateActivity()
        waitFor(hasContentDescription("설정"))
        compose.onNodeWithContentDescription("설정").performClick()
        showGroup(NotificationKind.TIMETABLE)
        compose.onNodeWithTag("alarm-row-${timetableAlarm.id}").assertTextContains("06:45")
        showGroup(NotificationKind.MEALS)
        compose.onNodeWithTag("alarm-add-timetable").assertExists()
        compose.onNodeWithTag("alarm-add-meals").performScrollTo().performClick()
        compose.onNodeWithText("저장").performScrollTo().performClick()
        waitFor(hasTestTag("alarm-error"))
        assertEquals(2, repository.preferences.first().alarms.size)
        compose.onNodeWithTag("alarm-target-TOMORROW").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithTag("alarm-error").assertDoesNotExist()
        compose.onNodeWithTag("alarm-target-TODAY").performScrollTo().performClick()
        compose.onNodeWithText("저장").performScrollTo().performClick()
        waitFor(hasTestTag("alarm-error"))
        compose.onAllNodes(hasSetTextAction()).onLast().performTextReplacement("31")
        compose.onNodeWithTag("alarm-error").assertDoesNotExist()
        compose.onAllNodes(hasSetTextAction()).onLast().performTextReplacement("30")
        compose.onNodeWithText("저장").performScrollTo().performClick()
        waitFor(hasTestTag("alarm-error"))
        compose.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement("19")
        compose.onNodeWithTag("alarm-error").assertDoesNotExist()
        enterTime("19", "00")
        compose.onNodeWithTag("alarm-target-TOMORROW").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithText("저장").performScrollTo().performClick()
        eventually { runBlocking { repository.preferences.first().alarms.size == 3 } }
        val tomorrowAlarm = repository.preferences.first().alarms.single { it.target == NotificationTarget.TOMORROW }
        compose.onNodeWithTag("alarm-row-${tomorrowAlarm.id}").performScrollTo().assertTextContains("내일 급식")
        compose.onNodeWithTag("alarm-switch-${tomorrowAlarm.id}").performScrollTo().performClick()
        eventually { runBlocking { repository.preferences.first().alarms.any { it.id == tomorrowAlarm.id && !it.enabled } } }
        compose.onNodeWithTag("alarm-group-meals").assertTextContains("켜짐 1개")
        compose.onNodeWithTag("alarm-row-${tomorrowAlarm.id}").performScrollTo().performClick()
        compose.onNodeWithText("삭제").performScrollTo().performClick()
        compose.onNodeWithTag("alarm-confirm-delete").performClick()
        eventually { runBlocking { repository.preferences.first().alarms.size == 2 } }
        waitFor(hasTestTag("alarm-add-meals"))

        val due = ZonedDateTime.now(SchoolZone).plusMinutes(3)
        org.junit.Assume.assumeTrue("The forced alarm must be registered for today's delivery date", due.toLocalDate() == today)
        val minutes = due.hour * 60 + due.minute
        repository.saveAlarm(timetableAlarm.copy(minutes = minutes), isNew = false)
        repository.saveAlarm(mealAlarm.copy(minutes = minutes), isNew = false)
        val nextMeal = DailyAlarm("test-next-meals", NotificationKind.MEALS, minutes, NotificationTarget.TOMORROW)
        val nextTimetable = DailyAlarm("test-next-timetable", NotificationKind.TIMETABLE, minutes, NotificationTarget.TOMORROW)
        repository.saveAlarm(nextMeal)
        repository.saveAlarm(nextTimetable)
        compose.waitForIdle()
        val scheduler = DailyNotificationScheduler(context)
        assertTrue("Grant SCHEDULE_EXACT_ALARM to the isolated test package", scheduler.canScheduleExactly())
        scheduler.synchronize(repository.preferences.first())
        val background = compose.runOnIdle {
            checkNotNull(resumedActivity()).also { check(it.moveTaskToBack(true)) }
        }
        compose.waitUntil(30_000) {
            var stopped = false
            instrumentation.runOnMainSync {
                val monitor = ActivityLifecycleMonitorRegistry.getInstance()
                stopped = background in monitor.getActivitiesInStage(Stage.STOPPED)
            }
            stopped
        }
        val alarmIntent = Intent(context, DailyAlarmReceiver::class.java).setAction("${context.packageName}.daily.minute")
            .putExtra("date", today.toString()).putExtra("minutes", minutes)
        val alarm = PendingIntent.getBroadcast(context, 7231, alarmIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        context.getSystemService(AlarmManager::class.java).setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 3_000, alarm)
        eventually { manager.activeNotifications.size == 4 }
        val posted = manager.activeNotifications.associateBy { it.tag }
        val scheduleNotification = posted.getValue(timetableAlarm.id)
        val nextTimetableNotification = posted.getValue(nextTimetable.id)
        val mealNotification = posted.getValue(mealAlarm.id)
        val nextMealNotification = posted.getValue(nextMeal.id)
        assertEquals("오늘의 시간표에요", scheduleNotification.notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals("1교시 08:10 알림수학 이선생\n2교시 09:10 알림영어 김선생", scheduleNotification.notification.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString())
        assertEquals("오늘의 급식이에요", mealNotification.notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals("중식\n검증점심밥\n검증점심국\n\n석식\n검증저녁밥\n검증저녁국", mealNotification.notification.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString())
        assertEquals("내일의 급식이에요", nextMealNotification.notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals("중식\n검증내일밥", nextMealNotification.notification.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString())
        assertEquals("내일의 시간표에요", nextTimetableNotification.notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals("1교시 08:10 내일과학 박선생", nextTimetableNotification.notification.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString())
        assertNotEquals(scheduleNotification.notification.channelId, mealNotification.notification.channelId)
        eventually { runBlocking { posted.keys.all { repository.notificationDelivered(requireNotNull(it), today) } } }
        // A duplicate broadcast, including one after editing the time, must not re-deliver this ID today.
        val work = WorkManager.getInstance(context)
        fun dispatches(minute: Int) = work.getWorkInfosForUniqueWork("daily-minute-$today-$minute").get(5, TimeUnit.SECONDS)
        eventually { dispatches(minutes).any { it.state == WorkInfo.State.SUCCEEDED } }
        val firstDispatch = dispatches(minutes).map { it.id }.toSet()
        alarm.send()
        eventually { dispatches(minutes).any { it.id !in firstDispatch && it.state == WorkInfo.State.SUCCEEDED } }
        val editedMinutes = (minutes + 1) % 1440
        repository.saveAlarm(mealAlarm.copy(minutes = editedMinutes), isNew = false)
        scheduler.synchronizeCurrent()
        context.sendBroadcast(Intent(alarmIntent).putExtra("minutes", editedMinutes))
        eventually { dispatches(editedMinutes).any { it.state == WorkInfo.State.SUCCEEDED } }
        eventually { work.getWorkInfosByTag(DailyNotificationWorker::class.java.name).get(5, TimeUnit.SECONDS).all { it.state.isFinished } }
        assertTrue(manager.activeNotifications.filter { it.tag == mealAlarm.id }.all { it.postTime == mealNotification.postTime })
        assertTrue(manager.activeNotifications.any { it.tag == timetableAlarm.id && it.postTime == scheduleNotification.postTime })
        assertTrue(manager.activeNotifications.any { it.tag == nextMeal.id && it.postTime == nextMealNotification.postTime })

        scheduleNotification.notification.contentIntent.send()
        waitFor(hasTestTag("today-viewport"))
        nextTimetableNotification.notification.contentIntent.send()
        waitFor(hasTestTag("timetable-date-$tomorrow"))
        compose.onNodeWithTag("timetable-date-$tomorrow").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithTag("week-cell-$tomorrow-1").assertTextContains("내일과학", substring = true)
        nextMealNotification.notification.contentIntent.send()
        waitFor(hasText("검증내일밥", substring = true))
        compose.onNodeWithText("급식 학교 변경").assertDoesNotExist()
        compose.onNodeWithContentDescription("설정").performClick()
        showGroup(NotificationKind.TIMETABLE)
        compose.onNodeWithTag("alarm-switch-${timetableAlarm.id}").performScrollTo().performClick()
        eventually { manager.activeNotifications.none { it.tag == timetableAlarm.id } }
        assertTrue(manager.activeNotifications.any { it.tag == nextMeal.id })
        recreateActivity()
        waitFor(hasContentDescription("설정"))
        compose.onNodeWithContentDescription("설정").performClick()
        showGroup(NotificationKind.TIMETABLE)
        compose.onNodeWithTag("alarm-switch-${timetableAlarm.id}").performScrollTo().assertIsOff()
        showGroup(NotificationKind.MEALS)
        compose.onNodeWithTag("alarm-switch-${mealAlarm.id}").performScrollTo().assertIsOn()
        repository.preferences.first().alarms.forEach { repository.deleteAlarm(it.id) }
        manager.cancelAll()
    }
}
