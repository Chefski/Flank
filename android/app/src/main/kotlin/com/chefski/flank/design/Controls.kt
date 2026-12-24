package com.chefski.flank.design

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.chefski.flank.R

// Everything that gets pressed: pills, round icon buttons, the switch, and choices. Tabs are
// in TextTabs.kt and ChipPicker.kt, trays in Tray.kt.

// MARK: Icons

/**
 * One of the app's icons (`R.drawable.ic_…`). [description] is what TalkBack reads; leave it
 * out when the text next to the icon says the same.
 */
@Composable
fun FlankIcon(
    @DrawableRes icon: Int,
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
    color: Color = Flank.colors.ink,
    description: String? = null,
) {
    Image(
        painter = painterResource(icon),
        contentDescription = description,
        modifier = modifier.size(size),
        colorFilter = ColorFilter.tint(color),
    )
}

// MARK: Pills

/** The main action of a screen or tray: solid, full width. At most one per screen. */
@Composable
fun PillButton(
    title: String,
    modifier: Modifier = Modifier,
    isQuiet: Boolean = false,
    enabled: Boolean = true,
    @DrawableRes icon: Int? = null,
    onClick: () -> Unit,
) {
    PillFace(title, isQuiet, isSmall = false, enabled, icon, modifier.fillMaxWidth(), onClick)
}

/** A compact action that hugs its label. */
@Composable
fun SmallPillButton(
    title: String,
    modifier: Modifier = Modifier,
    isQuiet: Boolean = true,
    enabled: Boolean = true,
    @DrawableRes icon: Int? = null,
    onClick: () -> Unit,
) {
    PillFace(title, isQuiet, isSmall = true, enabled, icon, modifier, onClick)
}

