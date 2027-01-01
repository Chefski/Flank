package com.chefski.flank.profile

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import com.chefski.flank.OpenFold
import com.chefski.flank.Phone
import com.chefski.flank.ScreenRule
import com.chefski.flank.capture
import com.chefski.flank.data.facts.PageReveal
import com.chefski.flank.data.model.TeamProfileSection
import com.chefski.flank.data.model.V2TeamProfile
import com.chefski.flank.data.model.V3MatchStatus
import com.chefski.flank.data.prefs.SpoilerState
import com.chefski.flank.data.store.ProfileState
import com.chefski.flank.data.store.RefreshFailure
import com.chefski.flank.data.store.TeamMapStatsRange
import com.chefski.flank.data.store.TeamScheduleState
import com.chefski.flank.data.store.TeamSectionKey
import com.chefski.flank.data.store.TeamSectionState
import com.chefski.flank.data.store.TeamSectionsState
import com.chefski.flank.design.LocalLogos
import com.chefski.flank.design.LocalPane
import com.chefski.flank.design.LogoLibrary
import com.chefski.flank.design.Pane
import com.chefski.flank.nav.LocalOpen
import com.chefski.flank.nav.Page
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A phone tall enough to show a whole page at once. */
private const val TallPhone = "w412dp-h1900dp-420dpi"

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = Phone)
class TeamScreenTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()

    private val opened = mutableListOf<Page>()

    /** The list the page is, as opposed to the rows in it that scroll sideways. */
    private val ScreenRule.page get() = onNode(hasScrollToNodeAction())

    @Composable
    private fun Team(
        section: TeamProfileSection = TeamProfileSection.Overview,
        state: ProfileState<V2TeamProfile> = ProfileAnswers.team,
        sections: TeamSectionsState = ProfileAnswers.sections,
        schedule: TeamScheduleState = ProfileAnswers.schedule,
        spoilers: SpoilerState = SpoilerState(),
        reveals: ProfileReveals = remember { ProfileReveals() },
    ) {
        var shown by rememberSaveable { mutableStateOf(section) }
        CompositionLocalProvider(LocalOpen provides { opened += it }) {
            TeamProfile(
                Page.Team(1184, "FUT Esports"), state, sections, schedule, spoilers, reveals, shown,
                onSection = { shown = it }, onRange = {}, onRefresh = {}, onRetry = {}, onHydrate = {},
            )
        }
    }

    // MARK: Overview

    @Test
    @Config(qualifiers = TallPhone)
    fun `the overview has players, matches, events and facts`() = screen.capture("team-overview") { Team() }

    @Test
    fun `the overview in light`() = screen.capture("team-overview-light", isDark = false) { Team() }

    @Test
    @Config(qualifiers = TallPhone)
    fun `the overview in large text`() = screen.capture("team-overview-large", fontScale = 2f) { Team() }

    @Test
    fun `a team that is loading`() = screen.capture("team-loading") { Team(state = ProfileState.Loading) }

    @Test
    fun `a team that could not load`() = screen.capture("team-failed", isDark = false) {
        Team(state = ProfileState.Failed("You’re offline. Check your connection and try again.", retryable = true))
    }

    @Test
    fun `a team without its details still has its matches`() = screen.capture("team-half-loaded") {
        Team(state = ProfileAnswers.team.copy(profile = null, profileIssue = "The request timed out. Try again in a moment."))
    }

    @Test
    @Config(qualifiers = TallPhone)
    fun `spoiler-free mode hides matches and events, each until asked for`() {
        val reveals = ProfileReveals()
        screen.capture("team-spoilers") { Team(spoilers = SpoilerState(isOn = true), reveals = reveals) }
        screen.onAllNodesWithText("Won 2–0").assertCountEquals(0)
        screen.onAllNodesWithText("$10,452").assertCountEquals(0)
        screen.onAllNodesWithText("Show results").assertCountEquals(2)[0]
            // Well above the words, where a finger may land.
            .assertHeightIsAtLeast(48.dp).performTouchInput { click(topCenter + Offset(0f, 2f)) }
        screen.onAllNodesWithText("Show results").assertCountEquals(1)
        assertEquals(PageReveal(), reveals.events)
    }

    @Test
    fun `closing the list of matches keeps its button in view`() = screen.capture(
        "team-matches-closed",
        interact = {
            page.performScrollToNode(hasText("Show all 15"))
            onNodeWithText("Show all 15").performClick()
            waitForIdle()
            page.performScrollToNode(hasText("Show fewer"))
            onNodeWithText("Show fewer").performClick()
            waitForIdle()
            onNodeWithText("Show all 15").assertIsDisplayed()
        },
    ) { Team() }

    // MARK: Sections

    @Test
    fun `a short section leaves the tabs where they stuck`() = screen.capture(
        "team-stuck",
        interact = {
            page.performScrollToNode(hasText("Prize money"))
            onNodeWithText("Schedule").performClick()
        },
    ) { Team() }

    @Test
    fun `the schedule leads with the next match`() {
        screen.capture("team-schedule") { Team(TeamProfileSection.Schedule) }
        // Played already, which only its match page knows.
        screen.onAllNodesWithContentDescription("BBL Esports", substring = true).assertCountEquals(0)
    }

    @Test
    fun `a schedule that waits for its details counts down where it can`() = screen.capture("team-schedule-waiting", isDark = false) {
        val soon = ProfileAnswers.detail(
            801909, V3MatchStatus.Scheduled, "2026-12-23T18:42:00Z", "VCT 2027: EMEA Kickoff", "Upper Round 2", "TBD",
        )
        Team(TeamProfileSection.Schedule, schedule = TeamScheduleState(mapOf("801909" to soon), unavailable = setOf("802309")))
    }

    @Test
    @Config(qualifiers = TallPhone)
    fun `a schedule in large text`() = screen.capture("team-schedule-large", isDark = false, fontScale = 2f) {
        Team(TeamProfileSection.Schedule)
    }

    @Test
    fun `nothing scheduled`() = screen.capture("team-schedule-empty") {
        Team(TeamProfileSection.Schedule, sections = TeamSectionsState(schedule = TeamSectionState.Loaded(emptyList())))
    }

    @Test
    fun `maps have a bar each, in the colour of the logo`() {
        var logos: LogoLibrary? = null
        val logo = ProfileAnswers.team.profile?.logoDark
        screen.capture("team-maps", interact = { waitUntil(5_000) { waitForIdle(); logos?.cached(logo) != null } }) {
            val context = LocalContext.current
            val scope = rememberCoroutineScope()
            val library = remember { LogoLibrary(context, SingletonImageLoader.get(context), scope).also { logos = it } }
            CompositionLocalProvider(LocalLogos provides library) { Team(TeamProfileSection.Maps) }
        }
    }

    @Test
    fun `maps in large text`() = screen.capture("team-maps-large", isDark = false, fontScale = 2f) { Team(TeamProfileSection.Maps) }

    @Test
    fun `a map opens its two sides`() = screen.capture(
        "team-map-sides",
        interact = { onNodeWithContentDescription("Ascent, 111 maps played", substring = true).performClick() },
    ) { Team(TeamProfileSection.Maps) }

    @Test
    fun `maps that are loading`() = screen.capture("team-maps-loading") {
        Team(TeamProfileSection.Maps, sections = TeamSectionsState(mapStatsRange = TeamMapStatsRange.Past90Days))
    }

    @Test
    fun `maps that could not load`() = screen.capture("team-maps-failed") {
        val failed = TeamSectionState.Failed("The request timed out. Try again in a moment.", retryable = true)
        Team(TeamProfileSection.Maps, sections = TeamSectionsState(mapStats = mapOf(TeamMapStatsRange.AllTime to failed)))
    }

    @Test
    fun `the roster opens players`() {
        screen.capture("team-roster") { Team(TeamProfileSection.Roster) }
        screen.onNodeWithText("aspas").performClick()
        assertEquals(listOf(Page.Player(8480, "aspas")), opened)
    }

    @Test
    @Config(qualifiers = TallPhone)
    fun `a roster with every group after a failed refresh`() = screen.capture("team-roster-full", isDark = false) {
        Team(
            TeamProfileSection.Roster,
            sections = TeamSectionsState(
                roster = TeamSectionState.Loaded(ProfileAnswers.fullRoster),
                refreshFailures = mapOf(
                    TeamSectionKey(TeamProfileSection.Roster, null) to
                        RefreshFailure("The request timed out. Try again in a moment.", isOffline = false),
                ),
            ),
        )
    }

    @Test
    fun `transfers say who came and who left`() = screen.capture("team-transfers") { Team(TeamProfileSection.Transfers) }

    @Test
    fun `dated transfers are split into years`() = screen.capture("team-transfers-dated", isDark = false) {
        val transfers = (ProfileAnswers.sections.transactions as TeamSectionState.Loaded).value
        val dated = transfers.take(9).mapIndexed { index, transfer -> transfer.copy(date = "${2026 - index / 3}/11/2$index", role = "player") }
        Team(TeamProfileSection.Transfers, sections = TeamSectionsState(transactions = TeamSectionState.Loaded(dated)))
    }

    // MARK: Foldables

    @Test
    @Config(qualifiers = OpenFold)
    fun `a team in half of an open foldable`() = screen.capture("team-half") {
        CompositionLocalProvider(LocalPane provides Pane(0.dp, 335.dp, isList = false)) {
            Box(Modifier.width(335.dp)) { Team(TeamProfileSection.Maps) }
        }
    }

    // MARK: Teams without an id

    private val ranked = Page.RankedTeam("Team Vitality", "//owcdn.net/img/6466d79e1ed40.png", "Europe", "1")

    @Test
    fun `a ranked team that is being looked up`() = screen.capture("team-lookup") { TeamBeingFound(ranked, TeamLookup.Looking) {} }

    @Test
    fun `a ranked team that is not on VLR-GG`() = screen.capture("team-not-found", isDark = false) {
        TeamBeingFound(ranked, TeamLookup.NotFound) {}
    }
}
