package com.chefski.flank.design

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp

/**
 * Big words that switch between a page's two or three equal halves: the selected one in ink,
 * the others greyed. Words that don't fit wrap onto the next line. The sections of a detail
 * page are chips instead: see [ChipPicker].
 */
@Composable
fun <T> TextTabs(
    selection: T,
    items: List<Pair<T, String>>,
    modifier: Modifier = Modifier,
    onSelect: (T) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    FlowRow(modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        for ((value, title) in items) {
            val isSelected = value == selection
            val color by animateColorAsState(
                if (isSelected) Flank.colors.ink else Flank.colors.inkSoft,
                Motion.select(),
                label = "tab",
            )
            Box(
                Modifier
                    .pressableChoice(isSelected) {
                        if (!isSelected) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        onSelect(value)
                    }
                    .defaultMinSize(minHeight = 48.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(title, style = Type.title2.bold, color = color)
            }
        }
    }
}
