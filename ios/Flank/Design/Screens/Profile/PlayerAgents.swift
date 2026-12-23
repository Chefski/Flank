//
//  PlayerAgents.swift
//  Flank
//

import SwiftUI

/// The agents a player has used lately, most played first. A tap shows the rest of the
/// numbers for one.
struct PlayerAgentsSection: View {
    let stats: [V2PlayerAgentStat]

    @State private var open: V2PlayerAgentStat?
    private static let limit = 5

    var body: some View {
        ProfileSection(title: "Agents", note: stats.isEmpty ? nil : "Rating, last 90 days") {
            if stats.isEmpty {
                ProfileNothing("No maps in the last 90 days.")
            } else {
                ForEach(stats.prefix(Self.limit), id: \.agent) { stat in
                    Button {
                        open = stat
                    } label: {
                        ListRow(title: AgentMark.displayName(stat.agent), subtitle: stat.share) {
                            AgentMark(agent: stat.agent)
                        } trailing: {
                            Text(stat.rating.nilIfBlank ?? "–")
                        }
                    }
                    .buttonStyle(PressableStyle(.row))
                    .accessibilityHint("Shows more stats")
                }
            }
        }
        .flankTray(item: $open, title: { "\(AgentMark.displayName($0.agent))" }) { stat in
            VStack(alignment: .leading, spacing: 20) {
                HStack(spacing: 14) {
                    AgentMark(agent: stat.agent, size: 56)
                    if let share = stat.share {
                        Text(share)
                            .font(.body.weight(.medium))
                            .foregroundStyle(Color.inkSoft)
                    }
                }
                StatGrid {
                    StatTile(value: stat.rating.nilIfBlank ?? "–", label: "Rating")
                    StatTile(value: stat.killDeathRatio.nilIfBlank ?? "–", label: "K/D")
                    StatTile(value: stat.averageCombatScore.nilIfBlank ?? "–", label: "Combat score")
                    StatTile(value: stat.averageDamagePerRound.nilIfBlank ?? "–", label: "Damage per round")
                }
            }
            .padding(.top, 4)
        }
    }
}

private extension V2PlayerAgentStat {
    var share: String? {
        usagePercent.nilIfBlank.map { String(localized: "\($0) of maps") }
    }
}
