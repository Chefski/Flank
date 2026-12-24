package com.chefski.flank.design

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.sp

// Rows and section titles. Nothing here adds the page gutter: rows and headings of a screen
// take it with `Modifier.gutter()`.

/** What a page has left over at each side when it is wider than text should be. Set by the scaffolds. */
val LocalReadingMargin = compositionLocalOf { 0.dp }

/** How far the page's content stays from its sides, for rows that scroll sideways and bring their own margins. */
val pageGutter: Dp
    @Composable @ReadOnlyComposable get() = Space.gutter + LocalReadingMargin.current

/** The page's side margins. */
fun Modifier.gutter(): Modifier = this then GutterElement

private data object GutterElement : ModifierNodeElement<GutterNode>() {
    override fun create() = GutterNode()
    override fun update(node: GutterNode) = Unit
}

private class GutterNode : Modifier.Node(), LayoutModifierNode, CompositionLocalConsumerModifierNode {
    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val margin = (Space.gutter + currentValueOf(LocalReadingMargin)).roundToPx()
        val placeable = measurable.measure(constraints.offset(horizontal = -margin * 2))
        return layout(constraints.constrainWidth(placeable.width + margin * 2), placeable.height) { placeable.placeRelative(margin, 0) }
    }
}

// MARK: Row

object ListRowMetrics {
    val visual = 44.dp
    val gap = 14.dp
    val titleStyle = Type.body.bold
    val subtitleStyle = Type.subheadline
}

/**
 * The basic row: a 44dp visual, a bold title with one grey line, and one value. Purely
 * visual, so give it `Modifier.pressable(Press.Row) { … }` where it leads somewhere.
 */
@Composable
fun ListRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    ListRowFrame(modifier.semantics(mergeDescendants = true) {}, leading, trailing) {
        val isLarge = Flank.isLargeText
        Text(
            title,
            style = ListRowMetrics.titleStyle,
            color = Flank.colors.ink,
            // A single long word can only wrap by breaking apart, so it shrinks instead.
            maxLines = if (isLarge) Int.MAX_VALUE else if (' ' in title) 2 else 1,
            overflow = TextOverflow.Ellipsis,
            autoSize = if (isLarge || ' ' in title) null else TextAutoSize.StepBased(13.5.sp, Type.body.fontSize),
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                subtitle,
                style = ListRowMetrics.subtitleStyle,
                color = Flank.colors.inkSoft,
                maxLines = if (isLarge) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** The row's geometry, shared with [SkeletonRow] so loaded content lands where its placeholder was. */
@Composable
fun ListRowFrame(
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    text: @Composable ColumnScope.() -> Unit,
) {
    val isLarge = Flank.isLargeText
    Row(
        modifier.fillMaxWidth().padding(vertical = Space.row).defaultMinSize(minHeight = ListRowMetrics.visual),
        horizontalArrangement = Arrangement.spacedBy(ListRowMetrics.gap),
        verticalAlignment = if (isLarge) Alignment.Top else Alignment.CenterVertically,
    ) {
        leading?.invoke()
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            text()
            if (isLarge && trailing != null) RowValue(trailing)
        }
        if (!isLarge && trailing != null) RowValue(trailing)
    }
}

@Composable
private fun RowValue(content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalTextStyle provides Type.body.semibold.tabular,
        LocalContentColor provides Flank.colors.ink,
        content = content,
    )
}

// MARK: Section title

/** Heading of a section, with room for one quiet value or action on the right. */
@Composable
fun SectionTitle(title: String, modifier: Modifier = Modifier, value: String? = null) {
    SectionTitle(title, modifier) {
        if (value != null) Text(value, style = Type.subheadline.medium.tabular, color = Flank.colors.inkSoft)
    }
}

@Composable
fun SectionTitle(title: String, modifier: Modifier = Modifier, trailing: @Composable () -> Unit) {
    FlowRow(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.semantics { heading() }, style = Type.title3.bold, color = Flank.colors.ink)
        trailing()
    }
}

// MARK: Grouping

/**
 * A plain grouped container, for the few places that need one. Quiet fills inside step up a
 * shade, so thumbnails, tiles and pills don't disappear into it.
 */
@Composable
fun SurfaceCard(modifier: Modifier = Modifier, padding: Dp = 18.dp, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .background(Flank.colors.surface, RoundedCornerShape(Radius.medium))
            .padding(padding),
    ) {
        CompositionLocalProvider(LocalControlFill provides Flank.colors.surfaceStrong) { content() }
    }
}

// MARK: First appearance

/** Remembers which lists of a screen have made their entrance. The scaffolds provide one. */
class EntranceLog {
    private val firstRows = mutableMapOf<String, Long>()

    /** Rows laid out this soon after a list's first row belong to the same load. */
    internal fun isOver(list: String): Boolean {
        val first = firstRows[list] ?: return false
        return System.nanoTime() - first > 300_000_000
    }

    internal fun begin(list: String) {
        firstRows.getOrPut(list) { System.nanoTime() }
    }
}

val LocalEntranceLog = compositionLocalOf<EntranceLog?> { null }

/**
 * Eases the first rows of a list up into place, one after another, when the list first
 * loads. Rows that scroll in or arrive with a refresh are simply there.
 *
 * @param list Tells lists on one screen apart, so that each gets its own entrance.
 */
fun Modifier.appearIn(index: Int, list: String = ""): Modifier = composed {
    val reduceMotion = LocalReduceMotion.current
    val log = LocalEntranceLog.current
    val arrival = remember {
        // As many rows as fit on the tallest phone, so none is there before the ones above it.
        val waits = index in 0 until 12 && !reduceMotion && log != null && !log.isOver(list)
        Animatable(if (waits) 0f else 1f)
    }
    LaunchedEffect(Unit) {
        log?.begin(list)
        if (arrival.value < 1f) arrival.animateTo(1f, Motion.settle(index * 45))
    }
    graphicsLayer {
        alpha = arrival.value
        translationY = (1 - arrival.value) * 12.dp.toPx()
    }
}
