package com.chefski.flank.match

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.chefski.flank.data.facts.MapVetoStep
import com.chefski.flank.data.facts.MatchBoard
import com.chefski.flank.data.model.V3Game
import com.chefski.flank.data.model.V3MatchStatus
import com.chefski.flank.design.Flank
import com.chefski.flank.design.InfoList
import com.chefski.flank.design.InfoRow
import com.chefski.flank.design.ItemTray
import com.chefski.flank.design.ListRow
import com.chefski.flank.design.LiveDot
import com.chefski.flank.design.LocalDateReading
import com.chefski.flank.design.LocalTray
import com.chefski.flank.design.PillButton
import com.chefski.flank.design.Press
import com.chefski.flank.design.Radius
import com.chefski.flank.design.ScorePair
import com.chefski.flank.design.SectionTitle
import com.chefski.flank.design.SmallPillButton
import com.chefski.flank.design.Space
import com.chefski.flank.design.Tray
import com.chefski.flank.design.Type
import com.chefski.flank.design.bold
import com.chefski.flank.design.day
import com.chefski.flank.design.gutter
import com.chefski.flank.design.pressable
import com.chefski.flank.design.semibold
import com.chefski.flank.design.time
import java.time.Instant

/** The match in one look: a row per map, then the facts. */
@Composable
internal fun MatchOverview(board: MatchBoard, onPlayers: (V3Game) -> Unit) {
    val detail = board.detail
    var openedMap by remember { mutableStateOf<V3Game?>(null) }
    var isShowingVeto by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth().gutter(), verticalArrangement = Arrangement.spacedBy(Space.section)) {
        val games = remember(board) { board.listedGames }
        val hasVeto = !detail.mapVetos.isNullOrBlank()
        if (games.isNotEmpty() || hasVeto) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SectionTitle("Maps") {
                    if (hasVeto) SmallPillButton("Picks and bans") { isShowingVeto = true }
                }
                for (game in games) MapRow(board, game) { openedMap = game }
            }
        }

        Details(board)

        if (detail.notes.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SectionTitle("Notes")
                for (note in detail.notes) Text(note, style = Type.callout, color = Flank.colors.ink)
            }
        }
    }

    ItemTray(openedMap, board::mapTitle, { openedMap = null }) { opened ->
        // The live map keeps scoring while its tray is open.
        MapTray(board, detail.games.firstOrNull { it.id == opened.id } ?: opened, onPlayers)
    }
    Tray(isShowingVeto, "Picks and bans", { isShowingVeto = false }) { VetoList(board) }
}

// MARK: Maps

@Composable
private fun MapRow(board: MatchBoard, game: V3Game, onOpen: () -> Unit) {
    val state = board.state(game)
    val winner = board.winner(game)
    val hasStarted = state == MatchBoard.MapState.Live || state == MatchBoard.MapState.Played
    ListRow(
        board.mapTitle(game),
        if (hasStarted) {
            Modifier.pressable(Press.Row, label = "Show how the map went", onClick = onOpen).clearAndSetSemantics {
                contentDescription = spokenMap(board, game, state, winner)
            }
        } else {
            Modifier
        },
        subtitle = when {
            state == MatchBoard.MapState.Live -> "Playing now"
            winner != null -> "${board.name(winner)} won"
            !game.pick?.team?.name.isNullOrBlank() -> "Picked by ${game.pick?.team?.name}"
            board.isDecider(game) -> "Decider"
            else -> null
        },
        leading = { MapThumb(game.mapName, isDimmed = state == MatchBoard.MapState.Unplayed) },
        trailing = {
            when (state) {
                MatchBoard.MapState.Live, MatchBoard.MapState.Played ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (state == MatchBoard.MapState.Live) LiveDot()
                        ScorePair(game.score.team1, game.score.team2, Type.title3.bold, loser = winner?.let { 1 - it })
                    }
                MatchBoard.MapState.UpNext -> Text("Up next")
                MatchBoard.MapState.Unplayed -> Text(
                    if (board.detail.status == V3MatchStatus.Completed) "Not played" else "To come",
                    style = Type.subheadline,
                    color = Flank.colors.inkSoft,
                )
            }
        },
    )
}

private fun spokenMap(board: MatchBoard, game: V3Game, state: MatchBoard.MapState, winner: Int?) = listOfNotNull(
    board.mapTitle(game),
    if (state == MatchBoard.MapState.Live) "live" else null,
    "${board.name(0)} ${game.score.team1 ?: "score unavailable"}",
    "${board.name(1)} ${game.score.team2 ?: "score unavailable"}",
    winner?.let { "${board.name(it)} won" },
).joinToString(", ")

// MARK: Facts

