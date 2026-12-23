//
//  MatchOverviewSection.swift
//  Flank
//

import SwiftUI

/// The match in one look: a row per map, then the facts.
struct MatchOverviewSection: View {
    let board: MatchBoard
    let onReplay: (V3Game) -> Void
    let onPlayers: (V3Game) -> Void

    @State private var openedMap: V3Game?
    @State private var isShowingVeto = false

    private var detail: V3MatchDetail { board.detail }

    var body: some View {
        VStack(alignment: .leading, spacing: Space.section) {
            let games = board.listedGames
            let hasVeto = detail.mapVetos.nilIfBlank != nil
            if !games.isEmpty || hasVeto {
                VStack(alignment: .leading, spacing: 4) {
                    SectionTitle("Maps") {
                        if hasVeto {
                            Button("Picks and bans") { isShowingVeto = true }
                                .buttonStyle(.pillSmallQuiet)
                                .padding(.vertical, -8)
                        }
                    }
                    ForEach(games) { game in
                        mapRow(game)
                    }
                }
            }

            facts

            if !detail.notes.isEmpty {
                VStack(alignment: .leading, spacing: 12) {
                    SectionTitle("Notes")
                    ForEach(Array(detail.notes.enumerated()), id: \.offset) { _, note in
                        Text(note)
                            .font(.callout)
                            .foregroundStyle(Color.ink)
                    }
                }
            }
        }
        .padding(.horizontal, Space.gutter)
        .flankTray(item: $openedMap, title: { "\(board.mapTitle($0))" }) { opened in
            MapTray(
                board: board,
                // The live map keeps scoring while its tray is open.
                game: detail.games.first { $0.id == opened.id } ?? opened,
                onReplay: onReplay,
                onPlayers: onPlayers
            )
        }
        .flankTray(isPresented: $isShowingVeto, title: "Picks and bans") {
            VetoTray(board: board)
        }
    }

    // MARK: Maps

    @ViewBuilder
    private func mapRow(_ game: V3Game) -> some View {
        let state = board.state(of: game)
        let winner = board.winner(of: game)
        let row = ListRow(title: board.mapTitle(game), subtitle: subtitle(game, state: state)) {
            MapThumb(mapName: game.mapName, isDimmed: state == .unplayed)
        } trailing: {
            switch state {
            case .live, .played:
                HStack(spacing: 8) {
                    if state == .live { LiveDot() }
                    ScorePair(first: game.score.team1, second: game.score.team2, loser: winner.map { 1 - $0 })
                        .font(.title3.weight(.bold))
                }
            case .upNext:
                Text("Up next")
            case .unplayed:
                Text(detail.status == .completed ? "Not played" : "To come")
                    .font(.subheadline)
                    .foregroundStyle(Color.inkSoft)
            }
        }
        if state == .live || state == .played {
            Button { openedMap = game } label: { row }
                .buttonStyle(PressableStyle(.row))
                .accessibilityLabel(accessibilityLabel(game, state: state, winner: winner))
                .accessibilityHint("Shows how the map went")
        } else {
            row
        }
    }

    private func subtitle(_ game: V3Game, state: MatchBoard.MapState) -> String? {
        if state == .live { return String(localized: "Playing now") }
        if let winner = board.winner(of: game) { return String(localized: "\(board.name(winner)) won") }
        if let picker = game.pick?.team?.name.nilIfBlank { return String(localized: "Picked by \(picker)") }
        return board.isDecider(game) ? String(localized: "Decider") : nil
    }

    private func accessibilityLabel(_ game: V3Game, state: MatchBoard.MapState, winner: Int?) -> String {
        [
            board.mapTitle(game),
            state == .live ? String(localized: "live") : nil,
            "\(board.name(0)) \(game.score.team1.map(String.init) ?? String(localized: "score unavailable"))",
            "\(board.name(1)) \(game.score.team2.map(String.init) ?? String(localized: "score unavailable"))",
            winner.map { String(localized: "\(board.name($0)) won") }
        ]
        .compactMap { $0 }
        .joined(separator: ", ")
    }

    // MARK: Facts

    private var facts: some View {
        VStack(alignment: .leading, spacing: 18) {
            SectionTitle("Details")
            InfoList {
                if let startsAt = detail.startsAt {
                    InfoRow(
                        label: startsAt > .now ? "Starts" : "Played",
                        value: startsAt.formatted(date: .abbreviated, time: .shortened)
                    )
                } else if detail.status == .scheduled {
                    InfoRow(label: "Starts", value: String(localized: "To be decided"))
                }
                InfoRow(label: "Event", value: detail.event.name)
                if let stage = [detail.event.stage, detail.event.series].compactMap(\.nilIfBlank).joined(separator: " · ").nilIfBlank {
                    InfoRow(label: "Stage", value: stage)
                }
                if let format = detail.format.nilIfBlank {
                    InfoRow(
                        label: "Format",
                        value: MatchBoard.bestOf(format).map { String(localized: "Best of \($0)") } ?? format
                    )
                }
                if let patch = detail.patch.nilIfBlank {
                    InfoRow(label: "Patch", value: patch)
                }
                if detail.status == .unknown {
                    InfoRow(label: "Status", value: detail.status.displayName)
                }
            }
        }
    }
}

