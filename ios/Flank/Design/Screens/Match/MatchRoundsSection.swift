//
//  MatchRoundsSection.swift
//  Flank
//

import SwiftUI

/// One map, round by round.
struct MatchRoundsSection: View {
    let board: MatchBoard
    @Binding var mapID: Int?
    /// Opens the replay at a round.
    let onReplay: (V3Game, Int) -> Void

    var body: some View {
        let games = board.gamesWithRounds
        let game = games.first { $0.id == mapID }
            ?? games.first { $0.id == board.liveGameID }
            ?? games.first
        VStack(alignment: .leading, spacing: 20) {
            if games.count > 1 {
                MapPicker(
                    board: board,
                    games: games,
                    includesAll: false,
                    selection: Binding(get: { game?.id }, set: { mapID = $0 })
                )
            }
            if let game {
                DirectionalSwitcher(selection: game.id, order: games.map(\.id)) { id in
                    if let shown = games.first(where: { $0.id == id }) {
                        RoundBoard(board: board, game: shown, onReplay: { onReplay(shown, $0) })
                    }
                }
            }
        }
        .padding(.horizontal, Space.gutter)
    }
}

/// The map's halves as two lanes, one per team: a round sits in the lane of whoever won
/// it, so who was on top, and when, reads without knowing the colours. The picked round is
/// spelled out above.
private struct RoundBoard: View {
    let board: MatchBoard
    let game: V3Game
    let onReplay: (Int) -> Void

    /// Nil follows the latest round, which matters while the map is live.
    @State private var picked: Int?
    @Namespace private var highlight
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @ScaledMetric(relativeTo: .largeTitle) private var scoreSize: CGFloat = 48

    private static let roundsPerRow = 12

    var body: some View {
        let rounds = game.rounds.sorted { $0.number < $1.number }
        let round = rounds.first { $0.number == picked } ?? rounds.last
        VStack(spacing: 28) {
            if let round {
                headline(round)
            }
            VStack(spacing: 22) {
                ForEach(halves(of: rounds)) { half in
                    lanes(half, selected: round?.number)
                }
            }
            if let round, canReplay {
                Button("Replay round \(round.number)") { onReplay(round.number) }
                    .buttonStyle(.pillQuiet)
                    .accessibilityHint("Opens the round replay")
            }
        }
        .animation(Motion.unless(reduceMotion, Motion.select), value: round?.number)
        .sensoryFeedback(.selection, trigger: picked)
    }

    private var canReplay: Bool {
        game.status == .completed || game.status == .inProgress || board.state(of: game) == .live
    }

    // MARK: Headline

    private func headline(_ round: V3Round) -> some View {
        VStack(spacing: 10) {
            HStack(spacing: 12) {
                team(0)
                ScorePair(first: round.scoreAfter.team1, second: round.scoreAfter.team2, spacing: 4)
                    .font(.allo(fixedSize: min(scoreSize, 72)).weight(.bold))
                    .layoutPriority(1)
                team(1)
            }
            VStack(spacing: 2) {
                Text(outcome(round))
                    .font(.body.weight(.semibold))
                    .foregroundStyle(Color.ink)
                Text([
                    String(localized: "Round \(round.number)"),
                    RoundWinMethod(round: round)?.title
                ].compactMap { $0 }.joined(separator: " · "))
                    .font(.subheadline)
                    .foregroundStyle(Color.inkSoft)
            }
            .multilineTextAlignment(.center)
            .contentTransition(reduceMotion ? .opacity : .numericText(value: Double(round.number)))
        }
        .frame(maxWidth: .infinity)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(accessibilityLabel(round))
    }

    private func team(_ position: Int) -> some View {
        VStack(spacing: 6) {
            TintDot(position: position)
            Text(board.shortName(position))
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(Color.ink)
                .multilineTextAlignment(.center)
                .lineLimit(2)
        }
        .frame(maxWidth: .infinity)
    }

    // MARK: Lanes

    private struct Half: Identifiable {
        let id: Int
        let title: String
        let rounds: [V3Round]
    }

    /// Rounds 1–12, 13–24, then overtime in rows of 12.
    private func halves(of rounds: [V3Round]) -> [Half] {
        let perRow = Self.roundsPerRow
        return Dictionary(grouping: rounds) { max(0, $0.number - 1) / perRow }
            .sorted { $0.key < $1.key }
            .map { index, rounds in
                let title = switch index {
                case 0: String(localized: "First half")
                case 1: String(localized: "Second half")
                default: String(localized: "Overtime")
                }
                return Half(id: index, title: title, rounds: rounds)
            }
    }

