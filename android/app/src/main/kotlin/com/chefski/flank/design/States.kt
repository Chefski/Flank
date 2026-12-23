package com.chefski.flank.design

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.EaseInOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.chefski.flank.R
import kotlin.math.PI
import kotlin.math.sin

// What a list shows when it isn't showing rows: loading, empty, failed, saved data and the
// end of the page.

// MARK: Empty and failed

/** Nothing to show: a drawing, one bold line, one grey line and at most one action. */
@Composable
fun EmptyState(
    illustration: Illustration,
    title: String,
    modifier: Modifier = Modifier,
    message: String? = null,
    actionTitle: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier.fillMaxWidth().padding(vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        IllustrationView(illustration)
        Column(
            Modifier.padding(top = 20.dp).widthIn(max = 300.dp).semantics(mergeDescendants = true) {},
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(title, style = Type.title3.bold, color = Flank.colors.ink, textAlign = TextAlign.Center)
            if (!message.isNullOrBlank()) {
                Text(message, style = Type.callout, color = Flank.colors.inkSoft, textAlign = TextAlign.Center)
            }
        }
        if (actionTitle != null && onAction != null) {
            SmallPillButton(actionTitle, Modifier.padding(top = 14.dp), onClick = onAction)
        }
    }
}

/** A list that couldn't load and has nothing saved to show instead. */
@Composable
fun FailureState(title: String, message: String, retryable: Boolean, modifier: Modifier = Modifier, onRetry: () -> Unit) {
    EmptyState(
        Illustration.Cloud,
        title,
        modifier,
        message = message,
        actionTitle = if (retryable) "Try again" else null,
        onAction = onRetry,
    )
}

// MARK: Notices

/** One quiet line about the content below it, such as part of a page being missing. */
@Composable
fun Notice(
    text: String,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int = R.drawable.ic_notice,
    detail: String? = null,
) {
    Row(
        modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FlankIcon(icon, size = 18.dp, color = Flank.colors.inkSoft)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text, style = Type.footnote.medium, color = Flank.colors.inkSoft)
            if (!detail.isNullOrBlank()) Text(detail, style = Type.footnote, color = Flank.colors.inkSoft)
        }
    }
}

/**
 * Shown above a list's saved copy after a refresh failed. It only says "Offline" when the
 * connection was the problem; otherwise it gives the reason, such as a server error, so a
 * broken data service isn't mistaken for no signal.
 *
 * @param what What was saved: "matches", "rankings".
 */
@Composable
fun SavedDataNotice(what: String, message: String, isOffline: Boolean, modifier: Modifier = Modifier) {
    Notice(
        if (isOffline) "Offline — showing saved $what" else "Couldn’t refresh — showing saved $what",
        modifier,
        icon = if (isOffline) R.drawable.ic_offline else R.drawable.ic_cloud_alert,
        detail = if (isOffline) null else message,
    )
}

// MARK: Skeletons

private val LocalIsInSkeletonGroup = compositionLocalOf { false }

/**
 * Makes the skeletons inside breathe together and read as a single "Loading" to TalkBack.
 * Skeletons outside a group do this on their own.
 */
@Composable
fun SkeletonGroup(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    if (LocalIsInSkeletonGroup.current) {
        Box(modifier) { content() }
        return
    }
    val breath = if (LocalReduceMotion.current) null else {
        // The stronger grey at part strength: `surface` itself would vanish at the low point
        // of each breath.
        rememberInfiniteTransition(label = "skeleton").animateFloat(
            0.8f, 0.4f, infiniteRepeatable(tween(1100, easing = EaseInOut), RepeatMode.Reverse), label = "breath",
        )
    }
    Box(
        modifier
            .clearAndSetSemantics { contentDescription = "Loading" }
            .graphicsLayer { alpha = breath?.value ?: 0.7f },
    ) {
        CompositionLocalProvider(LocalIsInSkeletonGroup provides true, content = content)
    }
}

/** A soft bar as tall as a line of [style]. */
@Composable
fun SkeletonLine(width: Dp, modifier: Modifier = Modifier, style: TextStyle = Type.body) {
    val height = with(LocalDensity.current) { style.lineHeight.toDp() }
    Box(modifier.widthIn(max = width).fillMaxWidth().height(height).padding(vertical = 3.dp).background(Flank.colors.surfaceStrong, CircleShape))
}

