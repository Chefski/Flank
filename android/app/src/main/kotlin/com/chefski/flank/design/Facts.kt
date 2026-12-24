package com.chefski.flank.design

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

// Small pieces of information: label and value lists, stat tiles and bars.

// MARK: Label and value

/** Label … value lines, one under the other, with air instead of dividers. */
@Composable
fun InfoList(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp), content = content)
}

/**
 * A grey label on the left and its value on the right. The value wraps when it is long, and
 * moves under the label when text is very large.
 */
@Composable
fun InfoRow(label: String, value: String, modifier: Modifier = Modifier) {
    InfoRow(label, modifier) { align ->
        Text(value, style = Type.callout.semibold.tabular, color = Flank.colors.ink, textAlign = align)
    }
}

@Composable
fun InfoRow(label: String, modifier: Modifier = Modifier, value: @Composable (TextAlign) -> Unit) {
    val merged = modifier.fillMaxWidth().semantics(mergeDescendants = true) {}
    if (Flank.isLargeText) {
        Column(merged, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = Type.callout, color = Flank.colors.inkSoft)
            value(TextAlign.Start)
        }
    } else {
        Row(merged, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Text(label, Modifier.alignByBaseline(), style = Type.callout, color = Flank.colors.inkSoft)
            Column(Modifier.weight(1f).alignByBaseline(), horizontalAlignment = Alignment.End) { value(TextAlign.End) }
        }
    }
}

// MARK: Stats

/** A big number over a small grey label. */
@Composable
fun StatTile(value: String, label: String, modifier: Modifier = Modifier) {
    StatTileFrame(modifier.semantics(mergeDescendants = true) {}) {
        // One line: a wrapped amount reads as two numbers ("$1,401,15" / "0").
        Text(
            value,
            style = Type.title2.bold.tabular,
            color = Flank.colors.ink,
            maxLines = 1,
            softWrap = false,
            autoSize = TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = Type.title2.fontSize),
        )
        Text(label, style = Type.footnote.medium, color = Flank.colors.inkSoft)
    }
}

/** Shared with [SkeletonTiles], so numbers land where their placeholders were. */
@Composable
internal fun StatTileFrame(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .background(Flank.controlFill, RoundedCornerShape(Radius.medium))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
        content = content,
    )
}

/**
 * Stat tiles in as many equal columns as fit. Unlike a grid, a short row stretches to the
 * full width, so five tiles make rows of three and two without a hole.
 */
@Composable
fun StatGrid(modifier: Modifier = Modifier, minimumWidth: Dp = 98.dp, content: @Composable () -> Unit) {
    val scaled = minimumWidth * LocalDensity.current.fontScale.coerceAtLeast(1f)
    Layout(content, modifier.fillMaxWidth()) { measurables, constraints ->
        val spacing = 10.dp.roundToPx()
        val width = constraints.maxWidth
        if (measurables.isEmpty()) return@Layout layout(width, 0) {}
        val columns = ((width + spacing) / (scaled.roundToPx() + spacing)).coerceAtLeast(1)
        val rowCount = (measurables.size + columns - 1) / columns
        val base = measurables.size / rowCount
        val extra = measurables.size % rowCount
        var next = 0
        val rows = List(rowCount) { row ->
            val items = List(base + if (row < extra) 1 else 0) { measurables[next++] }
            val itemWidth = (width - spacing * (items.size - 1)) / items.size
            val height = items.maxOf { it.minIntrinsicHeight(itemWidth) }
            items.map { it.measure(Constraints.fixed(itemWidth, height)) }
        }
        layout(width, rows.sumOf { it[0].height } + spacing * (rowCount - 1)) {
            var y = 0
            for (row in rows) {
                row.forEachIndexed { index, tile -> tile.placeRelative(index * (tile.width + spacing), y) }
                y += row[0].height + spacing
            }
        }
    }
}

// MARK: Bars

/** How much of something, 0 to 1. Springs to its value when it first appears. */
@Composable
fun ProgressBar(value: Double, modifier: Modifier = Modifier, tint: Color = Flank.colors.ink, height: Dp = 12.dp) {
    val goal = if (value.isFinite()) value.coerceIn(0.0, 1.0).toFloat() else 0f
    val track = Flank.colors.surfaceStrong
    val share = rememberArriving(goal, from = 0f)
    Row(
        modifier
            .fillMaxWidth()
            .height(height)
            .semantics { contentDescription = "${(goal * 100).roundToInt()}%" }
            .drawBehind {
                drawRoundRect(track, cornerRadius = CornerRadius(size.height / 2))
                // The spring overshoots a little; keep a full bar inside its track.
                drawSegment(tint, share.value.coerceIn(0f, 1f), fromStart = true, gap = 0f)
            },
    ) {}
}

/**
 * Two sides of one total, such as rounds won by each team. Starts even and springs to the
 * real split when it first appears. The numbers belong next to it, where everyone can read
 * them, so it says nothing to TalkBack.
 */
@Composable
fun SplitBar(
    left: Double,
    right: Double,
    leftTint: Color,
    rightTint: Color,
    modifier: Modifier = Modifier,
    height: Dp = 12.dp,
) {
    val first = if (left.isFinite()) left.coerceAtLeast(0.0) else 0.0
    val second = if (right.isFinite()) right.coerceAtLeast(0.0) else 0.0
    val total = first + second
    val share = rememberArriving(if (total > 0) (first / total).toFloat() else 0.5f, from = 0.5f)
    val empty = Flank.colors.surfaceStrong
    Row(
        modifier.fillMaxWidth().height(height).drawBehind {
            val part = share.value.coerceIn(0f, 1f)
            val gap = 4.dp.toPx()
            drawSegment(if (total > 0) leftTint else empty, part, fromStart = true, gap)
            drawSegment(if (total > 0) rightTint else empty, 1 - part, fromStart = false, gap)
        },
    ) {}
}

/** A value that springs to [goal]: from [from] the first time, then from wherever it is. */
@Composable
private fun rememberArriving(goal: Float, from: Float): Animatable<Float, *> {
    val reduceMotion = LocalReduceMotion.current
    val value = remember { Animatable(if (reduceMotion) goal else from) }
    LaunchedEffect(goal) {
        if (reduceMotion) value.snapTo(goal) else value.animateTo(goal, Motion.move())
    }
    return value
}

/**
 * A rounded piece of a bar growing from one end. It never gets shorter than it is tall, so a
 * small share is a dot instead of a sliver.
 */
private fun DrawScope.drawSegment(color: Color, share: Float, fromStart: Boolean, gap: Float) {
    if (share <= 0.0005f) return
    // A lone segment (0–13) fills the bar: there is nothing to leave a gap for.
    val isWhole = share > 0.9995f
    val length = if (isWhole && gap > 0) size.width else (size.width - gap) * share
    val longest = if (isWhole || gap == 0f) size.width else size.width - gap - size.height
    val width = length.coerceAtLeast(size.height).coerceAtMost(longest.coerceAtLeast(size.height))
    drawRoundRect(
        color,
        topLeft = Offset(if (fromStart) 0f else size.width - width, 0f),
        size = Size(width, size.height),
        cornerRadius = CornerRadius(size.height / 2),
    )
}
