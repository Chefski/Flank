package com.chefski.flank.rankings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.chefski.flank.R
import com.chefski.flank.data.model.Rankings
import com.chefski.flank.data.model.RankingsRegion
import com.chefski.flank.data.store.ListLoadState
import com.chefski.flank.data.store.RankingsState
import com.chefski.flank.design.CircleIconButton
import com.chefski.flank.design.EmptyState
import com.chefski.flank.design.FailureState
import com.chefski.flank.design.Flank
import com.chefski.flank.design.Illustration
import com.chefski.flank.design.ListRow
import com.chefski.flank.design.ListRowMetrics
import com.chefski.flank.design.LocalReduceMotion
import com.chefski.flank.design.LogoMark
import com.chefski.flank.design.Motion
import com.chefski.flank.design.OpenMark
import com.chefski.flank.design.OptionRow
import com.chefski.flank.design.Press
import com.chefski.flank.design.SavedDataNotice
import com.chefski.flank.design.SearchField
import com.chefski.flank.design.SelectButton
import com.chefski.flank.design.SkeletonRows
import com.chefski.flank.design.SwitchCourse
import com.chefski.flank.design.Tray
import com.chefski.flank.design.Type
import com.chefski.flank.design.appearIn
import com.chefski.flank.design.gutter
import com.chefski.flank.design.pressable
import com.chefski.flank.design.semibold
import com.chefski.flank.design.slidesIn
import com.chefski.flank.design.tabular
import com.chefski.flank.nav.LocalOpen
import com.chefski.flank.nav.LocalPageBeside
import com.chefski.flank.nav.Page
import kotlin.math.roundToInt

// MARK: Filters

/** Keeps what is typed in the search field, but not a field nothing was typed in. */
internal val TeamSearchSaver = Saver<String?, String>(save = { it.orEmpty() }, restore = { it.ifBlank { null } })

/**
 * The region on the left, a magnifier on the right. The magnifier stretches into a search field
 * over both.
 *
 * @param search What is typed in the field, or null while it is away.
 */
@Composable
internal fun TeamFilters(
    region: String,
    onRegion: (String) -> Unit,
    search: String?,
    onSearch: (String?) -> Unit,
    course: SwitchCourse,
) {
    var isChoosing by remember { mutableStateOf(false) }
    Box(Modifier.slidesIn(course).gutter().fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.CenterEnd) {
        AnimatedVisibility(search == null, enter = fadeIn(Motion.settle(100)), exit = fadeOut(Motion.leave())) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                SelectButton(RankingsRegion.named(region).name, "Region") { isChoosing = true }
                CircleIconButton(R.drawable.ic_search, "Search teams") { onSearch("") }
            }
        }
        AnimatedVisibility(search != null, enter = fadeIn(Motion.settle(80)), exit = fadeOut(Motion.leave())) {
            var isFocused by remember { mutableStateOf(false) }
            // With nothing typed there is nothing to keep the field for once the cursor has left it.
            fun keep(text: String) = onSearch(text.takeIf { isFocused || it.isNotBlank() })
            SearchField(
                search.orEmpty(),
                ::keep,
                "Search teams",
                Modifier.stretchesIn(this),
                // Not on the way back from a team opened from the search.
                opensFocused = search.isNullOrEmpty(),
                onFocusChange = {
                    isFocused = it
                    keep(search.orEmpty())
                },
                onCancel = { onSearch(null) },
            )
        }
    }
    Tray(isChoosing, "Region", { isChoosing = false }) {
        for (option in RankingsRegion.all) {
            OptionRow(option.name, option.id == region, leading = { Image(painterResource(option.picture), null, Modifier.size(28.dp)) }) {
                onRegion(option.id)
                isChoosing = false
            }
        }
    }
}

/**
 * Stretches out of the round button at the end. It is laid out narrower, never clipped, so its
 * ends stay round and its words whole.
 */
@Composable
private fun Modifier.stretchesIn(scope: AnimatedVisibilityScope): Modifier {
    if (LocalReduceMotion.current) return this
    val share = scope.transition.animateFloat({ Motion.move() }, label = "width") { if (it == EnterExitState.Visible) 1f else 0.72f }
    return layout { measurable, constraints ->
        val width = (constraints.maxWidth * share.value).roundToInt().coerceAtMost(constraints.maxWidth)
        val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
        layout(constraints.maxWidth, placeable.height) { placeable.placeRelative(constraints.maxWidth - width, 0) }
    }
}