// MARK: - One map

/// How one map went, and the ways further into it.
private struct MapTray: View {
    let board: MatchBoard
    let game: V3Game
    let onReplay: (V3Game) -> Void
    let onPlayers: (V3Game) -> Void

    @Environment(\.trayNavigator) private var navigator
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        let state = board.state(of: game)
        let sides = game.sideScores
        VStack(spacing: 22) {
            MapPicture(mapName: game.mapName, cornerRadius: Radius.medium)
                .frame(height: 104)

            HStack(spacing: 12) {
                teamName(0)
                HStack(spacing: 8) {
                    if state == .live { LiveDot() }
                    ScorePair(
                        first: game.score.team1,
                        second: game.score.team2,
                        loser: board.winner(of: game).map { 1 - $0 },
                        spacing: 4
                    )
                    .font(.largeTitle.weight(.bold))
                }
                .layoutPriority(1)
                teamName(1)
            }
            .accessibilityElement(children: .combine)

            if sides.team1.attack != nil || sides.team2.attack != nil {
                VStack(spacing: 16) {
                    versus("Rounds won on attack", sides.team1.attack, sides.team2.attack)
                    versus("Rounds won on defence", sides.team1.defense, sides.team2.defense)
                    if sides.team1.overtime != nil || sides.team2.overtime != nil {
                        versus("Overtime", sides.team1.overtime, sides.team2.overtime)
                    }
                }
            }

            InfoList {
                if let picker = game.pick?.team?.name.nilIfBlank {
                    InfoRow(label: "Picked by", value: picker)
                } else if board.isDecider(game) {
                    InfoRow(label: "Picked by", value: String(localized: "Nobody, it’s the decider"))
                }
                if let duration = game.duration.nilIfBlank {
                    InfoRow(label: "Length", value: duration)
                }
            }

            VStack(spacing: 10) {
                if game.status == .completed || game.status == .inProgress || state == .live {
                    Button("Round replay") {
                        navigator?.dismiss()
                        onReplay(game)
                    }
                    .buttonStyle(.pill)
                    .accessibilityHint("Shows kills, spike plays and buys for each round of this map")
                }
                if board.gamesWithStats.contains(where: { $0.id == game.id }) {
                    Button("Player stats") {
                        navigator?.dismiss()
                        onPlayers(game)
                    }
                    .buttonStyle(.pillQuiet)
                }
            }
        }
    }

    private func teamName(_ position: Int) -> some View {
        VStack(spacing: 6) {
            TintDot(position: position)
            // Next to a large score only the tag fits without breaking words.
            Text(dynamicTypeSize.isAccessibilitySize ? board.shortName(position) : board.name(position))
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(Color.ink)
                .multilineTextAlignment(.center)
                .lineLimit(3)
                .minimumScaleFactor(0.7)
                .accessibilityLabel(board.name(position))
        }
        .frame(maxWidth: .infinity)
    }

    private func versus(_ label: LocalizedStringResource, _ first: Int?, _ second: Int?) -> some View {
        VersusRow(
            label: String(localized: label),
            first: first,
            second: second,
            firstName: board.name(0),
            secondName: board.name(1)
        )
    }
}

// MARK: - Veto

/// Who banned and picked what, in order.
private struct VetoTray: View {
    let board: MatchBoard

    var body: some View {
        if let steps = board.veto {
            VStack(spacing: 0) {
                ForEach(Array(steps.enumerated()), id: \.offset) { _, step in
                    ListRow(title: step.map, subtitle: subtitle(step)) {
                        MapThumb(mapName: step.map, isDimmed: step.action == .ban)
                    } trailing: {
                        switch step.action {
                        case .ban: Text("Ban").foregroundStyle(Color.inkSoft)
                        case .pick: Text("Pick").foregroundStyle(MatchTint.color(board.position(ofTag: step.teamTag)))
                        case .remains: Text("Decider")
                        }
                    }
                }
            }
        } else {
            Text(board.detail.mapVetos ?? "")
                .font(.callout)
                .foregroundStyle(Color.ink)
                .textSelection(.enabled)
        }
    }

    private func subtitle(_ step: MapVetoStep) -> String {
        guard step.action != .remains else { return String(localized: "Left over") }
        return board.position(ofTag: step.teamTag).map(board.name) ?? step.teamTag ?? ""
    }
}
