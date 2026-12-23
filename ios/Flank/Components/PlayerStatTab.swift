//
//  PlayerStatTab.swift
//  Flank
//
//  Created by Patryk Radziszewski on 11/02/2025.
//

import SwiftUI

/// A player on the stats board: the agent they play most, who they are, their rating.
struct PlayerStatTab: View {
    let stat: PlayerStats
    let showDetails: () -> Void

    var body: some View {
        Button(action: showDetails) {
            ListRow(title: stat.player, subtitle: stat.team) {
                AgentMark(agent: stat.agents.first)
            } trailing: {
                Text(stat.rating.nilIfBlank ?? "–")
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(stat.accessibilitySummary)
        }
        .buttonStyle(PressableStyle(.row))
        .accessibilityHint("Shows all their stats")
    }
}

/// Everything VLR.GG lists for a player on the stats board, and the way to their page
/// when they have one.
struct PlayerStatTray: View {
    let stat: PlayerStats
    let openProfile: (PlayerProfileLink) -> Void

    @Environment(\.trayNavigator) private var tray

    var body: some View {
        VStack(alignment: .leading, spacing: 24) {
            HStack(spacing: 12) {
                Text(stat.team ?? String(localized: "No team"))
                    .font(.body.weight(.medium))
                    .foregroundStyle(Color.inkSoft)
                Spacer(minLength: 0)
                HStack(spacing: 6) {
                    ForEach(stat.agents, id: \.self) { AgentMark(agent: $0, size: 36) }
                }
                .accessibilityElement()
                .accessibilityLabel("Plays \(stat.agents.map(AgentMark.displayName).formatted())")
            }

            StatGrid {
                StatTile(value: value(stat.rating), label: "Rating")
                StatTile(value: value(stat.kill_deaths), label: "K/D")
                StatTile(value: value(stat.average_combat_score), label: "Combat score")
            }

            InfoList {
                InfoRow(label: "Damage per round", value: value(stat.average_damage_per_round))
                InfoRow(label: "Headshots", value: value(stat.headshot_percentage))
                InfoRow(label: "Clutches won", value: value(stat.clutch_success_percentage))
                InfoRow(label: "KAST", value: value(stat.kill_assists_survived_traded))
                InfoRow(label: "Kills per round", value: value(stat.kills_per_round))
                InfoRow(label: "Assists per round", value: value(stat.assists_per_round))
                InfoRow(label: "First kills per round", value: value(stat.first_kills_per_round))
                InfoRow(label: "First deaths per round", value: value(stat.first_deaths_per_round))
                InfoRow(label: "Rounds played", value: value(stat.rounds_played))
            }

            if let id = stat.player_id.flatMap(Int.init) {
                Button("See player") {
                    tray?.dismiss()
                    openProfile(PlayerProfileLink(id: id, name: stat.player))
                }
                .buttonStyle(.pill)
            }
        }
        .padding(.top, 4)
    }

    private func value(_ text: String) -> String { text.nilIfBlank ?? "–" }
}

private extension PlayerStats {
    /// VLR.GG writes "N/A" for players without a team.
    var team: String? {
        org.nilIfBlank.flatMap { $0.caseInsensitiveCompare("N/A") == .orderedSame ? nil : $0 }
    }
}

#Preview {
    PlayerStatTab(stat: PlayerStats(
        player: "berryx",
        org: "HVND",
        agents: ["jett", "raze", "neon"],
        rounds_played: "213",
        rating: "1.25",
        average_combat_score: "280.9",
        kill_deaths: "1.38",
        kill_assists_survived_traded: "69%",
        average_damage_per_round: "178.0",
        kills_per_round: "0.99",
        assists_per_round: "0.16",
        first_kills_per_round: "0.18",
        first_deaths_per_round: "0.19",
        headshot_percentage: "26%",
        clutch_success_percentage: "26%"
    )) {}
    .padding(.horizontal, Space.gutter)
}