@Composable
private fun PillFace(
    title: String,
    isQuiet: Boolean,
    isSmall: Boolean,
    enabled: Boolean,
    @DrawableRes icon: Int?,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val colors = Flank.colors
    val fill by animateColorAsState(
        if (isQuiet) Flank.controlFill else colors.ink.copy(alpha = if (enabled) 1f else 0.28f),
        Motion.press(),
        label = "fill",
    )
    val content = if (isQuiet) colors.ink.copy(alpha = if (enabled) 1f else 0.35f) else colors.onInk
    Row(
        modifier
            .pressable(if (isSmall) Press.Pill else Press.Card, enabled = enabled, onClick = onClick)
            // Small pills are drawn at 36dp but still take a full finger.
            .padding(vertical = if (isSmall) 6.dp else 0.dp)
            .background(fill, CircleShape)
            .defaultMinSize(minHeight = if (isSmall) 36.dp else 54.dp)
            .padding(horizontal = 16.dp, vertical = if (isSmall) 8.dp else 14.dp),
        horizontalArrangement = Arrangement.spacedBy(if (isSmall) 6.dp else 8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) FlankIcon(icon, size = if (isSmall) 16.dp else 20.dp, color = content)
        SwappingText(title) {
            Text(
                it,
                style = if (isSmall) Type.subheadline.semibold else Type.headline,
                color = content,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Shows [text], fading from the old words to the new ones while the room for them changes. */
@Composable
private fun SwappingText(text: String, content: @Composable (String) -> Unit) {
    AnimatedContent(
        targetState = text,
        transitionSpec = {
            fadeIn(Motion.settle(60)) togetherWith fadeOut(Motion.leave()) using
                SizeTransform(clip = false) { _, _ -> Motion.select() }
        },
        contentAlignment = Alignment.Center,
        label = "text",
    ) { content(it) }
}

// MARK: Round icon button

/**
 * A round button for one icon: favourite, share, back. Turning it on gives a small bounce.
 *
 * @param label What TalkBack reads; the button shows no text.
 * @param isOn Null for a button that doesn't turn anything on or off.
 * @param tint The icon's colour while [isOn]. It is ink otherwise.
 */
@Composable
fun CircleIconButton(
    @DrawableRes icon: Int,
    label: String,
    modifier: Modifier = Modifier,
    isOn: Boolean? = null,
    tint: Color = Flank.colors.ink,
    onClick: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val reduceMotion = LocalReduceMotion.current
    val bounce = remember { Animatable(1f) }
    var wasOn by remember { mutableStateOf(isOn) }
    LaunchedEffect(isOn) {
        if (isOn == wasOn) return@LaunchedEffect
        wasOn = isOn
        haptics.performHapticFeedback(if (isOn == true) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
        if (isOn == true && !reduceMotion) {
            bounce.animateTo(1.32f, Motion.bouncy(0.14f, 0f))
            bounce.animateTo(1f, Motion.pop())
        }
    }
    val color by animateColorAsState(if (isOn == true) tint else Flank.colors.ink, Motion.select(), label = "icon")
    CircleIcon(
        icon,
        modifier
            .pressable(Press.Card, onClick = onClick)
            .semantics {
                contentDescription = label
                if (isOn != null) stateDescription = if (isOn) "On" else "Off"
            },
        color = color,
        scale = { bounce.value },
    )
}

/** The face of a round icon button: 40dp drawn, 48dp to tap. */
@Composable
fun CircleIcon(
    @DrawableRes icon: Int,
    modifier: Modifier = Modifier,
    color: Color = Flank.colors.ink,
    scale: () -> Float = { 1f },
) {
    val iconSize = (20 * LocalDensity.current.fontScale.coerceIn(1f, 1.35f)).dp
    Box(
        modifier
            .padding(4.dp)
            .size(40.dp)
            .background(Flank.controlFill, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        FlankIcon(
            icon,
            Modifier.graphicsLayer {
                scaleX = scale()
                scaleY = scale()
            },
            iconSize,
            color,
        )
    }
}

// MARK: Select button

/**
 * A small capsule showing the current choice. Pressing it opens a tray of the others.
 *
 * @param label What is being chosen ("Region"), read by TalkBack before the current choice.
 */
@Composable
fun SelectButton(title: String, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val fill = Flank.controlFill
    Row(
        modifier
            .pressable(Press.Pill, role = Role.DropdownList, onClick = onClick)
            .semantics { contentDescription = "$label, $title" }
            .padding(vertical = 6.dp)
            .background(fill, CircleShape)
            .defaultMinSize(minHeight = 36.dp)
            .padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.clearAndSetSemantics {}) {
            SwappingText(title) {
                Text(it, style = Type.subheadline.semibold, color = Flank.colors.ink, maxLines = 1)
            }
        }
        FlankIcon(R.drawable.ic_chevron_down, size = 16.dp, color = Flank.colors.inkSoft)
    }
}

// MARK: Rows of settings

/** The name of a setting, with a grey line under it, taking the width its value leaves. */
@Composable
private fun SettingName(title: String, subtitle: String?, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = Type.body.semibold, color = Flank.colors.ink)
        if (subtitle != null) Text(subtitle, style = Type.subheadline, color = Flank.colors.inkSoft)
    }
}

/** A line of settings with the app's switch at its end. The whole row is the target. */
@Composable
fun SwitchRow(
    title: String,
    isOn: Boolean,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val interactions = remember { MutableInteractionSource() }
    val isPressed by interactions.collectIsPressedAsState()
    Row(
        modifier
            .fillMaxWidth()
            .pressableToggle(isOn, enabled = enabled, interactionSource = interactions) {
                haptics.performHapticFeedback(if (it) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
                onChange(it)
            }
            .alpha(if (enabled) 1f else 0.4f)
            .padding(vertical = Space.row)
            .defaultMinSize(minHeight = 44.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingName(title, subtitle, Modifier.weight(1f))
        SwitchTrack(isOn, isPressed)
    }
}

@Composable
private fun SwitchTrack(isOn: Boolean, isPressed: Boolean) {
    val colors = Flank.colors
    val fill by animateColorAsState(if (isOn) colors.positive else colors.inkFaint, Motion.select(), label = "track")
    val isStretched = isPressed && !LocalReduceMotion.current
    val knob by animateDpAsState(if (isStretched) 33.dp else 26.dp, Motion.select(), label = "knob")
    val travel by animateFloatAsState(if (isOn) 1f else 0f, Motion.select(), label = "travel")
    Box(Modifier.size(54.dp, 32.dp).background(fill, CircleShape).padding(3.dp)) {
        Box(
            Modifier
                .offset { IntOffset(((48.dp - knob).toPx() * travel).toInt(), 0) }
                .size(knob, 26.dp)
                .background(Color.White, CircleShape),
        )
    }
}

/** A line of settings that leads to more, with its current value at the end. */
@Composable
fun ValueRow(
    title: String,
    value: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier
            .fillMaxWidth()
            .pressable(Press.Row, onClick = onClick)
            .padding(vertical = Space.row)
            .defaultMinSize(minHeight = 44.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingName(title, subtitle, Modifier.weight(1f))
        Text(
            value,
            style = Type.body,
            color = Flank.colors.inkSoft,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// MARK: Option row

/** One choice in a tray: an optional picture, the name, and a round check. */
@Composable
fun OptionRow(
    title: String,
    isSelected: Boolean,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    Row(
        modifier
            .fillMaxWidth()
            .pressableChoice(isSelected, Press.Row, role = Role.RadioButton) {
                if (!isSelected) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                onClick()
            }
            .padding(vertical = Space.row)
            .defaultMinSize(minHeight = 28.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.invoke()
        SettingName(title, subtitle, Modifier.weight(1f))
        CheckCircle(isSelected)
    }
}

/** An empty ring that fills in with a tick. */
@Composable
fun CheckCircle(isOn: Boolean, modifier: Modifier = Modifier) {
    val colors = Flank.colors
    val size = (24 * LocalDensity.current.fontScale).coerceIn(24f, 36f).dp
    val reduceMotion = LocalReduceMotion.current
    // Popping in is the reward; the one losing its tick just steps back.
    val fill by animateFloatAsState(if (isOn) 1f else 0f, if (isOn) Motion.pop() else Motion.press(), label = "check")
    Box(modifier.size(size).border(2.dp, colors.inkFaint, CircleShape), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .graphicsLayer {
                    alpha = fill.coerceIn(0f, 1f)
                    val scale = if (reduceMotion) 1f else 0.4f + 0.6f * fill
                    scaleX = scale
                    scaleY = scale
                }
                .size(size)
                .background(colors.ink, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            FlankIcon(R.drawable.ic_check, size = size * 0.66f, color = colors.onInk)
        }
    }
}
