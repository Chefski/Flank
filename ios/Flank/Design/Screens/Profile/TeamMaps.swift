//
//  TeamMaps.swift
//  Flank
//

import SwiftUI

/// How a team does on each map: one bar per map, sides and rounds a tap away.
struct TeamMapsView: View {
    let state: TeamSectionState<[V2TeamMapStat]>
    @Binding var range: TeamMapStatsRange
    /// The team's colour, for the bars.
    let accent: Color
    let retry: () -> Void

    @State private var isChoosingRange = false
    @State private var openMap: V2TeamMapStat?

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 12) {
                SelectButton(title: range.title, label: "Period") { isChoosingRange = true }
                Spacer(minLength: 0)
                if case .loaded(let stats) = state, let count = mapCount(stats) {
                    Text("\(count) maps")
                        .font(.subheadline.weight(.medium).monospacedDigit())
                        .foregroundStyle(Color.inkSoft)
                }
            }
            TeamSectionStateView(state: state, failureTitle: "Map stats unavailable", retry: retry) { stats in
                content(stats)
            } skeleton: {
                SkeletonTiles(count: 3)
                SkeletonRows(showsLeading: false)
            }
        }
        .flankTray(isPresented: $isChoosingRange, title: "Period") {
            TeamMapRangeOptions(selection: $range)
        }
        .flankTray(item: $openMap, title: { "\($0.map)" }) { TeamMapTray(stat: $0, accent: accent) }
    }

    private func mapCount(_ stats: [V2TeamMapStat]) -> Int? {
        let count = stats.reduce(0) { $0 + $1.played }
        return count > 0 ? count : nil
    }

    @ViewBuilder
    private func content(_ stats: [V2TeamMapStat]) -> some View {
        let played = stats
            .filter { $0.played > 0 }
            .sorted { lhs, rhs in lhs.played == rhs.played ? lhs.map < rhs.map : lhs.played > rhs.played }
        if played.isEmpty {
            EmptyState(.chart, title: "No maps in this period", message: "Try a longer one.")
        } else {
            summary(played)
            VStack(spacing: 0) {
                ForEach(played, id: \.map) { stat in
                    Button {
                        openMap = stat
                    } label: {
                        TeamMapRow(stat: stat, accent: accent)
                    }
                    .buttonStyle(PressableStyle(.row))
                    .accessibilityHint("Shows attack and defence")
                }
            }
        }
    }

    private func summary(_ stats: [V2TeamMapStat]) -> some View {
        let wins = stats.reduce(0) { $0 + ($1.wins ?? 0) }
        let losses = stats.reduce(0) { $0 + ($1.losses ?? 0) }
        // Ignore one-off picks so a single win doesn't make a map the "best".
        let best = stats
            .filter { $0.played >= 3 }
            .max { ($0.winRate ?? 0) < ($1.winRate ?? 0) }
        return StatGrid {
            StatTile(value: "\(wins)–\(losses)", label: "Record")
            if wins + losses > 0 {
                StatTile(value: TeamMapPercent.text(Double(wins) / Double(wins + losses)), label: "Win rate")
            }
            if let best, best.winRate != nil {
                StatTile(value: best.map, label: "Best map")
            }
        }
    }
}

private struct TeamMapRow: View {
    let stat: V2TeamMapStat
    let accent: Color

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Text(stat.map)
                    .font(ListRowMetrics.titleFont)
                    .foregroundStyle(Color.ink)
                Text("\(stat.wins ?? 0)–\(stat.losses ?? 0)")
                    .font(ListRowMetrics.subtitleFont.monospacedDigit())
                    .foregroundStyle(Color.inkSoft)
                Spacer(minLength: 8)
                if let rate = stat.winRate {
                    Text(TeamMapPercent.text(rate))
                        .font(.body.weight(.semibold).monospacedDigit())
                        .foregroundStyle(Color.ink)
                }
            }
            if let rate = stat.winRate {
                ProgressBar(value: rate, tint: accent, height: 10)
            }
        }
        .padding(.vertical, Space.row)
        .contentShape(.rect)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(accessibilityText)
    }

    private var accessibilityText: String {
        var parts = [
            stat.map,
            String(localized: "\(stat.played) maps played"),
            String(localized: "\(stat.wins ?? 0) wins, \(stat.losses ?? 0) losses")
        ]
        if let rate = stat.winRate { parts.append(String(localized: "\(TeamMapPercent.text(rate)) win rate")) }
        if let attack = stat.attackRoundRate {
            parts.append(String(localized: "attack rounds won \(TeamMapPercent.text(attack))"))
        }
        if let defence = stat.defenseRoundRate {
            parts.append(String(localized: "defence rounds won \(TeamMapPercent.text(defence))"))
        }
        return parts.joined(separator: ", ")
    }
}

/// One map in full: results, then how the team does on each side.
private struct TeamMapTray: View {
    let stat: V2TeamMapStat
    let accent: Color

    var body: some View {
        VStack(alignment: .leading, spacing: 24) {
            StatGrid {
                StatTile(value: "\(stat.played)", label: "Played")
                StatTile(value: "\(stat.wins ?? 0)–\(stat.losses ?? 0)", label: "Record")
                if let rate = stat.winRate { StatTile(value: TeamMapPercent.text(rate), label: "Win rate") }
            }
            if let rate = stat.attackRoundRate {
                side("Attack rounds won", rate: rate, starts: stat.attackFirst)
            }
            if let rate = stat.defenseRoundRate {
                side("Defence rounds won", rate: rate, starts: stat.defenseFirst)
            }
        }
        .padding(.top, 4)
    }

    private func side(_ title: LocalizedStringKey, rate: Double, starts: Int?) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .firstTextBaseline) {
                Text(title)
                    .foregroundStyle(Color.ink)
                Spacer(minLength: 8)
                Text(TeamMapPercent.text(rate))
                    .monospacedDigit()
                    .foregroundStyle(Color.ink)
            }
            .font(.body.weight(.semibold))
            ProgressBar(value: rate, tint: accent)
                .accessibilityHidden(true)
            if let starts, starts > 0 {
                Text("Started on this side \(starts) times")
                    .font(.subheadline)
                    .foregroundStyle(Color.inkSoft)
            }
        }
        .accessibilityElement(children: .combine)
    }
}

private struct TeamMapRangeOptions: View {
    @Binding var selection: TeamMapStatsRange
    @Environment(\.trayNavigator) private var tray

    var body: some View {
        VStack(spacing: 0) {
            ForEach(TeamMapStatsRange.allCases) { range in
                OptionRow(title: range.title, isSelected: range == selection) {
                    selection = range
                    tray?.dismiss()
                }
            }
        }
    }
}
