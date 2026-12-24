package com.chefski.flank.search

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.animateBounds
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chefski.flank.R
import com.chefski.flank.data.facts.EventNameFormatter
import com.chefski.flank.data.facts.eventDates
import com.chefski.flank.data.model.FavoriteTeam
import com.chefski.flank.data.model.Rankings
import com.chefski.flank.data.model.RankingsRegion
import com.chefski.flank.data.model.SearchSuggestedEvent
import com.chefski.flank.data.store.SearchState
import com.chefski.flank.design.EmptyState
import com.chefski.flank.design.EventMark
import com.chefski.flank.design.Flank
import com.chefski.flank.design.FlankIcon
import com.chefski.flank.design.Illustration
import com.chefski.flank.design.ListRow
import com.chefski.flank.design.ListRowMetrics
import com.chefski.flank.design.LiveDot
import com.chefski.flank.design.LocalReduceMotion
import com.chefski.flank.design.LogoMark
import com.chefski.flank.design.Motion
import com.chefski.flank.design.OpenMark
import com.chefski.flank.design.Press
import com.chefski.flank.design.SectionTitle
import com.chefski.flank.design.Space
import com.chefski.flank.design.Type
import com.chefski.flank.design.gutter
import com.chefski.flank.design.pageGutter
import com.chefski.flank.design.pressable
import com.chefski.flank.design.semibold
import com.chefski.flank.nav.LocalOpen
import com.chefski.flank.nav.LocalPageBeside
import com.chefski.flank.nav.Page
import com.chefski.flank.rankings.page

/**
 * What there is before anything is typed: recent searches, then favourite teams, events happening
 * now and the best-ranked teams, all from what is already on the device.
 *
 * @param isComplete Whether the device has been looked through. Until then nothing says there is
 *   nothing, or that would flash by before the first suggestions.
 */
internal fun LazyListScope.searchSuggestions(
    state: SearchState,
    isComplete: Boolean,
    favorites: List<FavoriteTeam>,
    onSearch: (String) -> Unit,
    onForget: (String) -> Unit,
    onForgetAll: () -> Unit,
) {
    val events = state.suggestedEvents
    val teams = state.topTeams.distinctBy(Rankings::rowId)
    val recents = state.recentSearches
    if (recents.isEmpty() && favorites.isEmpty() && events.isEmpty() && teams.isEmpty()) {
        if (isComplete) {
            item(key = "no suggestions") {
                EmptyState(
                    Illustration.Magnifier, "Search VLR.GG", Modifier.makingWay(this).gutter(),
                    message = "Find teams, players, events and matches.",
                )
            }
        }
        return
    }
    if (recents.isNotEmpty()) {
        item(key = "recent") {
            RecentSearches(recents, onSearch, onForget, onForgetAll, Modifier.makingWay(this).gutter().padding(top = FirstGap))
        }
    }
    if (favorites.isNotEmpty()) {
        val gap = if (recents.isEmpty()) FirstGap else Space.section
        item(key = "your teams") { YourTeams(favorites, Modifier.makingWay(this).padding(top = gap)) }
    }
    if (events.isNotEmpty()) {
        val gap = if (recents.isEmpty() && favorites.isEmpty()) FirstGap else Space.section
        item(key = "happening now") { SectionTitle("Happening now", Modifier.makingWay(this).gutter().padding(top = gap)) }
        items(events, key = { "event ${it.id}" }, contentType = { "event" }) {
            SuggestedEventRow(it, Modifier.makingWay(this).gutter().padding(top = 4.dp))
        }
    }
    if (teams.isNotEmpty()) {
        val gap = if (recents.isEmpty() && favorites.isEmpty() && events.isEmpty()) FirstGap else Space.section
        item(key = "top teams") {
            SectionTitle(
                "Top teams", Modifier.makingWay(this).gutter().padding(top = gap), value = RankingsRegion.named(state.topTeamsRegion).name,
            )
        }
        items(teams, key = { "team ${it.rowId}" }, contentType = { "team" }) {
            TopTeamRow(it, Modifier.makingWay(this).gutter().padding(top = 4.dp))
        }
    }
}

// MARK: Recent searches

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun RecentSearches(
    searches: List<String>,
    onSearch: (String) -> Unit,
    onForget: (String) -> Unit,
    onForgetAll: () -> Unit,
    modifier: Modifier,
) {
    val reduceMotion = LocalReduceMotion.current
    Column(modifier, Arrangement.spacedBy(6.dp)) {
        SectionTitle("Recent") {
            // A finger gets 48dp of it all the same, without the heading growing to match.
            Text(
                "Clear",
                Modifier.pressable(Press.Pill, onClick = onForgetAll).semantics { contentDescription = "Clear recent searches" },
                style = Type.body.semibold,
                color = Flank.colors.inkSoft,
            )
        }
        LookaheadScope {
            FlowRow(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (search in searches) {
                    key(search) {
                        RecentSearchChip(
                            search, { onSearch(search) }, { onForget(search) },
                            // The ones after a forgotten search move up into its place.
                            if (reduceMotion) {
                                Modifier
                            } else {
                                Modifier.animateBounds(this@LookaheadScope, boundsTransform = { _, _ -> Motion.move() })
                            },
                        )
                    }
                }
            }
        }
    }
}

