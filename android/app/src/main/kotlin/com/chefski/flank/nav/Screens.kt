package com.chefski.flank.nav

import androidx.compose.runtime.Composable
import com.chefski.flank.design.FlankTab
import com.chefski.flank.events.EventScreen
import com.chefski.flank.events.EventsScreen
import com.chefski.flank.match.MatchScreen
import com.chefski.flank.matches.MatchesScreen
import com.chefski.flank.news.ArticleScreen
import com.chefski.flank.news.NewsScreen
import com.chefski.flank.profile.PlayerScreen
import com.chefski.flank.profile.RankedTeamScreen
import com.chefski.flank.profile.TeamScreen
import com.chefski.flank.rankings.RankingsScreen
import com.chefski.flank.replay.ReplayScreen
import com.chefski.flank.search.SearchScreen
import com.chefski.flank.settings.SettingsScreen

/** What a tab shows first. */
@Composable
fun TabList(tab: FlankTab) = when (tab) {
    FlankTab.Matches -> MatchesScreen()
    FlankTab.Events -> EventsScreen()
    FlankTab.Rankings -> RankingsScreen()
    FlankTab.News -> NewsScreen()
    FlankTab.Search -> SearchScreen()
}

@Composable
fun OpenedPageContent(page: Page) = when (page) {
    is Page.Match -> MatchScreen(page.matchId)
    is Page.Replay -> ReplayScreen(page.matchId, page.gameId, page.round)
    is Page.Event -> EventScreen(page)
    is Page.Team -> TeamScreen(page)
    is Page.RankedTeam -> RankedTeamScreen(page)
    is Page.Player -> PlayerScreen(page)
    is Page.Article -> ArticleScreen(page)
    Page.Settings -> SettingsScreen()
}
