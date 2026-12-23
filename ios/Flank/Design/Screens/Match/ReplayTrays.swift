//
//  ReplayTrays.swift
//  Flank
//

import SwiftUI

/// What each player bought, one team at a time.
struct ReplayBuys: View {
    let round: ReplayRound
    let teamInfo: ReplayTeamInfo

    @State private var slot = ReplayTeamSlot.team1

    var body: some View {
        let slots = [ReplayTeamSlot.team1, .team2].filter { !round.buys(for: $0).isEmpty }
        let shown = slots.contains(slot) ? slot : slots.first ?? .team1
        VStack(alignment: .leading, spacing: 0) {
            TextTabs(
                selection: Binding(get: { shown }, set: { slot = $0 }),
                items: slots.map { TabItem(verbatim: teamInfo.name($0), value: $0) }
            )
            DirectionalSwitcher(selection: shown, order: slots) { slot in
                team(buys: round.buys(for: slot))
            }
        }
    }

    private func team(buys: [ReplayBuy]) -> some View {
        let spent = buys.compactMap(\.spent).reduce(0, +)
        let left = buys.compactMap(\.credits).reduce(0, +)
        return VStack(alignment: .leading, spacing: 2) {
            Text("Spent \(spent.formatted()), \(left.formatted()) left")
                .font(.subheadline.monospacedDigit())
                .foregroundStyle(Color.inkSoft)
                .padding(.bottom, 4)
            ForEach(Array(buys.enumerated()), id: \.offset) { _, buy in
                ListRow(
                    title: buy.player.nilIfBlank ?? String(localized: "Unknown player"),
                    subtitle: [buy.weapon.nilIfBlank, buy.armor.name].compactMap { $0 }.joined(separator: " · ")
                ) {
                    AgentIcon(agent: buy.agent)
                } trailing: {
                    VStack(alignment: .trailing, spacing: 2) {
                        Text(buy.spent.map { $0.formatted() } ?? "–")
                        if let credits = buy.credits {
                            Text("\(credits.formatted()) left")
                                .font(.footnote.monospacedDigit())
                                .foregroundStyle(Color.inkSoft)
                        }
                    }
                }
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(accessibilityLabel(buy))
            }
        }
    }

    private func accessibilityLabel(_ buy: ReplayBuy) -> String {
        [
            buy.player.nilIfBlank ?? String(localized: "Unknown player"),
            buy.agent.nilIfBlank?.capitalized,
            buy.weapon.nilIfBlank,
            buy.armor.name,
            buy.spent.map { String(localized: "spent \($0) credits") },
            buy.credits.map { String(localized: "\($0) credits left") }
        ]
        .compactMap { $0 }
        .joined(separator: ", ")
    }
}

private extension ReplayArmor {
    var name: String? {
        switch self {
        case .heavy: String(localized: "Heavy shield")
        case .light: String(localized: "Light shield")
        case .regen: String(localized: "Regen shield")
        case .none: String(localized: "No shield")
        case .unknown: nil
        }
    }
}

/// What the marks on the plot mean.
struct ReplayLegend: View {
    let teamInfo: ReplayTeamInfo

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            line(teamInfo.name(.team1)) { PlayerMark(name: nil, agent: nil, color: MatchTint.first) }
            line(teamInfo.name(.team2)) { PlayerMark(name: nil, agent: nil, color: MatchTint.second) }
            line(String(localized: "Where a player died, in their team’s colour")) {
                DeathMark(color: .inkSoft, name: nil)
            }
            line(String(localized: "The spike")) { SpikeMark() }
            line(String(localized: "The shot, from killer to victim")) {
                Path { path in
                    path.move(to: CGPoint(x: 2, y: 15))
                    path.addLine(to: CGPoint(x: 28, y: 15))
                }
                .stroke(Color.inkSoft, style: StrokeStyle(lineWidth: 2, lineCap: .round, dash: [1, 6]))
            }
        }
    }

    private func line(_ text: String, @ViewBuilder mark: () -> some View) -> some View {
        HStack(spacing: 14) {
            mark()
                .frame(width: 30, height: 30)
                .accessibilityHidden(true)
            Text(text)
                .font(.body)
                .foregroundStyle(Color.ink)
        }
        .frame(minHeight: 32)
    }
}
