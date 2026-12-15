package io.github.mchany.comciganneo.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.mchany.comciganneo.model.ClassSelection

internal enum class NeoTab { TODAY, WEEK, MEALS, SETTINGS }

@Composable
/**
 * 역할: 학교 정보와 설정 진입 버튼을 표시한다.
 * 입력: selection: ClassSelection, compact: Boolean, openSetup: () -> Unit, refresh: (() -> Unit)?, refreshing: Boolean, meals: Boolean.
 * 출력: 없음(Unit).
 */
internal fun NeoAppBar(selection: ClassSelection, compact: Boolean, openSetup: () -> Unit,
    refresh: (() -> Unit)?, refreshing: Boolean, meals: Boolean) {
    Surface {
        Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
            .height(48.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable(onClick = openSetup).padding(horizontal = 4.dp)) {
                Text(if (compact) "${selection.school.name} · ${selection.label}" else selection.school.name,
                    style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!compact) Text("${selection.label}  ▾", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary, maxLines = 1)
            }
            if (refresh != null) IconButton(onClick = refresh, enabled = !refreshing) {
                Icon(Icons.Rounded.Refresh, if (meals) "급식 새로고침" else "시간표 새로고침")
            }
        }
    }
}

@Composable
/**
 * 역할: 앱의 화면 탭 이동 UI를 표시한다.
 * 입력: tab: NeoTab, rail: Boolean, select: (NeoTab) -> Unit.
 * 출력: 없음(Unit).
 */
internal fun NeoNavigation(tab: NeoTab, rail: Boolean, select: (NeoTab) -> Unit) {
    val fontScale = LocalDensity.current.fontScale
    val items = listOf(
        Triple(NeoTab.TODAY, "오늘", Icons.Rounded.Today),
        Triple(NeoTab.WEEK, "주간", Icons.Rounded.CalendarViewWeek),
        Triple(NeoTab.MEALS, "급식", Icons.Rounded.Restaurant),
        Triple(NeoTab.SETTINGS, "설정", Icons.Rounded.Settings),
    )
    val colors = MaterialTheme.colorScheme
    val container = colors.surfaceContainer
    if (rail) {
        Surface(color = container) {
            Column(
                Modifier.width(72.dp).fillMaxHeight().selectableGroup()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical)),
            ) {
                items.forEach { (destination, label, icon) ->
                    val selected = tab == destination
                    Column(
                        Modifier.weight(1f).fillMaxWidth()
                            .selectable(selected, role = Role.Tab, onClick = { select(destination) })
                            .semantics { contentDescription = label },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        if (fontScale <= 1.4f) {
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = if (selected) colors.secondaryContainer else Color.Transparent,
                            ) {
                                Icon(
                                    icon,
                                    contentDescription = null,
                                    modifier = Modifier.padding(horizontal = 15.dp, vertical = 3.dp).size(22.dp),
                                    tint = if (selected) colors.onSecondaryContainer else colors.onSurface,
                                )
                            }
                        }
                        Text(
                            label, Modifier.clearAndSetSemantics {},
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            color = if (selected) colors.primary else colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    } else {
        BoxWithConstraints(
            Modifier.fillMaxWidth()
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)
                        .add(WindowInsets(bottom = 8.dp))
                        .union(WindowInsets(bottom = 20.dp)),
                )
                .padding(top = 8.dp),
        ) {
            val horizontalPadding = ((maxWidth - 48.dp * items.size) / 2)
                .coerceIn(0.dp, 16.dp)
            val barWidth = maxWidth - horizontalPadding * 2
            val transition = updateTransition(tab, label = "floating navigation")
            val selectionColor = if (container.luminance() < 0.5f) Color(0xFF111318) else Color(0xFFD3D5DB)
            val density = LocalDensity.current
            val labelStyle = MaterialTheme.typography.labelSmall
            val measurer = rememberTextMeasurer()
            val labelWidths = items.map { (_, label) ->
                with(density) { measurer.measure(label, style = labelStyle, maxLines = 1).size.width.toDp() }
            }
            val availableExpansion = (barWidth - 48.dp * items.size).coerceAtLeast(0.dp)
            val expansionWidth = (labelWidths.max() + 24.dp).coerceAtMost(availableExpansion)
            val collapsedWidth = (barWidth - expansionWidth) / items.size
            val expansion = items.map { (destination, label) ->
                transition.animateFloat(
                    transitionSpec = { tween(durationMillis = 260, easing = FastOutSlowInEasing) },
                    label = "$label width",
                ) { selected -> if (selected == destination) 1f else 0f }.value
            }
            val totalExpansion = expansion.sum()
            val maxLabelWidth = (collapsedWidth + expansionWidth - 48.dp).coerceAtLeast(0.dp)

            Surface(
                modifier = Modifier.padding(horizontal = horizontalPadding),
                shape = CircleShape,
                color = container,
                shadowElevation = 3.dp,
            ) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).height(IntrinsicSize.Min)
                        .selectableGroup(),
                ) {
                    items.forEachIndexed { index, (destination, label, icon) ->
                        val selected = tab == destination
                        val width = collapsedWidth + expansionWidth * (expansion[index] / totalExpansion)
                        val pillAlpha = transition.animateFloat(
                            transitionSpec = { tween(if (targetState == destination) 160 else 100) },
                            label = "$label capsule",
                        ) { target -> if (target == destination) 1f else 0f }.value
                        val labelAlpha = transition.animateFloat(
                            transitionSpec = {
                                if (targetState == destination) tween(durationMillis = 140, delayMillis = 40)
                                else tween(durationMillis = 80)
                            },
                            label = "$label label",
                        ) { target -> if (target == destination) 1f else 0f }.value
                        val labelWidth = labelWidths[index].coerceAtMost(maxLabelWidth)
                        val textWindow = (labelWidth + 6.dp) * expansion[index]
                        val interactions = remember { MutableInteractionSource() }
                        Row(
                            Modifier.weight(width.value).fillMaxHeight()
                                .selectable(
                                    selected = selected,
                                    interactionSource = interactions,
                                    indication = null,
                                    role = Role.Tab,
                                    onClick = { select(destination) },
                                )
                                .semantics { contentDescription = label }
                                .padding(4.dp)
                                .clip(CircleShape)
                                .background(selectionColor.copy(alpha = pillAlpha))
                                .indication(interactions, LocalIndication.current)
                                .padding(horizontal = 4.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                icon,
                                contentDescription = null,
                                modifier = Modifier.size(22.dp),
                                tint = if (selected) colors.primary else colors.onSurface,
                            )
                            if (labelWidth > 0.dp && textWindow > 0.dp && labelAlpha > 0f) {
                                Box(
                                    Modifier.width(textWindow).clipToBounds()
                                        .testTag("floating-tab-label-$label").clearAndSetSemantics {},
                                ) {
                                    Text(
                                        label,
                                        Modifier.wrapContentWidth(Alignment.Start, unbounded = true)
                                            .width(labelWidth + 6.dp).padding(start = 6.dp)
                                            .alpha(labelAlpha),
                                        style = labelStyle,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = colors.primary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
