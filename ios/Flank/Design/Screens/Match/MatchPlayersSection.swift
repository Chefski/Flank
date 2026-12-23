//
//  MatchPlayersSection.swift
//  Flank
//

import SwiftUI

/// One team at a time, a line per player. Everything else about them is a tap away.
struct MatchPlayersSection: View {
    let board: MatchBoard
    let photos: PlayerPhotos
    /// Nil for every map together.
    @Binding var mapID: Int?
    @Binding var team: Int
    let onProfile: (V3PlayerRef) -> Void

    @State private var opened: PlayerLine?

    private struct Shown: Hashable {
        let mapID: Int?
        let team: Int
    }

    var body: some View {
        let games = board.gamesWithStats
        let game = games.first { $0.id == mapID } ?? (games.count == 1 ? games.first : nil)

        VStack(alignment: .leading, spacing: 0) {
            if games.count > 1 {
                MapPicker(
                    board: board,
                    games: games,
                    selection: Binding(get: { game?.id }, set: { mapID = $0 })
                )
                .padding(.bottom, 4)
            }

            TextTabs(selection: $team, items: [0, 1].map { TabItem(verbatim: board.name($0), value: $0) })

            DirectionalSwitcher(
                selection: Shown(mapID: game?.id, team: team),
                order: ([nil] + games.map(\.id)).flatMap { id in [0, 1].map { Shown(mapID: id, team: $0) } }
            ) { shown in
                if games.isEmpty {
                    lineup(of: shown.team)
                } else {
                    let teams = PlayerLine.teams(on: games.first { $0.id == shown.mapID }, in: board)
                    if teams[shown.team].isEmpty {
                        // The map only has duels, or only the other team's numbers.
                        lineup(of: shown.team)
                    } else {
                        PlayerTable(
                            lines: teams[shown.team],
                            showsRating: teams.joined().contains { $0.rating != nil },
                            onOpen: { opened = $0 }
                        )
                    }
                }
            }
        }
        .padding(.horizontal, Space.gutter)
        .flankTray(item: $opened, title: { "\($0.player.name)" }) { line in
            PlayerTray(
                line: line,
                teamName: board.name(line.position),
                mapName: game.map(board.mapTitle) ?? String(localized: "All maps"),
                onProfile: onProfile
            )
        }
    }

    private func lineup(of team: Int) -> some View {
        let lines = PlayerLine.lineups(in: board)[team]
        let isPending = photos.isPending(teamID: board.team(team)?.id)
        // Both teams at once, so the other one's are there when its tab is tapped.
        let teamIDs = [0, 1].compactMap { board.team($0)?.id }
        return VStack(spacing: 0) {
            if lines.isEmpty {
                EmptyState(.chart, title: "No line-up yet")
            }
            ForEach(lines) { line in
                let row = ListRow(title: line.player.name) {
                    if isPending {
                        // Not the initial, which would flash before every photo.
                        Circle()
                            .fill(Color.surface)
                            .frame(width: 44, height: 44)
                    } else {
                        RoundThumb(.person, url: photos.url(for: line.player), name: line.player.name)
                    }
                } trailing: {
                    if let flag = countryFlag(line.countryCode) {
                        Text(flag).font(.system(size: 22))
                    }
                }
                if line.player.id != nil {
                    Button { onProfile(line.player) } label: { row }
                        .buttonStyle(PressableStyle(.row))
                        .accessibilityLabel(line.player.name)
                        .accessibilityHint("Opens the player")
                } else {
                    row
                }
            }
        }
        .task(id: teamIDs) { await photos.load(teamIDs: teamIDs) }
    }
}

/// The team's players, best first.
private struct PlayerTable: View {
    let lines: [PlayerLine]
    /// Smaller events have no ratings; the combat score stands in for the whole match.
    let showsRating: Bool
    let onOpen: (PlayerLine) -> Void

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        let isStacked = dynamicTypeSize.isAccessibilitySize
        VStack(spacing: 0) {
            HStack {
                Text("Kills / deaths / assists")
                Spacer(minLength: 0)
                // Large text has no column to put this over; each row says it instead.
                if !isStacked { valueName }
            }
            .font(.footnote.weight(.medium))
            .foregroundStyle(Color.inkSoft)
            .padding(.top, 8)
            .padding(.bottom, 4)
            .accessibilityHidden(true)

            ForEach(lines) { line in
                Button { onOpen(line) } label: {
                    ListRow(title: line.player.name, subtitle: line.killsDeathsAssists) {
                        AgentPair(agents: line.agents)
                    } trailing: {
                        HStack(alignment: .firstTextBaseline, spacing: 8) {
                            Text((showsRating ? line.ratingText : line.combatScoreText) ?? "–")
                                .font(.title3.weight(.bold).monospacedDigit())
                            if isStacked {
                                valueName
                                    .font(.footnote.weight(.medium))
                                    .foregroundStyle(Color.inkSoft)
                            }
                        }
                    }
                }
                .buttonStyle(PressableStyle(.row))
                .accessibilityLabel(line.accessibilityLabel)
                .accessibilityHint("Shows all of the player’s numbers")
            }
        }
    }
}

private extension PlayerTable {
    var valueName: Text {
        showsRating ? Text("Rating") : Text("Combat score")
    }
}

/// The agent a player was on, or the two they were on most, overlapping like `TeamPair`.
private struct AgentPair: View {
    let agents: [String]

    private let size: CGFloat = 44
    private let small: CGFloat = 30
    private let gap: CGFloat = 2

