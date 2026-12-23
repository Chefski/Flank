//
//  EventStatsTab.swift
//  Flank
//

import SwiftUI

enum EventStatSort: String, CaseIterable, Identifiable {
    case rating
    case averageCombatScore
    case killDeathRatio
    case averageDamagePerRound
    case kast
    case kills

    var id: Self { self }

    var title: LocalizedStringKey {
        switch self {
        case .rating: "Rating"
        case .averageCombatScore: "ACS"
        case .killDeathRatio: "K/D"
        case .averageDamagePerRound: "ADR"
        case .kast: "KAST"
        case .kills: "Kills"
        }
    }

    /// The abbreviation spelled out, for the tray where one is chosen.
    var explanation: LocalizedStringKey? {
        switch self {
        case .rating, .kills: nil
        case .averageCombatScore: "Average combat score"
        case .killDeathRatio: "Kills per death"
        case .averageDamagePerRound: "Average damage per round"
        case .kast: "Rounds with a kill, assist, survival or trade"
        }
    }

    /// Plain-text abbreviation for joined accessibility labels.
    var label: String {
        switch self {
        case .rating: String(localized: "Rating")
        case .averageCombatScore: "ACS"
        case .killDeathRatio: "K/D"
        case .averageDamagePerRound: "ADR"
        case .kast: "KAST"
        case .kills: String(localized: "Kills")
        }
    }

    func value(_ stats: V3EventPlayerStats) -> Double? {
        switch self {
        case .rating: stats.rating
        case .averageCombatScore: stats.averageCombatScore
        case .killDeathRatio: stats.killDeathRatio
        case .averageDamagePerRound: stats.averageDamagePerRound
        case .kast: stats.kastPercent
        case .kills: stats.kills.map(Double.init)
        }
    }

    func formatted(_ stats: V3EventPlayerStats) -> String {
        guard let value = value(stats) else { return "–" }
        switch self {
        case .rating, .killDeathRatio:
            return value.formatted(.number.precision(.fractionLength(2)))
        case .averageCombatScore, .kills:
            return value.formatted(.number.precision(.fractionLength(0)))
        case .averageDamagePerRound:
            return value.formatted(.number.precision(.fractionLength(1)))
        case .kast:
            return "\(value.formatted(.number.precision(.fractionLength(0))))%"
        }
    }
}

/// The event's players by one stat at a time. A tap shows a player's other numbers.
struct EventStatsTab: View {
    let players: [V3EventPlayerStats]
    let state: ListLoadState
    let sort: EventStatSort
    let pickSort: () -> Void
    let open: (V3EventPlayerStats) -> Void
    let retry: () -> Void

    private var sortedPlayers: [V3EventPlayerStats] {
        players.sorted { lhs, rhs in
            switch (sort.value(lhs), sort.value(rhs)) {
            case let (left?, right?): left > right
            case (.some, nil): true
            case (nil, _): false
            }
        }
    }

    var body: some View {
        LazyVStack(alignment: .leading, spacing: 0) {
            if case .showingSaved(let message, let isOffline) = state {
                SavedDataNotice(
                    offlineText: "Offline. Showing saved stats.",
                    failedText: "Couldn’t refresh. Showing saved stats.",
                    message: message,
                    isOffline: isOffline
                )
                .padding(.bottom, 16)
            }

            if players.isEmpty {
                switch state {
                case .idle, .loading:
                    SkeletonRows(count: 6, showsLeading: false)
                case .failed(let message, let retryable):
                    FailureState(title: "Stats unavailable", message: message, retryable: retryable, retry: retry)
                case .empty, .loaded, .showingSaved:
                    EmptyState(
                        .chart,
                        title: "No player stats yet",
                        message: "Stats appear once matches in this event have been played."
                    )
                }
            } else {
                SectionTitle("\(players.count) players") {
                    SelectButton(title: sort.title, label: "Sort by", action: pickSort)
                }
                ForEach(Array(sortedPlayers.enumerated()), id: \.element.id) { index, player in
                    Button { open(player) } label: {
                        EventPlayerRow(rank: index + 1, stats: player, sort: sort)
                    }
                    .buttonStyle(PressableStyle(.row))
                    .accessibilityLabel(accessibilityLabel(player, rank: index + 1))
                    .accessibilityHint("Shows all stats")
                }
            }
        }
        .padding(.horizontal, Space.gutter)
    }

    private func accessibilityLabel(_ stats: V3EventPlayerStats, rank: Int) -> String {
        var parts = ["\(rank)", stats.player.name]
        if let organization = stats.organization.nilIfBlank { parts.append(organization) }
        for option in EventStatSort.allCases where option.value(stats) != nil {
            parts.append("\(option.label) \(option.formatted(stats))")
        }
        return parts.joined(separator: ", ")
    }
}

private struct EventPlayerRow: View {
    let rank: Int
    let stats: V3EventPlayerStats
    let sort: EventStatSort

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        ListRow(title: stats.player.name, subtitle: subtitle) {
            Text("\(rank)")
                .font(.body.weight(.semibold).monospacedDigit())
                .foregroundStyle(Color.inkSoft)
                .lineLimit(1)
                .minimumScaleFactor(0.6)
                .frame(width: ListRowMetrics.visual, height: ListRowMetrics.visual)
                .background(Color.surface, in: .circle)
        } trailing: {
            Text(sort.formatted(stats))
                .font(.title3.weight(.bold).monospacedDigit())
                .contentTransition(reduceMotion ? .opacity : .numericText())
        }
    }

    private var subtitle: String? {
        [stats.organization.nilIfBlank, countryFlag(stats.countryCode)]
            .compactMap { $0 }
            .joined(separator: "  ")
    }
}

/// The tray behind a player: everything VLR.GG counts, the headline numbers first.
struct EventPlayerFacts: View {
    let stats: V3EventPlayerStats
    let open: (EventRoute) -> Void

    var body: some View {
        VStack(spacing: 24) {
            StatGrid {
                ForEach(EventStatSort.allCases) { option in
                    if option.value(stats) != nil {
                        StatTile(value: option.formatted(stats), label: option.title)
                    }
                }
            }
            InfoList {
                if let team = stats.organization.nilIfBlank {
                    InfoRow(label: "Team", value: team)
                }
                if let maps = stats.mapsPlayed {
                    InfoRow(label: "Maps played", value: maps.formatted())
                }
                if let deaths = stats.deaths, let assists = stats.assists {
                    InfoRow(label: "Deaths and assists", value: "\(deaths) / \(assists)")
                }
                if let kills = stats.firstKills, let deaths = stats.firstDeaths {
                    InfoRow(label: "First kills and deaths", value: "\(kills) / \(deaths)")
                }
                if let headshots = stats.headshotPercent {
                    InfoRow(label: "Headshots", value: Self.percent(headshots))
                }
                if let clutches = stats.clutchSuccessPercent {
                    InfoRow(label: "Clutches won", value: Self.percent(clutches))
                }
                if let agents = agents {
                    InfoRow(label: "Agents", value: agents)
                }
            }
            if let playerID = stats.player.id {
                Button("Open player") {
                    open(.player(id: playerID, name: stats.player.name))
                }
                .buttonStyle(.pill)
            }
        }
        .padding(.top, 4)
    }

    private var agents: String? {
        stats.agents.map(\.agent.capitalized).joined(separator: ", ").nilIfBlank
    }

    private static func percent(_ value: Double) -> String {
        "\(value.formatted(.number.precision(.fractionLength(0))))%"
    }
}
