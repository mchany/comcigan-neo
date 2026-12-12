package io.github.mchany.comciganneo

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.mchany.comciganneo.ui.NeoNavigation
import io.github.mchany.comciganneo.ui.NeoTab
import io.github.mchany.comciganneo.ui.NeoTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BottomNavigationTest {
    @get:Rule val compose = createComposeRule()
    private val tabNames = listOf("오늘", "주간", "급식", "설정")

    @Test fun compactTabsKeepTouchTargetsAndOnlySelectedLabelAtLargeText() {
        showNavigation(fontScale = 2f)
        tabNames.forEach { name ->
            val tab = compose.onNodeWithContentDescription(name).assertIsDisplayed()
            tab.assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
            assertSelected(name)
            compose.onNodeWithTag("floating-tab-label-$name", useUnmergedTree = true).assertIsDisplayed()
            assertTrue(width(name) > width(tabNames.first { it != name }))
        }
    }

    @Test fun distantSelectionChangesWidthsAndRapidRetargetSettlesAtLastTab() {
        compose.mainClock.autoAdvance = false
        showNavigation()
        val initialToday = width("오늘")
        val initialSettings = width("설정")
        compose.onNodeWithContentDescription("설정").performClick()
        compose.mainClock.advanceTimeByFrame()
        assertSelected("설정")
        compose.mainClock.advanceTimeBy(112)
        assertTrue(width("오늘") < initialToday)
        assertTrue(width("설정") > initialSettings)
        assertTrue(width("오늘") > initialSettings)

        compose.onNodeWithContentDescription("주간").performClick()
        compose.mainClock.advanceTimeBy(400)
        assertSelected("주간")
        assertTrue(width("주간") > width("설정"))
        compose.onNodeWithTag("floating-tab-label-주간", useUnmergedTree = true).assertIsDisplayed()
    }

    private fun showNavigation(fontScale: Float = 1f) {
        compose.setContent {
            val density = LocalDensity.current.density
            var selected by remember { mutableStateOf(NeoTab.TODAY) }
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
                NeoTheme {
                    Box(Modifier.width(320.dp)) {
                        NeoNavigation(selected, rail = false) { selected = it }
                    }
                }
            }
        }
    }

    private fun width(name: String): Float =
        compose.onNodeWithContentDescription(name).fetchSemanticsNode().boundsInRoot.width

    private fun assertSelected(selected: String) {
        tabNames.forEach { name ->
            val tab = compose.onNodeWithContentDescription(name)
            if (name == selected) tab.assertIsSelected() else {
                tab.assertIsNotSelected()
                if (compose.mainClock.autoAdvance) {
                    compose.onNodeWithTag("floating-tab-label-$name", useUnmergedTree = true).assertDoesNotExist()
                }
            }
        }
    }
}
