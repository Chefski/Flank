package com.chefski.flank.profile

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.chefski.flank.OpenFold
import com.chefski.flank.Phone
import com.chefski.flank.capture
import com.chefski.flank.data.model.V2PlayerPastTeam
import com.chefski.flank.data.model.V2PlayerProfile
import com.chefski.flank.data.prefs.SpoilerState
import com.chefski.flank.data.store.ProfileState
import com.chefski.flank.nav.Page
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = Phone)
class PlayerScreenTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()

    @Composable
    private fun Player(
        state: ProfileState<V2PlayerProfile> = ProfileAnswers.player,
        spoilers: SpoilerState = SpoilerState(),
        name: String = "TenZ",
    ) = PlayerProfile(Page.Player(9, name), state, spoilers, ProfileReveals(), onRefresh = {}, onRetry = {})

    @Test
    @Config(qualifiers = "w412dp-h2300dp-420dpi")
    fun `the whole page`() = screen.capture("player") { Player() }

    @Test
    fun `a player in light`() = screen.capture("player-light", isDark = false) { Player() }

    @Test
    @Config(qualifiers = "w412dp-h2300dp-420dpi")
    fun `a player in large text`() = screen.capture("player-large", isDark = false, fontScale = 2f) { Player() }

    @Test
    @Config(qualifiers = OpenFold)
    fun `a player on an open foldable`() = screen.capture("player-fold") { Player() }

    @Test
    fun `an agent opens the rest of its numbers`() =
        screen.capture("player-agent", interact = { onNodeWithText("Hush").performClick() }) { Player() }

    @Test
    fun `an event opens its details`() = screen.capture(
        "player-event",
        interact = { onNodeWithText("Red Bull Home Ground 2026").performClick() },
    ) {
        // Without agents and matches, so that the events are on screen.
        val profile = ProfileAnswers.player.profile?.copy(agentStats = emptyList())
        Player(ProfileAnswers.player.copy(profile = profile, matches = emptyList()))
    }

    @Test
    fun `a player that is loading, with a long name`() =
        screen.capture("player-loading") { Player(ProfileState.Loading, name = "Meowwwwwwwwwwwwwwwwwwwww") }

    @Test
    fun `a player that could not load`() = screen.capture("player-failed") {
        Player(ProfileState.Failed("The VLR API returned an invalid response.", retryable = false))
    }

    @Test
    fun `the latest results are not summed up while they are hidden`() {
        screen.capture("player-spoilers") { Player(spoilers = SpoilerState(isOn = true)) }
        screen.onAllNodesWithText("Last 10").assertCountEquals(0)
    }

    @Test
    fun `past teams are the ones the player left`() {
        fun teams(vararg teams: V2PlayerPastTeam) =
            PastTeam.of(V2PlayerProfile(id = "9", name = "TenZ", pastTeams = teams.toList())).map { it.name to it.details }

        assertEquals(
            listOf(
                "MIBR" to "November 2024 – November 2026",
                "LOUD" to "February 2022 – September 2023",
                "SUMN FC" to "Stand-in · Left in January 2021",
                "Team TenZ" to null,
            ),
            teams(
                V2PlayerPastTeam("Brazil", dates = "joined in June 2026"),
                V2PlayerPastTeam("MIBRNovember 2024 – November 2026", dates = "Inactive from October 2026"),
                V2PlayerPastTeam("LOUD", dates = "February 2022 – September 2023"),
                V2PlayerPastTeam("SUMN FC", tag = "stand-in", dates = "left in January 2021"),
                V2PlayerPastTeam("Team TenZ", tag = "", dates = ""),
            ),
        )
    }
}