    var body: some View {
        if agents.count > 1 {
            ZStack {
                AgentIcon(agent: agents[0], size: small)
                    .frame(width: size, height: size, alignment: .topLeading)
                    .mask {
                        Rectangle()
                            .overlay(alignment: .bottomTrailing) {
                                Circle()
                                    .frame(width: small + gap * 2, height: small + gap * 2)
                                    .offset(x: gap, y: gap)
                                    .blendMode(.destinationOut)
                            }
                            .compositingGroup()
                    }
                AgentIcon(agent: agents[1], size: small)
                    .frame(width: size, height: size, alignment: .bottomTrailing)
            }
            .frame(width: size, height: size)
        } else {
            AgentIcon(agent: agents.first, size: size)
        }
    }
}

// MARK: - One player

private struct PlayerTray: View {
    private enum Step: TrayStep {
        case duels

        var trayTitle: LocalizedStringKey { "Duels" }
    }

    let line: PlayerLine
    let teamName: String
    let mapName: String
    let onProfile: (V3PlayerRef) -> Void

    @State private var path: [Step] = []
    @Environment(\.trayNavigator) private var navigator

    var body: some View {
        TrayStack(path: $path) {
            VStack(alignment: .leading, spacing: 22) {
                summary
                tiles
                numbers
                if line.player.id != nil {
                    Button("Player profile") {
                        navigator?.dismiss()
                        onProfile(line.player)
                    }
                    .buttonStyle(.pill)
                }
            }
        } step: { _ in
            duels
        }
    }

    private var summary: some View {
        HStack(spacing: 12) {
            HStack(spacing: -8) {
                ForEach(line.agents, id: \.self) { agent in
                    AgentIcon(agent: agent, size: 40)
                        .padding(2)
                        .background(Color.raised, in: .circle)
                }
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(line.agents.joined(separator: ", "))
            VStack(alignment: .leading, spacing: 1) {
                Text([teamName, countryFlag(line.countryCode)].compactMap { $0 }.joined(separator: " "))
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(Color.ink)
                Text([mapName, line.agents.count == 1 ? line.agents[0] : nil].compactMap { $0 }.joined(separator: " · "))
                    .font(.subheadline)
                    .foregroundStyle(Color.inkSoft)
            }
        }
    }

    private var tiles: some View {
        StatGrid {
            if let rating = line.ratingText { StatTile(value: rating, label: "Rating") }
            if let score = line.combatScoreText { StatTile(value: score, label: "Combat score") }
            if let damage = line.damagePerRound {
                StatTile(value: damage.formatted(.number.precision(.fractionLength(0))), label: "Avg damage")
            }
            if let kills = line.kills { StatTile(value: String(kills), label: "Kills") }
            if let deaths = line.deaths { StatTile(value: String(deaths), label: "Deaths") }
            if let assists = line.assists { StatTile(value: String(assists), label: "Assists") }
        }
    }

    private var numbers: some View {
        InfoList {
            if let difference = line.killDeathDifferential {
                InfoRow(label: "Kills minus deaths", value: PlayerLine.signed(difference))
            }
            if let kast = line.kastPercent {
                InfoRow(label: "KAST", value: PlayerLine.percent(kast))
            }
            if let headshots = line.headshotPercent {
                InfoRow(label: "Headshots", value: PlayerLine.percent(headshots))
            }
            if let firsts = line.firstKillsDeaths {
                InfoRow(label: "First kills / deaths", value: firsts)
            }
            if let multiKills = line.multiKillsText {
                InfoRow(label: "Multikills", value: multiKills)
            }
            if let clutches = line.clutchesText {
                InfoRow(label: "Clutches", value: clutches)
            }
            if let plants = line.advanced?.plants {
                InfoRow(label: "Spike plants", value: String(plants))
            }
            if let defuses = line.advanced?.defuses {
                InfoRow(label: "Spike defuses", value: String(defuses))
            }
            if let economy = line.advanced?.economyRating {
                InfoRow(label: "Economy rating", value: String(economy))
            }
            if !line.duels.isEmpty {
                InfoRow(label: "Duels") {
                    Button("Show") { path.append(.duels) }
                        .buttonStyle(.pillSmallQuiet)
                        .padding(.vertical, -10)
                        .accessibilityLabel("Show duels against each opponent")
                }
                .accessibilityElement(children: .contain)
            }
        }
    }

    private var duels: some View {
        VStack(spacing: 18) {
            HStack {
                Text("\(line.player.name) against")
                Spacer(minLength: 12)
                Text("Kills – deaths")
            }
            .font(.footnote.weight(.medium))
            .foregroundStyle(Color.inkSoft)
            .accessibilityHidden(true)
            ForEach(line.duels) { duel in
                VStack(spacing: 8) {
                    HStack(alignment: .firstTextBaseline, spacing: 10) {
                        Text(duel.opponent.name)
                            .font(.body.weight(.bold))
                            .frame(maxWidth: .infinity, alignment: .leading)
                        if let differential = duel.differential {
                            Text(PlayerLine.signed(differential))
                                .font(.subheadline.monospacedDigit())
                                .foregroundStyle(Color.inkSoft)
                        }
                        Text("\(duel.kills.map(String.init) ?? "–")–\(duel.deaths.map(String.init) ?? "–")")
                            .font(.body.weight(.semibold).monospacedDigit())
                    }
                    SplitBar(
                        left: Double(duel.kills ?? 0),
                        right: Double(duel.deaths ?? 0),
                        leftTint: MatchTint.color(line.position),
                        rightTint: MatchTint.color(1 - line.position),
                        height: 8
                    )
                }
                .foregroundStyle(Color.ink)
                .accessibilityElement(children: .ignore)
                .accessibilityLabel("Against \(duel.opponent.name)")
                .accessibilityValue("\(duel.kills ?? 0) kills, \(duel.deaths ?? 0) deaths")
            }
        }
    }
}