    private func lanes(_ half: Half, selected: Int?) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(half.title)
                .font(.subheadline.weight(.medium))
                .foregroundStyle(Color.inkSoft)
                .accessibilityAddTraits(.isHeader)
            HStack(spacing: 0) {
                ForEach(0..<Self.roundsPerRow, id: \.self) { index in
                    if index < half.rounds.count {
                        column(half.rounds[index], isSelected: half.rounds[index].number == selected)
                    } else {
                        Color.clear
                            .frame(maxWidth: .infinity, maxHeight: 1)
                            .accessibilityHidden(true)
                    }
                }
            }
            // Lines the first and last dots up with the page's margins.
            .padding(.horizontal, -3)
        }
    }

    private func column(_ round: V3Round, isSelected: Bool) -> some View {
        let winner = round.winnerPosition
        return Button {
            picked = round.number
        } label: {
            VStack(spacing: 4) {
                ForEach(0..<2, id: \.self) { position in
                    dot(round, isWon: winner == position, position: position)
                }
            }
            .padding(.vertical, 5)
            .frame(maxWidth: .infinity)
            .background {
                if isSelected {
                    Capsule(style: .continuous)
                        .fill(Color.surfaceStrong)
                        .matchedGeometryEffect(id: "selected", in: highlight)
                }
            }
            .contentShape(.rect)
        }
        .buttonStyle(PressableStyle(.card))
        .accessibilityLabel(accessibilityLabel(round))
        .accessibilityAddTraits(isSelected ? .isSelected : [])
    }

    private func dot(_ round: V3Round, isWon: Bool, position: Int) -> some View {
        Circle()
            .fill(isWon ? MatchTint.color(position) : Color.clear)
            .overlay {
                if isWon, let method = RoundWinMethod(round: round) {
                    Image(systemName: method.symbol)
                        .font(.system(size: 11, weight: .bold))
                        .foregroundStyle(Color.onInk)
                } else if !isWon {
                    Circle()
                        .fill(Color.inkFaint)
                        .frame(width: 5, height: 5)
                }
            }
            .aspectRatio(1, contentMode: .fit)
            .frame(maxWidth: 30)
            .padding(.horizontal, 3)
    }

    // MARK: Words

    private func outcome(_ round: V3Round) -> String {
        guard let position = round.winnerPosition else { return String(localized: "Winner unknown") }
        let name = board.name(position)
        return switch round.side {
        case .attack: String(localized: "\(name) won on attack")
        case .defense: String(localized: "\(name) won on defence")
        case .unknown: String(localized: "\(name) won")
        }
    }

    private func accessibilityLabel(_ round: V3Round) -> String {
        [
            String(localized: "Round \(round.number)"),
            outcome(round),
            RoundWinMethod(round: round)?.title,
            round.scoreAfter.team1.flatMap { first in
                round.scoreAfter.team2.map { String(localized: "score \(first) to \($0)") }
            }
        ]
        .compactMap { $0 }
        .joined(separator: ", ")
    }
}

private extension V3Round {
    var winnerPosition: Int? {
        switch winner {
        case .team1: 0
        case .team2: 1
        case .unknown: nil
        }
    }
}

/// How a round was won, from the API's `method_code` (or its `method` text), or from the
/// replay's words for it ("Spike defused").
enum RoundWinMethod: Equatable {
    case elimination
    case defuse
    case detonation
    case time
    case other(String)

    init?(round: V3Round) {
        self.init(round.methodCode ?? round.method)
    }

    init?(_ text: String?) {
        guard let raw = text.nilIfBlank?.lowercased().replacingOccurrences(of: " ", with: "_") else { return nil }
        switch raw {
        case "elim", "elimination", "eliminated":
            self = .elimination
        case "defuse", "spike_defused", "defused":
            self = .defuse
        case "boom", "spike_exploded", "spike_detonated", "detonate", "detonated", "exploded":
            self = .detonation
        case "time", "time_expired", "timeout":
            self = .time
        default:
            self = .other(raw)
        }
    }

    var title: String {
        switch self {
        case .elimination: String(localized: "Elimination")
        case .defuse: String(localized: "Spike defused")
        case .detonation: String(localized: "Spike detonated")
        case .time: String(localized: "Time ran out")
        case .other(let raw):
            (raw.prefix(1).uppercased() + raw.dropFirst()).replacingOccurrences(of: "_", with: " ")
        }
    }

    var symbol: String {
        switch self {
        case .elimination: "xmark"
        case .defuse: "scissors"
        case .detonation: "flame.fill"
        case .time: "clock.fill"
        case .other: "circle.fill"
        }
    }
}
