package io.github.mchany.comciganneo

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mchany.comciganneo.data.AppRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SchoolSearchEntryTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun imeSearchCollapsesIntroductionOnInitialSetup() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        check(context.packageName.endsWith(".smoke"))
        check(runBlocking { AppRepository(context).preferences.first().selection == null }) {
            "Run this test with fresh .smoke app data."
        }
        compose.waitUntil(15_000) {
            compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size == 1
        }
        compose.onNodeWithText("우리 반의 하루,\n한눈에.").assertIsDisplayed()
        val input = compose.onNode(hasSetTextAction())
        input.performTextReplacement("중일고등학교")
        input.performImeAction()
        compose.onNodeWithText("우리 반의 하루,\n한눈에.").assertDoesNotExist()
        val result = compose.onNode(hasText("중일고등학교") and !hasSetTextAction())
        compose.waitUntil(45_000) {
            result.isDisplayed()
        }
        compose.onNodeWithText("대전").assertIsDisplayed()
        val title = compose.onNodeWithText("초기 설정 · 1/3").fetchSemanticsNode().boundsInWindow
        val field = input.fetchSemanticsNode().boundsInWindow
        assertTrue("검색 입력란이 제목 바로 아래에 있어야 합니다.", field.top - title.bottom in 0f..field.height)
    }
}
