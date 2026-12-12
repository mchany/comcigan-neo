package io.github.mchany.comciganneo

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.mchany.comciganneo.ui.NeoNavigation
import io.github.mchany.comciganneo.ui.NeoTab
import io.github.mchany.comciganneo.ui.NeoTheme
import io.github.mchany.comciganneo.model.AppPreferences
import io.github.mchany.comciganneo.model.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BottomNavigationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun narrowFloatingBarKeepsAllLargeTextTabsUsable() {
        compose.setContent {
            val density = LocalDensity.current.density
            var selected by remember { mutableStateOf(NeoTab.TODAY) }
            CompositionLocalProvider(LocalDensity provides Density(density, 2f)) {
                NeoTheme {
                    Box(Modifier.width(320.dp).testTag("navigation-frame")) {
                        Box(Modifier.fillMaxWidth()) {
                            NeoNavigation(selected, rail = false) { selected = it }
                        }
                    }
                }
            }
        }

        val frame = compose.onNodeWithTag("navigation-frame").fetchSemanticsNode().boundsInRoot
        val labels = listOf("오늘", "주간", "급식", "설정")

        fun assertSelected(label: String) {
            labels.forEach { text ->
                val tab = compose.onNodeWithText(text)
                if (text == label) tab.assertIsSelected() else tab.assertIsNotSelected()
            }
        }

        assertSelected("오늘")
        val first = compose.onNodeWithText("오늘").fetchSemanticsNode().boundsInRoot
        assertTrue("Left side of navigation must have an inset", first.left - frame.left >= frame.width / 40)
        val last = compose.onNodeWithText("설정").fetchSemanticsNode().boundsInRoot
        assertTrue("Right side of navigation must have an inset", last.right < frame.right)

        labels.forEach { label ->
            val tab = compose.onNodeWithText(label).assertIsDisplayed()
            tab.assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            tab.performClick()
            assertSelected(label)
            val capsule = compose.onNodeWithTag("floating-tab-selection", useUnmergedTree = true)
                .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val labelBounds = compose.onNodeWithText(label, useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            val iconBounds = compose.onNodeWithTag("floating-tab-icon-$label", useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            val touchBounds = tab.fetchSemanticsNode().boundsInRoot
            assertTrue(capsule.top > touchBounds.top && capsule.bottom < touchBounds.bottom)
            assertTrue(capsule.left > touchBounds.left && capsule.right < touchBounds.right)
            assertTrue(iconBounds.top >= capsule.top && labelBounds.bottom <= capsule.bottom)
            assertTrue(labelBounds.top > iconBounds.top)
        }
    }

    @Test fun selectionCapsuleUsesApprovedLightAndDarkColors() {
        var theme by mutableStateOf(ThemeMode.LIGHT)
        var dynamic by mutableStateOf(false)
        compose.setContent {
            NeoTheme(AppPreferences(themeMode = theme, dynamicColor = dynamic)) {
                NeoNavigation(NeoTab.TODAY, rail = false) {}
            }
        }

        val expectedColors = listOf(
            ThemeMode.LIGHT to Color(0xFFD3D5DB),
            ThemeMode.DARK to Color(0xFF111318),
        )
        expectedColors.forEach { (mode, expected) ->
            listOf(false, true).forEach { useDynamicColor ->
                compose.runOnIdle {
                    theme = mode
                    dynamic = useDynamicColor
                }
                val pixels = compose.onNodeWithTag("floating-tab-selection", useUnmergedTree = true)
                    .captureToImage().toPixelMap()
                assertEquals("$mode, dynamicColor=$useDynamicColor", expected, pixels[pixels.width / 2, 2])
            }
        }
    }
}
