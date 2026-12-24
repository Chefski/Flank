package com.chefski.flank.match

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.chefski.flank.LocalGraph
import com.chefski.flank.data.facts.TeamLogoDirectory
import com.chefski.flank.data.model.V3Image
import com.chefski.flank.data.model.V3TeamRef
import com.chefski.flank.data.store.TeamLogoLookup
import com.chefski.flank.design.Flank
import com.chefski.flank.design.LogoMark

/** Logos a screen already has, such as an event's team list, for match rows that came without one. */
val LocalTeamLogos = compositionLocalOf { TeamLogoDirectory() }

/** A side of a match: which team, and where to look for its logo when the list left it out. */
data class MatchSide(val team: V3TeamRef?, val matchId: Int?, val position: Int)

/**
 * The logo of a side. One the list left out comes from [LocalTeamLogos], or from the match page
 * once this is on screen.
 */
@Composable
fun rememberSideLogo(side: MatchSide, isDark: Boolean): String? {
    val directory = LocalTeamLogos.current
    val known = side.team?.image?.preferred(isDark) ?: directory.image(side.team)?.preferred(isDark)
    var found by remember(side) { mutableStateOf<V3Image?>(null) }
    val details = LocalGraph.current.matchDetails
    LaunchedEffect(side, known == null) {
        if (known == null) found = TeamLogoLookup(side.team, side.matchId, side.position).fetch(details)
    }
    return known ?: found?.preferred(isDark)
}

@Composable
fun TeamMark(side: MatchSide, size: Dp, modifier: Modifier = Modifier, isOnColor: Boolean = false) {
    val logo = rememberSideLogo(side, isDark = Flank.colors.isDark && !isOnColor)
    LogoMark(logo, side.team?.name, size, modifier, isOnColor)
}

/** A team outside a match, with whatever logo it came with. */
@Composable
fun TeamMark(team: V3TeamRef?, size: Dp, modifier: Modifier = Modifier) {
    LogoMark(team?.image?.preferred(Flank.colors.isDark), team?.name, size, modifier)
}

/** Both sides of a match as overlapping marks. */
@Composable
fun TeamPair(first: V3TeamRef?, second: V3TeamRef?, matchId: Int?, modifier: Modifier = Modifier, size: Dp = 56.dp) {
    val mark = size * 0.66f
    Overlap(
        size, mark, modifier,
        first = { TeamMark(MatchSide(first, matchId, 0), mark) },
        second = { TeamMark(MatchSide(second, matchId, 1), mark) },
    )
}

/**
 * Two round pictures, the second over the first. The first really has a bite taken out, not a
 * ring painted over it, so the pair also works on a pressed or marked row.
 */
@Composable
fun Overlap(
    size: Dp,
    mark: Dp,
    modifier: Modifier = Modifier,
    gap: Dp = 2.5.dp,
    first: @Composable () -> Unit,
    second: @Composable () -> Unit,
) {
    Box(modifier.size(size)) {
        Box(
            Modifier
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    val centre = (size - mark / 2).toPx()
                    drawCircle(Color.Black, (mark / 2 + gap).toPx(), Offset(centre, centre), blendMode = BlendMode.DstOut)
                },
        ) { first() }
        Box(Modifier.align(Alignment.BottomEnd)) { second() }
    }
}