private val RankingsRegion.picture: Int
    get() = when (circuit) {
        "NA" -> R.drawable.region_na
        "EU" -> R.drawable.region_eu
        "AP" -> R.drawable.region_ap
        "CN" -> R.drawable.region_cn
        "GC" -> R.drawable.region_gc
        "LA" -> R.drawable.region_la
        "MN" -> R.drawable.region_mn
        else -> R.drawable.region_amer
    }

// MARK: Board

/** The best three of a region on a podium, then everyone else. A search shows plain rows instead. */
internal fun LazyListScope.teamsBoard(
    state: RankingsState,
    query: String,
    hasPodium: Boolean,
    seenPodium: List<String>,
    onSeenPodium: (List<String>) -> Unit,
    course: SwitchCourse,
    onRetry: () -> Unit,
) {
    // The list can't hold two rows with the same key, whatever the API sends.
    val teams = state.rankings.distinctBy(Rankings::rowId)
    val loadState = state.loadState
    if (loadState is ListLoadState.ShowingSaved) {
        item(key = "teams saved") {
            SavedDataNotice(
                "rankings", loadState.message, loadState.isOffline, Modifier.slidesIn(course).gutter().padding(vertical = 8.dp),
            )
        }
    }
    if (teams.isEmpty() && !loadState.isFirstLoad) {
        item(key = "no teams") {
            val modifier = Modifier.slidesIn(course).gutter()
            if (loadState is ListLoadState.Failed) {
                FailureState("Rankings unavailable", loadState.message, loadState.retryable, modifier, onRetry)
            } else {
                EmptyState(
                    Illustration.Trophy, "No rankings for this region", modifier, message = "VLR.GG didn’t return any ranked teams.",
                )
            }
        }
        return
    }
    if (teams.isNotEmpty() && query.isNotEmpty()) {
        val found = teams.filter { it.mentions(query) }
        if (found.isEmpty()) {
            item(key = "no team found") {
                EmptyState(
                    Illustration.Magnifier, "No team called “$query” here", Modifier.slidesIn(course).gutter(),
                    message = "Try another region.",
                )
            }
        }
        teamRows(found, "search", course)
        return
    }
    if (hasPodium) {
        item(key = "podium") {
            RankingsPodium(
                teams.take(3).takeIf { it.isNotEmpty() }, seenPodium, onSeenPodium,
                Modifier.slidesIn(course).gutter().padding(top = 20.dp, bottom = 12.dp),
            )
        }
    }
    if (teams.isEmpty()) {
        item(key = "teams loading") { SkeletonRows(6, modifier = Modifier.slidesIn(course).gutter()) }
    } else {
        teamRows(if (hasPodium) teams.drop(3) else teams, state.region.orEmpty(), course)
    }
}

/** @param list Tells one region's rows from another's, so that each makes an entrance of its own. */
private fun LazyListScope.teamRows(teams: List<Rankings>, list: String, course: SwitchCourse) {
    teams.forEachIndexed { index, team ->
        item(key = "team ${team.rowId}", contentType = "team") {
            RankedTeamRow(team, Modifier.slidesIn(course).gutter().appearIn(index, list))
        }
    }
}

/** A ranked team: place, logo, name and record. Opens the team. */
@Composable
private fun RankedTeamRow(team: Rankings, modifier: Modifier) {
    val open = LocalOpen.current
    val page = team.page(Flank.colors.isDark)
    // Room for the three digits long lists get to.
    val rankWidth = 32.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
    Box(modifier) {
        OpenMark(LocalPageBeside.current?.id == page.id) {
            ListRow(
                team.team,
                Modifier.pressable(Press.Row, label = "Open the team") { open(page) }.clearAndSetSemantics {
                    contentDescription = team.accessibilitySummary
                },
                leading = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            team.rank,
                            Modifier.width(rankWidth),
                            style = Type.body.semibold.tabular,
                            color = Flank.colors.inkSoft,
                            maxLines = 1,
                            softWrap = false,
                        )
                        LogoMark(team.image.preferred(Flank.colors.isDark), team.team, ListRowMetrics.visual)
                    }
                },
                trailing = { Text(team.record, color = Flank.colors.inkSoft) },
            )
        }
    }
}

/** Where a ranked team leads. One the rankings sent without an id has it looked up on its page. */
internal fun Rankings.page(isDark: Boolean): Page {
    val logo = image.preferred(isDark)
    return teamId?.let { Page.Team(it, team, logo) } ?: Page.RankedTeam(team, logo, country, rank)
}
