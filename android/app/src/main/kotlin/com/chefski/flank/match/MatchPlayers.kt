package com.chefski.flank.match

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chefski.flank.data.facts.FlankNumbers
import com.chefski.flank.data.facts.MatchBoard
import com.chefski.flank.data.facts.PlayerLine
import com.chefski.flank.data.facts.countryFlag
import com.chefski.flank.data.store.PlayerPhotosStore
import com.chefski.flank.design.EmptyState
import com.chefski.flank.design.Flank
import com.chefski.flank.design.Illustration
import com.chefski.flank.design.InfoList
import com.chefski.flank.design.InfoRow
import com.chefski.flank.design.ItemTray
import com.chefski.flank.design.ListRow
import com.chefski.flank.design.LocalDateReading
import com.chefski.flank.design.LocalTray
import com.chefski.flank.design.PersonMark
import com.chefski.flank.design.PillButton
import com.chefski.flank.design.Press
import com.chefski.flank.design.SmallPillButton
import com.chefski.flank.design.SplitBar
import com.chefski.flank.design.StatGrid
import com.chefski.flank.design.StatTile
import com.chefski.flank.design.TextTabs
import com.chefski.flank.design.TraySteps
import com.chefski.flank.design.Type
import com.chefski.flank.design.bold
import com.chefski.flank.design.gutter
import com.chefski.flank.design.medium
import com.chefski.flank.design.pressable
import com.chefski.flank.design.rememberSwitchCourse
import com.chefski.flank.design.semibold
import com.chefski.flank.design.slidesIn
import com.chefski.flank.design.tabular
import com.chefski.flank.nav.LocalOpen
import com.chefski.flank.nav.Page

/** One team at a time, a line per player. Everything else about them is a tap away. */
@Composable
internal fun MatchPlayers(
    board: MatchBoard,
    photos: PlayerPhotosStore,
    mapId: Int?,
    team: Int,
    onMap: (Int?) -> Unit,
    onTeam: (Int) -> Unit,
) {
    val games = remember(board) { board.gamesWithStats }
    val game = games.firstOrNull { it.id == mapId } ?: games.singleOrNull()
    val teams = remember(board, game) { if (games.isEmpty()) null else PlayerLine.teams(game, board) }
    var opened by remember { mutableStateOf<PlayerLine?>(null) }

    Column(Modifier.fillMaxWidth().gutter()) {
        if (games.size > 1) MapPicker(board, games, game?.id, onSelect = onMap)
        TextTabs(team, listOf(0 to board.name(0), 1 to board.name(1)), onSelect = onTeam)

        val order = (listOf(null) + games.map { it.id }).flatMap { id -> listOf(id to 0, id to 1) }
        Column(Modifier.slidesIn(rememberSwitchCourse(game?.id to team, order))) {
            val lines = teams?.get(team).orEmpty()
            if (lines.isEmpty()) {
                // No numbers yet, or the map only has duels or the other team's numbers.
                Lineup(board, photos, team)
            } else {
                PlayerTable(lines, showsRating = PlayerLine.showsRating(teams.orEmpty())) { opened = it }
            }
        }
    }

    ItemTray(opened, { it.player.name }, { opened = null }) { line ->
        PlayerDetails(line, board.name(line.position), game?.let(board::mapTitle) ?: "All maps")
    }
}

@Composable
private fun Lineup(board: MatchBoard, photos: PlayerPhotosStore, team: Int) {
    // Both teams at once, so the other one's are there when its tab is tapped.
    val teamIds = listOfNotNull(board.team(0)?.id, board.team(1)?.id)
    LaunchedEffect(teamIds) { photos.load(teamIds) }
    val found by photos.state.collectAsStateWithLifecycle()
    val open = LocalOpen.current
    val lines = remember(board) { PlayerLine.lineups(board) }[team]
    if (lines.isEmpty()) EmptyState(Illustration.Chart, "No line-up yet")
    for (line in lines) {
        val id = line.player.id
        ListRow(
            line.player.name,
            if (id == null) Modifier else Modifier.pressable(Press.Row, label = "Open the player") { open(Page.Player(id, line.player.name)) },
            leading = {
                if (found.isPending(board.team(team)?.id)) {
                    // Not the initial, which would flash before every photo.
                    Box(Modifier.size(44.dp).background(Flank.colors.surface, CircleShape))
                } else {
                    PersonMark(found.url(line.player), line.player.name)
                }
            },
            trailing = countryFlag(line.countryCode)?.let { flag -> { Text(flag, style = Type.title2) } },
        )
    }
}