/** A past search. The word searches again, the cross forgets it. */
@Composable
private fun RecentSearchChip(text: String, onSearch: () -> Unit, onForget: () -> Unit, modifier: Modifier) {
    val fill = Flank.controlFill
    Box(modifier) {
        // Drawn at 36dp, pressed at 48. The cross's target reaches into the gap to the next chip.
        Box(Modifier.matchParentSize().padding(end = 8.dp, top = 6.dp, bottom = 6.dp).background(fill, CircleShape))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .weight(1f, fill = false)
                    .pressable(onClick = onSearch)
                    .semantics { contentDescription = "Search for $text" }
                    .defaultMinSize(minHeight = 48.dp)
                    .padding(start = 16.dp, top = 14.dp, bottom = 14.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text,
                    Modifier.clearAndSetSemantics {},
                    style = Type.subheadline.semibold,
                    color = Flank.colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(
                Modifier.size(48.dp).pressable(onClick = onForget).semantics { contentDescription = "Remove $text" }.padding(end = 10.dp),
                contentAlignment = Alignment.Center,
            ) { FlankIcon(R.drawable.ic_close, size = 14.dp, color = Flank.colors.inkSoft) }
        }
    }
}

// MARK: Teams

private val TokenSize = 60.dp

/** Favourite teams in a row that scrolls sideways. */
@Composable
private fun YourTeams(teams: List<FavoriteTeam>, modifier: Modifier) {
    val width = 76.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
    Column(modifier, Arrangement.spacedBy(14.dp)) {
        SectionTitle("Your teams", Modifier.gutter())
        LazyRow(
            // The marks, not their wider names, line up with the page.
            contentPadding = PaddingValues(horizontal = (pageGutter - (width - TokenSize) / 2).coerceAtLeast(8.dp)),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(teams, key = FavoriteTeam::id) { TeamToken(it, Modifier.width(width)) }
        }
    }
}

/** A team as a round mark with its name underneath. */
@Composable
private fun TeamToken(team: FavoriteTeam, modifier: Modifier) {
    val open = LocalOpen.current
    Column(
        modifier.pressable(label = "Open the team") { open(Page.Team(team.id, team.name, team.logo)) },
        Arrangement.spacedBy(8.dp),
        Alignment.CenterHorizontally,
    ) {
        LogoMark(team.logo, team.name, TokenSize)
        val style = Type.footnote.semibold
        Text(
            team.name,
            style = style,
            color = Flank.colors.ink,
            textAlign = TextAlign.Center,
            // One long word shrinks to fit; on two lines it would break in the middle.
            maxLines = if (' ' in team.name) 2 else 1,
            overflow = TextOverflow.Ellipsis,
            autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = style.fontSize, stepSize = 0.5.sp),
        )
    }
}

@Composable
private fun TopTeamRow(team: Rankings, modifier: Modifier) {
    val open = LocalOpen.current
    val page = team.page(Flank.colors.isDark)
    Box(modifier) {
        OpenMark(LocalPageBeside.current?.id == page.id) {
            ListRow(
                team.team,
                Modifier.pressable(Press.Row, label = "Open the team") { open(page) }.clearAndSetSemantics {
                    contentDescription = team.accessibilitySummary
                },
                subtitle = team.country,
                leading = { LogoMark(team.image.preferred(Flank.colors.isDark), team.team, ListRowMetrics.visual) },
                trailing = { Text(team.record) },
            )
        }
    }
}

// MARK: Events

@Composable
private fun SuggestedEventRow(event: SearchSuggestedEvent, modifier: Modifier) {
    val open = LocalOpen.current
    val logo = event.image.preferred(Flank.colors.isDark)
    val page = Page.Event(event.id, event.name, logo)
    Box(modifier) {
        OpenMark(LocalPageBeside.current?.id == page.id) {
            ListRow(
                EventNameFormatter.cardName(event.name),
                Modifier.pressable(Press.Row, label = "Open the event") { open(page) },
                subtitle = eventDates(event.detail),
                leading = { EventMark(logo) },
                trailing = if (event.isLive) {
                    { LiveLabel() }
                } else {
                    null
                },
            )
        }
    }
}

/** The one thing worth calling out about an event in a list: a match is on right now. */
@Composable
private fun LiveLabel() {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        LiveDot()
        Text("Live")
    }
}
