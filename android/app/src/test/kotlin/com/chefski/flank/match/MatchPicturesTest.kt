package com.chefski.flank.match

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import com.chefski.flank.Phone
import com.chefski.flank.apiAnswer
import com.chefski.flank.capture
import com.chefski.flank.data.facts.MatchBoard
import com.chefski.flank.data.facts.MatchFacts
import com.chefski.flank.data.model.V3EntityMeta
import com.chefski.flank.data.model.V3Match
import com.chefski.flank.data.model.V3MatchDetail
import com.chefski.flank.data.model.V3MatchListMeta
import com.chefski.flank.data.model.V3MatchStatus
import com.chefski.flank.data.model.V3Response
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = Phone)
class MatchPicturesTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()

    private val detail = apiAnswer<V3Response<V3MatchDetail, V3EntityMeta>>("detail").data
    private val upcoming = apiAnswer<V3Response<List<V3Match>, V3MatchListMeta>>("upcoming").data
    private val results = apiAnswer<V3Response<List<V3Match>, V3MatchListMeta>>("results").data
    private val live = upcoming.take(3).map { match ->
        match.copy(status = V3MatchStatus.Live, teams = match.teams.mapIndexed { index, team -> team.copy(score = index) })
    }

    @Composable
    private fun Stack(content: @Composable () -> Unit) =
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }

    @Test
    fun `rows and cards say when a match starts, how it stands and how it ended`() = screen.capture("match-rows") {
        Stack {
            MatchCard(MatchFacts(upcoming.first()), Modifier.fillMaxWidth())
            MatchCardDeck(live)
            MatchRow(upcoming.first())
            MatchRow(live.first())
            MatchRow(results.first())
        }
    }

    @Test
    fun `rows and cards at twice the text size`() = screen.capture("match-rows-large", isDark = false, fontScale = 2f) {
        Stack {
            MatchCard(MatchFacts(detail), Modifier.fillMaxWidth(), isHero = true)
            MatchRow(results.first())
        }
    }

    @Test
    fun `a hidden result is nowhere to be found`() {
        screen.capture("match-hidden") {
            Stack {
                MatchCard(MatchFacts(results.first()).withoutResult, Modifier.fillMaxWidth())
                MatchRowLabel(MatchFacts(results.first()).withoutResult)
            }
        }
        screen.onAllNodesWithContentDescription("result hidden", substring = true).assertCountEquals(2)
        screen.onAllNodesWithContentDescription("score", substring = true).assertCountEquals(0)
        screen.onAllNodesWithContentDescription(" won", substring = true).assertCountEquals(0)
    }

    @Test
    fun `the overview lists every map`() {
        val board = MatchBoard(detail)
        screen.capture("match-overview", isDark = false) { Stack { MatchOverview(board, onPlayers = {}) } }
        for (game in board.listedGames) screen.onNodeWithContentDescription(board.mapTitle(game), substring = true).assertExists()
    }

    @Test
    fun rounds() = screen.capture("match-rounds") { MatchRounds(MatchBoard(detail), null) {} }

    @Test
    fun economy() = screen.capture("match-economy") { MatchEconomy(MatchBoard(detail), null) {} }

    @Test
    fun history() = screen.capture("match-history") { MatchHistory(MatchBoard(detail)) }
}