/** A [ListRow] that hasn't loaded, with exactly its geometry. */
@Composable
fun SkeletonRow(modifier: Modifier = Modifier, index: Int = 0, showsLeading: Boolean = true, showsTrailing: Boolean = true) {
    SkeletonGroup(modifier) {
        ListRowFrame(
            leading = if (showsLeading) {
                { Box(Modifier.size(ListRowMetrics.visual).background(Flank.colors.surfaceStrong, CircleShape)) }
            } else null,
            trailing = if (showsTrailing) {
                { SkeletonLine(40.dp, Modifier.width(40.dp)) }
            } else null,
        ) {
            SkeletonLine(TitleWidths[index % 4], style = ListRowMetrics.titleStyle)
            SkeletonLine(SubtitleWidths[index % 4], style = ListRowMetrics.subtitleStyle)
        }
    }
}

// Line lengths vary, so a list doesn't look like a stamp.
private val TitleWidths = listOf(148.dp, 112.dp, 168.dp, 126.dp)
private val SubtitleWidths = listOf(96.dp, 132.dp, 84.dp, 116.dp)

/** A list that hasn't loaded, fading out towards the bottom. */
@Composable
fun SkeletonRows(count: Int = 6, showsLeading: Boolean = true, showsTrailing: Boolean = true, modifier: Modifier = Modifier) {
    SkeletonGroup(modifier) {
        Column {
            repeat(count) { index ->
                SkeletonRow(Modifier.graphicsLayer { alpha = 1 - 0.75f * index / count }, index, showsLeading, showsTrailing)
            }
        }
    }
}

/** A card that hasn't loaded, such as the match card. */
@Composable
fun SkeletonCard(height: Dp, modifier: Modifier = Modifier, radius: Dp = Radius.large) {
    SkeletonGroup(modifier) {
        Box(Modifier.fillMaxWidth().height(height).background(Flank.colors.surfaceStrong, RoundedCornerShape(radius)))
    }
}

/** A [StatGrid] that hasn't loaded. */
@Composable
fun SkeletonTiles(count: Int = 3, modifier: Modifier = Modifier) {
    SkeletonGroup(modifier) {
        CompositionLocalProvider(LocalControlFill provides Flank.colors.surfaceStrong) {
            StatGrid {
                repeat(count) {
                    StatTileFrame {
                        Text("", style = Type.title2.bold)
                        Text("", style = Type.footnote.medium)
                    }
                }
            }
        }
    }
}

// MARK: Paging

/**
 * The bottom of a paged list: bouncing dots while a page loads, a retry after a failure, or a
 * button for the next page. Shows nothing once the list has ended.
 *
 * @param loadsAutomatically Turn off while the list is filtered: a page can add no visible
 *   rows, so the footer would stay on screen and load page after page.
 * @param onLoad Called with true when scrolling asked for the page, false for a tap.
 */
@Composable
fun PagingFooter(
    isLoading: Boolean,
    error: String?,
    canLoadMore: Boolean,
    title: String,
    modifier: Modifier = Modifier,
    loadsAutomatically: Boolean = true,
    onLoad: (automatic: Boolean) -> Unit,
) {
    when {
        isLoading -> Box(
            modifier.fillMaxWidth().padding(vertical = 12.dp).defaultMinSize(minHeight = 48.dp).clearAndSetSemantics {
                contentDescription = "Loading more"
            },
            contentAlignment = Alignment.Center,
        ) { BouncingDots() }
        error != null -> Column(
            modifier.fillMaxWidth().padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(error, style = Type.footnote, color = Flank.colors.inkSoft, textAlign = TextAlign.Center)
            SmallPillButton("Try again") { onLoad(false) }
        }
        canLoadMore -> {
            LaunchedEffect(loadsAutomatically) { if (loadsAutomatically) onLoad(true) }
            Box(modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                SmallPillButton(title) { onLoad(false) }
            }
        }
    }
}

/** Three dots hopping one after another. Without animations they rest. */
@Composable
fun BouncingDots(modifier: Modifier = Modifier, color: Color = Flank.colors.inkFaint, size: Dp = 9.dp) {
    val time = if (LocalReduceMotion.current) null else {
        rememberInfiniteTransition(label = "dots").animateFloat(
            0f, 1f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "time",
        )
    }
    Spacer(
        modifier.size(size * 4.4f, size * 2.4f).drawBehind {
            val diameter = size.toPx()
            repeat(3) { index ->
                val lift = time?.let { hop(it.value - index * 0.127f) } ?: 0f
                drawCircle(
                    color,
                    diameter / 2,
                    Offset(diameter * (0.5f + index * 1.7f), this.size.height / 2 + diameter * (0.35f - 0.9f * lift)),
                )
            }
        },
    )
}

/** 0 on the ground, 1 at the top: one soft hop, then a rest before the next. */
private fun hop(time: Float): Float {
    val progress = ((time % 1f) + 1f) % 1f
    if (progress >= 0.6f) return 0f
    val wave = sin(progress / 0.6f * PI.toFloat())
    return wave * wave
}
