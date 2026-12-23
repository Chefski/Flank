//
//  MatchEconomySection.swift
//  Flank
//

import SwiftUI

/// What each team did with its money: for every kind of buy, how many of those rounds it
/// won.
struct MatchEconomySection: View {
    let board: MatchBoard
    @Binding var mapID: Int?

    var body: some View {
        let games = board.gamesWithEconomy
        let game = games.first { $0.id == mapID } ?? (games.count == 1 ? games.first : nil)
        VStack(alignment: .leading, spacing: 20) {
            if games.count > 1 {
                MapPicker(
                    board: board,
                    games: games,
                    selection: Binding(get: { game?.id }, set: { mapID = $0 })
                )
            }
            DirectionalSwitcher(selection: game?.id, order: [nil] + games.map(\.id)) { id in
                EconomyTable(board: board, kinds: BuyKind.all(from: rows(for: id, in: games)))
            }
        }
        .padding(.horizontal, Space.gutter)
    }

    /// The match's own totals are only the first map's, so all maps are added up here and
    /// the totals used just when there is nothing per map.
    private func rows(for id: Int?, in games: [V3Game]) -> [[V3EconomyRow]] {
        let tables = games.isEmpty
            ? [board.detail.economy]
            : games.filter { id == nil || $0.id == id }.map(\.economy)
        return [0, 1].map { position in
            tables.compactMap { board.economyRow(of: position, in: $0) }
        }
    }
}

extension MatchBoard {
    /// A team's row, found by its id, or else by its place in the table. A row that is
    /// known to be the other team's never stands in for a missing one.
    func economyRow(of position: Int, in table: [V3EconomyRow]) -> V3EconomyRow? {
        func isRow(_ row: V3EconomyRow, of position: Int) -> Bool {
            row.teamID != nil && row.teamID == team(position)?.id
        }
        return table.first { isRow($0, of: position) }
            ?? table.dropFirst(position).first.flatMap { isRow($0, of: 1 - position) ? nil : $0 }
    }
}

private struct BuyKind: Identifiable {
    struct Side {
        var rounds: Int?
        let wins: Int?
    }

    let id: String
    let title: LocalizedStringKey
    let sides: [Side]

    /// - Parameter rows: Each team's rows, one per map.
    static func all(from rows: [[V3EconomyRow]]) -> [BuyKind] {
        func sum(_ values: [Int?]) -> Int? {
            let known = values.compactMap { $0 }
            return known.isEmpty ? nil : known.reduce(0, +)
        }
        func kind(_ id: String, _ title: LocalizedStringKey, _ bucket: (V3EconomyRow) -> V3EconomyBucket) -> BuyKind {
            BuyKind(id: id, title: title, sides: rows.map { team in
                Side(rounds: sum(team.map { bucket($0).rounds }), wins: sum(team.map { bucket($0).wins }))
            })
        }
        // Somebody wins every pistol round, so together the teams' wins are all of them.
        let pistols = rows.map { team in sum(team.map(\.pistolWins)) }
        let played = pistols.allSatisfy { $0 != nil } ? sum(pistols) : nil
        return [
            BuyKind(id: "pistol", title: "Pistol rounds", sides: pistols.map { Side(rounds: played, wins: $0) }),
            kind("full", "Full buys", \.full),
            kind("medium", "Medium buys", \.medium),
            kind("low", "Low buys", \.low),
            kind("eco", "Eco rounds", \.eco)
        ]
        .filter { kind in kind.sides.contains { $0.rounds ?? 0 > 0 || $0.wins ?? 0 > 0 } }
    }
}

private struct EconomyTable: View {
    let board: MatchBoard
    let kinds: [BuyKind]

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    /// Fits "17 of 29", so the bars of every kind are equally long and can be compared.
    @ScaledMetric(relativeTo: .subheadline) private var valueWidth: CGFloat = 62

    var body: some View {
        VStack(alignment: .leading, spacing: 28) {
            Text("Rounds won, by how much was spent on them")
                .font(.subheadline)
                .foregroundStyle(Color.inkSoft)
                .fixedSize(horizontal: false, vertical: true)
            ForEach(kinds) { kind in
                VStack(alignment: .leading, spacing: 12) {
                    Text(kind.title)
                        .font(.body.weight(.bold))
                        .foregroundStyle(Color.ink)
                        .accessibilityAddTraits(.isHeader)
                    Grid(horizontalSpacing: 12, verticalSpacing: 10) {
                        ForEach(kind.sides.indices, id: \.self) { position in
                            line(kind.sides[position], position: position)
                        }
                    }
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    @ViewBuilder
    private func line(_ side: BuyKind.Side, position: Int) -> some View {
        let name = Text(board.shortName(position))
            .font(.subheadline.weight(.medium))
            .foregroundStyle(Color.ink)
        let bar = ProgressBar(
            value: side.rounds.map { Double(side.wins ?? 0) / Double(max($0, 1)) } ?? 0,
            tint: MatchTint.color(position)
        )
        let value = Text(words(side))
            .font(.subheadline.weight(.semibold).monospacedDigit())
            .foregroundStyle(side.rounds ?? 0 > 0 ? Color.ink : Color.inkSoft)

        // Its own children are hidden, so VoiceOver reads the pair as one sentence.
        if dynamicTypeSize.isAccessibilitySize {
            GridRow {
                VStack(alignment: .leading, spacing: 6) {
                    HStack(alignment: .firstTextBaseline) {
                        name
                        Spacer(minLength: 12)
                        value
                    }
                    bar
                }
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(board.name(position))
                .accessibilityValue(words(side))
            }
        } else {
            GridRow {
                name
                    .lineLimit(1)
                    .frame(maxWidth: 110, alignment: .leading)
                    .fixedSize(horizontal: true, vertical: false)
                    .gridColumnAlignment(.leading)
                    .accessibilityLabel("\(board.name(position)), \(words(side))")
                bar.accessibilityHidden(true)
                value
                    .frame(minWidth: valueWidth, alignment: .trailing)
                    .accessibilityHidden(true)
            }
        }
    }

    private func words(_ side: BuyKind.Side) -> String {
        guard let rounds = side.rounds else {
            return side.wins.map { String(localized: "\($0) won") } ?? String(localized: "Unknown")
        }
        guard rounds > 0 else { return String(localized: "None") }
        return String(localized: "\(side.wins ?? 0) of \(rounds)")
    }
}