/** The team's players, best first. */
@Composable
private fun PlayerTable(lines: List<PlayerLine>, showsRating: Boolean, onOpen: (PlayerLine) -> Unit) {
    val isLarge = Flank.isLargeText
    // Smaller events have no ratings; the combat score stands in for the whole match.
    val valueName = if (showsRating) "Rating" else "Combat score"
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp).clearAndSetSemantics {}, Arrangement.SpaceBetween) {
        Text("Kills / deaths / assists", style = Type.footnote.medium, color = Flank.colors.inkSoft)
        // Large text has no column to put this over; each row says it instead.
        if (!isLarge) Text(valueName, style = Type.footnote.medium, color = Flank.colors.inkSoft)
    }
    val locale = LocalDateReading.current.locale
    for (line in lines) {
        val spoken = line.accessibilityLabel(locale)
        ListRow(
            line.player.name,
            Modifier.pressable(Press.Row, label = "Show all of the player’s numbers") { onOpen(line) }.clearAndSetSemantics {
                contentDescription = spoken
            },
            subtitle = line.killsDeathsAssists,
            leading = { AgentPair(line.agents) },
            trailing = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text((if (showsRating) line.ratingText(locale) else line.combatScoreText(locale)) ?: "–", style = Type.title3.bold.tabular)
                    if (isLarge) Text(valueName, style = Type.footnote.medium, color = Flank.colors.inkSoft)
                }
            },
        )
    }
}

// MARK: One player

@Composable
private fun PlayerDetails(line: PlayerLine, teamName: String, mapName: String) {
    var showsDuels by remember(line.player.identityKey) { mutableStateOf(false) }
    TraySteps(
        step = if (showsDuels) Unit else null,
        title = { "Duels" },
        onBack = { showsDuels = false },
        root = {
            val locale = LocalDateReading.current.locale
            val tray = LocalTray.current
            val open = LocalOpen.current
            Column(verticalArrangement = Arrangement.spacedBy(22.dp)) {
                PlayerSummary(line, teamName, mapName)
                StatGrid {
                    line.ratingText(locale)?.let { StatTile(it, "Rating") }
                    line.combatScoreText(locale)?.let { StatTile(it, "Combat score") }
                    line.damagePerRound?.let { StatTile(FlankNumbers.decimal(it, 0, locale), "Avg damage") }
                    line.kills?.let { StatTile("$it", "Kills") }
                    line.deaths?.let { StatTile("$it", "Deaths") }
                    line.assists?.let { StatTile("$it", "Assists") }
                }
                PlayerNumbers(line) { showsDuels = true }
                line.player.id?.let { id ->
                    PillButton("Player profile") {
                        tray?.dismiss()
                        open(Page.Player(id, line.player.name))
                    }
                }
            }
        },
    ) { Duels(line) }
}

@Composable
private fun PlayerSummary(line: PlayerLine, teamName: String, mapName: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.clearAndSetSemantics { contentDescription = line.agents.joinToString(", ") },
            horizontalArrangement = Arrangement.spacedBy((-8).dp),
        ) {
            for (agent in line.agents) {
                Box(Modifier.background(Flank.colors.raised, CircleShape).padding(2.dp)) { AgentIcon(agent, size = 40.dp) }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(listOfNotNull(teamName, countryFlag(line.countryCode)).joinToString(" "), style = Type.subheadline.semibold)
            Text(
                listOfNotNull(mapName, line.agents.singleOrNull()).joinToString(" · "),
                style = Type.subheadline,
                color = Flank.colors.inkSoft,
            )
        }
    }
}

@Composable
private fun PlayerNumbers(line: PlayerLine, onDuels: () -> Unit) {
    val locale = LocalDateReading.current.locale
    InfoList {
        line.killDeathDifferential?.let { InfoRow("Kills minus deaths", PlayerLine.signed(it)) }
        line.kastPercent?.let { InfoRow("KAST", PlayerLine.percent(it, locale)) }
        line.headshotPercent?.let { InfoRow("Headshots", PlayerLine.percent(it, locale)) }
        line.firstKillsDeaths?.let { InfoRow("First kills / deaths", it) }
        line.multiKillsText?.let { InfoRow("Multikills", it) }
        line.clutchesText?.let { InfoRow("Clutches", it) }
        line.advanced?.plants?.let { InfoRow("Spike plants", "$it") }
        line.advanced?.defuses?.let { InfoRow("Spike defuses", "$it") }
        line.advanced?.economyRating?.let { InfoRow("Economy rating", "$it") }
        if (line.duels.isNotEmpty()) SmallPillButton("Duels", onClick = onDuels)
    }
}

@Composable
private fun Duels(line: PlayerLine) {
    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Row(Modifier.fillMaxWidth().clearAndSetSemantics {}, Arrangement.SpaceBetween) {
            Text("${line.player.name} against", style = Type.footnote.medium, color = Flank.colors.inkSoft)
            Text("Kills – deaths", style = Type.footnote.medium, color = Flank.colors.inkSoft)
        }
        for (duel in line.duels) {
            Column(
                Modifier.clearAndSetSemantics {
                    contentDescription = "Against ${duel.opponent.name}: ${duel.kills ?: 0} kills, ${duel.deaths ?: 0} deaths"
                },
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(duel.opponent.name, Modifier.weight(1f), style = Type.body.bold)
                    duel.differential?.let {
                        Text(PlayerLine.signed(it), style = Type.subheadline.tabular, color = Flank.colors.inkSoft)
                    }
                    Text("${duel.kills ?: "–"}–${duel.deaths ?: "–"}", style = Type.body.semibold.tabular)
                }
                SplitBar(
                    (duel.kills ?: 0).toDouble(), (duel.deaths ?: 0).toDouble(),
                    MatchTint.of(line.position), MatchTint.of(1 - line.position), height = 8.dp,
                )
            }
        }
    }
}
