package io.github.mchany.comciganneo

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.mchany.comciganneo.model.School
import io.github.mchany.comciganneo.ui.SetupScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SchoolSearchLayoutTest {
    @get:Rule val compose = createComposeRule()

    private val firstSchool = School(41, "중일고등학교", "대전")
    private val state = mutableStateOf(NeoState())
    private val submissions = mutableListOf<String>()
    private val confirmed = mutableListOf<Pair<Int, Int>>()
    private val input get() = compose.onNode(hasSetTextAction())
    private val search get() = compose.onNodeWithText("학교 검색")
    private val intro get() = compose.onNodeWithText("우리 반의 하루,\n한눈에.")

    private fun show(restoration: StateRestorationTester? = null) {
        val content: @androidx.compose.runtime.Composable () -> Unit = {
            MaterialTheme {
                SetupScreen(
                    state = state.value,
                    onSearch = { query ->
                        submissions += query
                        state.value = if (query.trim().length < 2) {
                            state.value.copy(setupError = "학교 이름을 두 글자 이상 입력해 주세요.")
                        } else {
                            NeoState(searching = true)
                        }
                    },
                    onCandidate = { state.value = state.value.copy(candidate = it, classCounts = listOf(1)) },
                    onSelect = { grade, room -> confirmed += grade to room },
                    onClose = {},
                )
            }
        }
        if (restoration == null) compose.setContent(content) else restoration.setContent(content)
    }

    private fun setState(value: NeoState) = compose.runOnIdle { state.value = value }

    @Test fun buttonCollapsesIntroductionAndShowsFirstResult() {
        setState(NeoState(searched = true, searchResults = listOf(firstSchool)))
        show()
        compose.onNodeWithTag("school-setup-result").assertDoesNotExist()
        input.performTextReplacement(firstSchool.name)
        intro.assertIsDisplayed()
        search.performClick()
        intro.assertDoesNotExist()
        input.assertIsDisplayed()
        search.assertIsNotEnabled()
        setState(NeoState(searched = true, searchResults = listOf(firstSchool)))
        compose.onNodeWithTag("school-setup-result").assertIsDisplayed()
        compose.onNodeWithText("대전").assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf(firstSchool.name), submissions) }
    }

    @Test fun imeValidatesInputAndIgnoresSearchWhileLoading() {
        show()
        input.performTextReplacement(" 가 ")
        search.assertIsNotEnabled()
        input.performImeAction()
        intro.assertIsDisplayed()
        compose.onNodeWithText("학교 이름을 두 글자 이상 입력해 주세요.").assertExists()
        input.performTextReplacement(firstSchool.name)
        input.performImeAction()
        input.performImeAction()
        intro.assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf(" 가 ", firstSchool.name), submissions) }
    }

    @Test fun emptyAndFailedSearchShowOneMessageAndRestoreInput() {
        val restoration = StateRestorationTester(compose)
        show(restoration)
        input.performTextReplacement(firstSchool.name)
        input.performImeAction()
        setState(NeoState(searched = true))
        compose.onNodeWithText("검색된 학교가 없어요. 학교 이름을 줄여서 검색해 보세요.").assertIsDisplayed()
        setState(NeoState(searched = true, setupError = "연결을 확인해 주세요."))
        compose.onAllNodesWithTag("school-setup-error").assertCountEquals(1)
        compose.onNodeWithText("연결을 확인해 주세요.").assertIsDisplayed()
        restoration.emulateSavedInstanceStateRestore()
        intro.assertDoesNotExist()
        input.assertTextContains(firstSchool.name)
    }

    @Test fun repeatSearchReturnsToFirstResultAndClassCanBeConfirmed() {
        show()
        input.performTextReplacement(firstSchool.name)
        input.performImeAction()
        val others = (1..20).map { School(100 + it, "검증학교 $it", "대전") }
        setState(NeoState(searched = true, searchResults = listOf(firstSchool) + others))
        val list = compose.onNodeWithTag("school-setup-ready")
        list.performScrollToNode(hasText(others.last().name))
        list.performScrollToIndex(0)
        val initialTop = input.getUnclippedBoundsInRoot().top
        list.performSemanticsAction(SemanticsActions.ScrollBy) { scroll -> check(scroll(0f, 24f)) }
        assertTrue(input.getUnclippedBoundsInRoot().top < initialTop)
        input.performImeAction()
        setState(NeoState(searched = true, searchResults = others))
        assertEquals(initialTop, input.getUnclippedBoundsInRoot().top)
        compose.onNodeWithText(others.first().name).assertIsDisplayed()
        list.performScrollToNode(hasText(others.last().name))
        compose.onNodeWithText(others.last().name).performClick()
        compose.onNodeWithTag("school-setup-start-class").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(listOf(1 to 1), confirmed) }
    }
}