@Composable
private fun Details(board: MatchBoard) {
    val detail = board.detail
    val reading = LocalDateReading.current
    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        SectionTitle("Details")
        InfoList {
            val startsAt = detail.startsAt
            if (startsAt != null) {
                InfoRow(if (startsAt > Instant.now()) "Starts" else "Played", "${reading.day(startsAt)} at ${reading.time(startsAt)}")
            } else if (detail.status == V3MatchStatus.Scheduled) {
                InfoRow("Starts", "To be decided")
            }
            InfoRow("Event", detail.event.name)
            val stage = listOfNotNull(detail.event.stage, detail.event.series).filter(String::isNotBlank).joinToString(" · ")
            if (stage.isNotEmpty()) InfoRow("Stage", stage)
            detail.format?.takeIf(String::isNotBlank)?.let { format ->
                InfoRow("Format", MatchBoard.bestOf(format)?.let { "Best of $it" } ?: format)
            }
            detail.patch?.takeIf(String::isNotBlank)?.let { InfoRow("Patch", it) }
            if (detail.status == V3MatchStatus.Unknown) InfoRow("Status", detail.status.displayName)
        }
    }
}

// MARK: One map

/** How one map went, and the ways further into it. */
@Composable
private fun MapTray(board: MatchBoard, game: V3Game, onPlayers: (V3Game) -> Unit) {
    val tray = LocalTray.current
    val openReplay = rememberOpenReplay(board)
    val state = board.state(game)
    Column(verticalArrangement = Arrangement.spacedBy(22.dp)) {
        MapPicture(game.mapName, Modifier.fillMaxWidth().height(104.dp), Radius.medium)

        Row(
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MapTeam(board, 0, Modifier.weight(1f))
            if (state == MatchBoard.MapState.Live) LiveDot()
            ScorePair(
                game.score.team1, game.score.team2, Type.largeTitle.bold, loser = board.winner(game)?.let { 1 - it }, spacing = 4.dp,
            )
            MapTeam(board, 1, Modifier.weight(1f))
        }

        val one = game.sideScores.team1
        val two = game.sideScores.team2
        if (one.attack != null || two.attack != null) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                VersusRow("Rounds won on attack", one.attack, two.attack, board.name(0), board.name(1))
                VersusRow("Rounds won on defence", one.defense, two.defense, board.name(0), board.name(1))
                if (one.overtime != null || two.overtime != null) {
                    VersusRow("Overtime", one.overtime, two.overtime, board.name(0), board.name(1))
                }
            }
        }

        InfoList {
            val picker = game.pick?.team?.name
            if (!picker.isNullOrBlank()) {
                InfoRow("Picked by", picker)
            } else if (board.isDecider(game)) {
                InfoRow("Picked by", "Nobody, it’s the decider")
            }
            game.duration?.takeIf(String::isNotBlank)?.let { InfoRow("Length", it) }
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (board.canReplay(game)) {
                PillButton("Round replay") {
                    tray?.dismiss()
                    openReplay(game.id, null)
                }
            }
            if (board.gamesWithStats.any { it.id == game.id }) {
                PillButton("Player stats", isQuiet = true) {
                    tray?.dismiss()
                    onPlayers(game)
                }
            }
        }
    }
}

@Composable
private fun MapTeam(board: MatchBoard, position: Int, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        TintDot(position)
        Text(
            // Next to a large score only the tag fits without breaking words.
            if (Flank.isLargeText) board.shortName(position) else board.name(position),
            Modifier.semantics { contentDescription = board.name(position) },
            style = Type.subheadline.semibold,
            color = Flank.colors.ink,
            textAlign = TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// MARK: Veto

/** Who banned and picked what, in order. */
@Composable
private fun VetoList(board: MatchBoard) {
    val steps = remember(board) { board.veto }
    if (steps == null) {
        SelectionContainer { Text(board.detail.mapVetos.orEmpty(), style = Type.callout, color = Flank.colors.ink) }
        return
    }
    for (step in steps) {
        val position = board.position(step.teamTag)
        ListRow(
            step.map,
            subtitle = if (step.action == MapVetoStep.Action.Remains) "Left over" else position?.let(board::name) ?: step.teamTag.orEmpty(),
            leading = { MapThumb(step.map, isDimmed = step.action == MapVetoStep.Action.Ban) },
            trailing = {
                when (step.action) {
                    MapVetoStep.Action.Ban -> Text("Ban", color = Flank.colors.inkSoft)
                    MapVetoStep.Action.Pick -> Text("Pick", color = MatchTint.of(position))
                    MapVetoStep.Action.Remains -> Text("Decider")
                }
            },
        )
    }
}
