package com.chefski.flank.design

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * The app's tap feedback: the content gives a little under the finger, and rows also light
 * up behind. The highlight reaches a little past a row, so the row itself can stay aligned
 * with the page.
 */
enum class Press(internal val scale: Float, internal val highlights: Boolean) {
    /** A list row. */
    Row(0.98f, true),
    /** Something with a fill of its own. */
    Card(0.965f, false),
    /** A small pill or chip. */
    Pill(0.95f, false),
    /** An icon in the dock. */
    Icon(0.88f, false),
}

@Composable
fun rememberPress(kind: Press): IndicationNodeFactory {
    val reduceMotion = LocalReduceMotion.current
    val fill = Flank.controlFill
    val focus = Flank.colors.sky
    return remember(kind, reduceMotion, fill, focus) { PressIndication(kind, reduceMotion, fill, focus) }
}

/** Makes something a button, with the app's own feedback in place of a ripple. */
@Composable
fun Modifier.pressable(
    kind: Press = Press.Card,
    enabled: Boolean = true,
    label: String? = null,
    role: Role? = Role.Button,
    interactionSource: MutableInteractionSource? = null,
    onClick: () -> Unit,
): Modifier = clickable(
    interactionSource = interactionSource,
    indication = rememberPress(kind),
    enabled = enabled,
    onClickLabel = label,
    role = role,
    onClick = onClick,
)

/** [pressable] for one of several choices. */
@Composable
fun Modifier.pressableChoice(
    isSelected: Boolean,
    kind: Press = Press.Card,
    enabled: Boolean = true,
    role: Role = Role.Tab,
    onClick: () -> Unit,
): Modifier = selectable(
    selected = isSelected,
    interactionSource = null,
    indication = rememberPress(kind),
    enabled = enabled,
    role = role,
    onClick = onClick,
)

@Composable
fun Modifier.pressableToggle(
    isOn: Boolean,
    kind: Press = Press.Row,
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource? = null,
    onChange: (Boolean) -> Unit,
): Modifier = toggleable(
    value = isOn,
    interactionSource = interactionSource,
    indication = rememberPress(kind),
    enabled = enabled,
    role = Role.Switch,
    onValueChange = onChange,
)

private data class PressIndication(
    private val kind: Press,
    private val reduceMotion: Boolean,
    private val fill: Color,
    private val focus: Color,
) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        PressNode(interactionSource, kind, reduceMotion, fill, focus)
}

/** Draws the press without recomposing or laying out what is being pressed. */
private class PressNode(
    private val interactions: InteractionSource,
    private val kind: Press,
    private val reduceMotion: Boolean,
    private val fill: Color,
    private val focus: Color,
) : Modifier.Node(), DrawModifierNode {
    private val pressed = Animatable(0f)
    private val lit = Animatable(0f)
    private var isFocused = false

    override fun onAttach() {
        coroutineScope.launch {
            var presses = 0
            var hovers = 0
            var focuses = 0
            interactions.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> presses++
                    is PressInteraction.Release, is PressInteraction.Cancel -> presses = (presses - 1).coerceAtLeast(0)
                    is HoverInteraction.Enter -> hovers++
                    is HoverInteraction.Exit -> hovers = (hovers - 1).coerceAtLeast(0)
                    is FocusInteraction.Focus -> focuses++
                    is FocusInteraction.Unfocus -> focuses = (focuses - 1).coerceAtLeast(0)
                }
                if (isFocused != focuses > 0) {
                    isFocused = focuses > 0
                    invalidateDraw()
                }
                val isDown = presses > 0
                launch { pressed.animateTo(if (isDown) 1f else 0f, if (reduceMotion) Motion.reduced() else Motion.press()) }
                launch { lit.animateTo(if (isDown || hovers > 0) 1f else 0f, Motion.reduced()) }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        val press = pressed.value
        if (kind.highlights && lit.value > 0.001f) {
            val outset = 12.dp.toPx()
            drawRoundRect(
                color = fill,
                topLeft = Offset(-outset, 0f),
                size = Size(size.width + outset * 2, size.height),
                cornerRadius = CornerRadius(Radius.medium.toPx()),
                alpha = lit.value.coerceIn(0f, 1f),
            )
        }
        if (reduceMotion || press == 0f) {
            this@draw.drawContent()
        } else {
            scale(1f - (1f - kind.scale) * press) { this@draw.drawContent() }
        }
        // Only a keyboard, a d-pad or a switch gives focus, and those need to see where they are.
        if (isFocused) drawFocusRing(if (kind == Press.Row) Radius.medium else null)
    }

    private fun ContentDrawScope.drawFocusRing(radius: Dp?) {
        val outset = 4.dp.toPx()
        val ring = Size(size.width + outset * 2, size.height + outset * 2)
        drawRoundRect(
            color = focus,
            topLeft = Offset(-outset, -outset),
            size = ring,
            cornerRadius = CornerRadius(radius?.toPx() ?: minOf(ring.minDimension / 2, 36.dp.toPx())),
            style = androidx.compose.ui.graphics.drawscope.Stroke(2.5.dp.toPx()),
        )
    }
}
