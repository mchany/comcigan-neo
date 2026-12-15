package io.github.mchany.comciganneo

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.semantics.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.format.DateTimeFormatter
import java.time.LocalDate

/** Opt-in real-server test. Requires -PemulatorSmoke=true to isolate user settings. */
@RunWith(AndroidJUnit4::class)
class EmulatorSmokeTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    /**
     * 역할: 화면에서 지정한 요소나 문구가 나타날 때까지 기다린다.
     * 입력: matcher: SemanticsMatcher, timeout: Long.
     * 출력: 없음(Unit).
     */
    private fun waitFor(matcher: SemanticsMatcher, timeout: Long = 45_000) {
        compose.waitUntil(timeoutMillis = timeout) {
            compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
        }
    }
    private fun scrollToSchoolSetupItem(matcher: SemanticsMatcher) {
        val ready = "school-setup-ready"
        val failure = hasTestTag("school-setup-error")
        waitFor(hasTestTag(ready))
        compose.onNodeWithTag(ready).performScrollToNode(matcher or failure)
        val errors = compose.onAllNodes(failure)
        check(errors.fetchSemanticsNodes().isEmpty()) {
            errors.onFirst().printToString()
        }
    }

    /**
     * 역할: 현재 테스트 화면을 지정한 파일 이름으로 저장한다.
     * 입력: name: String.
     * 출력: 없음(Unit).
     */
    private fun screenshot(name: String) {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.uiAutomation.waitForIdle(200, 3_000)
        val directory = File(instrumentation.targetContext.getExternalFilesDir(null), "debug-screenshots").apply { mkdirs() }
        val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    private fun displayedWeekStart(): LocalDate {
        val matcher = SemanticsMatcher("published timetable") {
            it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("week-table-") == true
        }
        waitFor(matcher)
        val tag = compose.onNode(matcher).fetchSemanticsNode().config[SemanticsProperties.TestTag]
        return LocalDate.parse(tag.removePrefix("week-table-"))
    }

    /**
     * 역할: 테스트 시나리오의 기대 결과를 검증한다.
     * 입력: 없음.
     * 출력: 없음(Unit).
     */
    @Test fun onboardingWeekThemeAndRecreation() {
        check(InstrumentationRegistry.getInstrumentation().targetContext.packageName.endsWith(".smoke")) {
            "Run with -PemulatorSmoke=true so normal app settings are preserved"
        }
        waitFor(hasText("학교 검색") or hasContentDescription("설정"))
        if (compose.onAllNodesWithText("학교 검색").fetchSemanticsNodes().isEmpty()) {
            compose.onNodeWithContentDescription("설정").performClick()
            compose.onNodeWithText("변경").performClick()
        }
        val schoolName = "중일고등학교"
        compose.onNode(hasSetTextAction()).performTextReplacement(schoolName)
        compose.onNodeWithText("학교 검색").performClick()
        val schoolResult = hasText(schoolName) and !hasSetTextAction()
        scrollToSchoolSetupItem(schoolResult)
        compose.onNode(schoolResult).performClick()
        val startClass = hasTestTag("school-setup-start-class")
        scrollToSchoolSetupItem(startClass)
        compose.onNode(startClass).performClick()
        waitFor(hasText("급식 학교 선택") or hasContentDescription("오늘"))
        if (compose.onAllNodesWithText("급식 학교 선택").fetchSemanticsNodes().isNotEmpty()) {
            screenshot("00-meal-setup")
            if (BuildConfig.NEIS_API_KEY.isBlank()) {
                compose.onNodeWithText("나중에 설정").performScrollTo().performClick()
            } else {
                val mealSchoolResult = hasText(schoolName) and hasClickAction() and !hasSetTextAction()
                waitFor(mealSchoolResult)
                compose.onNode(mealSchoolResult).performScrollTo().performClick()
                waitFor(hasText("이 학교 연결"))
                compose.onNodeWithText("이 학교 연결").performClick()
            }
        }
        waitFor(hasText("초기 설정 · 3/3") or hasContentDescription("오늘"))
        if (compose.onAllNodesWithText("초기 설정 · 3/3").fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithText("설정 완료").performScrollTo().performClick()
        }
        waitFor(hasContentDescription("오늘"))
        compose.onNodeWithContentDescription("오늘").performClick()
        waitFor(hasTestTag("today-viewport"))
        screenshot("01-today")

        compose.onNodeWithContentDescription("주간").performClick()
        val firstStart = displayedWeekStart()
        compose.onNodeWithText("금 ${firstStart.plusDays(4).format(DateTimeFormatter.ofPattern("M.d"))}").assertIsDisplayed()
        screenshot("02-week")
        compose.onNodeWithText("다음 주").performClick()
        compose.waitUntil(timeoutMillis = 45_000) {
            compose.onAllNodesWithTag("week-table-$firstStart").fetchSemanticsNodes().isEmpty() &&
                compose.onAllNodesWithText("다음 주").fetchSemanticsNodes().isNotEmpty()
        }
        check(displayedWeekStart() > firstStart) { "Period selection must display a later published date" }
        screenshot("03-next-week")
        compose.onNodeWithContentDescription("목록으로 보기").performClick()
        waitFor(hasText("월요일", substring = true))
        screenshot("04-week-list")

        compose.onNodeWithContentDescription("설정").performClick()
        compose.onNodeWithText("어둡게").performClick()
        waitFor(hasText("어둡게") and isSelected())
        if (compose.onAllNodes(hasContentDescription("교사명 표시") and isOn()).fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithContentDescription("교사명 표시").performClick()
        }
        waitFor(hasContentDescription("교사명 표시") and isOff())
        compose.onNodeWithContentDescription("교사명 표시").assertIsOff()
        screenshot("05-dark-settings")

        compose.onNodeWithContentDescription("오늘").performClick()
        waitFor(hasTestTag("today-viewport"))
        screenshot("06-dark-today")
        compose.activityRule.scenario.recreate()
        waitFor(hasTestTag("today-viewport"))
        screenshot("07-recreated")

        compose.onNodeWithContentDescription("설정").performClick()
        compose.onNodeWithText("변경").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement(schoolName)
        compose.onNodeWithText("학교 검색").performClick()
        waitFor(schoolResult)
        compose.onNode(schoolResult).assertIsDisplayed()
        compose.onNodeWithContentDescription("돌아가기").performClick()
        compose.onNodeWithText("변경").performClick()
        compose.onNodeWithText("우리 반의 하루,\n한눈에.").assertIsDisplayed()
        compose.onNodeWithTag("school-setup-result").assertDoesNotExist()
    }
}
