//
//  EventBracket.swift
//  Flank
//

import SwiftUI

/// Brackets that are played in the same rounds, such as the four little brackets of a
/// group stage. They share one round picker.
struct EventBracketBlock: Identifiable {
    struct Round {
        let title: String
        let matches: [V3EventMatch]
    }

    /// An upper bracket together with the lower one its losers drop into.
    struct Bracket: Identifiable {
        let id: Int
        /// Counts all brackets of the stage; the API doesn't name them.
        let number: Int
        let rounds: [Round]
    }

    let id: Int
    let roundTitles: [String]
    let brackets: [Bracket]
    /// Whether the stage has other brackets, so that each needs its number.
    let isNumbered: Bool

    static func blocks(of brackets: [V3EventBracket]) -> [EventBracketBlock] {
        var units: [[V3EventBracket]] = []
        for bracket in brackets where bracket.rounds.contains(where: { !$0.matches.isEmpty }) {
            let type = bracket.type.lowercased()
            let startsNew = ["upper", "main", ""].contains(type)
                || units.last?.contains { $0.type.lowercased() == type } != false
            if startsNew {
                units.append([bracket])
            } else {
                units[units.count - 1].append(bracket)
            }
        }

        var blocks: [EventBracketBlock] = []
        for (index, unit) in units.enumerated() {
            let bracket = Bracket(id: index, number: index + 1, rounds: rounds(of: unit))
            let titles = bracket.rounds.map(\.title)
            if let match = blocks.firstIndex(where: { $0.roundTitles == titles }) {
                blocks[match] = EventBracketBlock(
                    id: blocks[match].id,
                    roundTitles: titles,
                    brackets: blocks[match].brackets + [bracket],
                    isNumbered: true
                )
            } else {
                blocks.append(EventBracketBlock(
                    id: index, roundTitles: titles, brackets: [bracket], isNumbered: units.count > 1
                ))
            }
        }
        return blocks
    }

    /// Every round in the order it is reached: the grand final hangs off the upper
    /// bracket in the data, but is played after the lower one.
    private static func rounds(of unit: [V3EventBracket]) -> [Round] {
        let all = unit.flatMap { bracket in
            bracket.rounds.filter { !$0.matches.isEmpty }.map { (type: bracket.type, round: $0) }
        }
        let names = all.map { $0.round.name.lowercased() }
        var rounds: [Round] = []
        var finals: [Round] = []
        for (type, round) in all {
            let isAmbiguous = names.filter { $0 == round.name.lowercased() }.count > 1
            let title = isAmbiguous && !type.isEmpty ? "\(type.capitalized): \(round.name)" : round.name
            let isFinal = round.name.localizedCaseInsensitiveContains("grand final")
            if isFinal {
                finals.append(Round(title: title, matches: round.matches))
            } else {
                rounds.append(Round(title: title, matches: round.matches))
            }
        }
        return rounds + finals
    }

    /// The round to open on: the one the event has got to, or the last once it is over.
    var currentRound: Int {
        var next: (round: Int, date: Date?)?
        for index in roundTitles.indices {
            for match in brackets.flatMap({ $0.rounds[index].matches }) where !match.isDecided {
                guard let current = next else {
                    next = (index, match.startsAt)
                    continue
                }
                if let date = match.startsAt, current.date.map({ date < $0 }) ?? true {
                    next = (index, date)
                }
            }
        }
        return next?.round ?? max(roundTitles.count - 1, 0)
    }
}

private extension V3EventMatch {
    var isDecided: Bool { teams.contains { $0.isWinner } }
}

/// One round at a time, because a whole bracket never fits a phone.
struct EventBracketView: View {
    let block: EventBracketBlock

    @State private var round: Int

    init(block: EventBracketBlock) {
        self.block = block
        _round = State(initialValue: block.currentRound)
    }

    /// A refresh can bring a shorter bracket.
    private var shownRound: Int {
        min(round, max(block.roundTitles.count - 1, 0))
    }

    private struct Round: Identifiable {
        let id: Int
        let title: String
    }

    private var rounds: [Round] {
        block.roundTitles.enumerated().map { Round(id: $0, title: $1) }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            SectionTitle(title)
                .padding(.horizontal, Space.gutter)
                .padding(.bottom, 10)

            if block.roundTitles.count > 1 {
                ChipPicker(
                    "Round",
                    options: rounds,
                    selection: Binding(get: { shownRound }, set: { round = $0 })
                ) {
                    Text(verbatim: $0.title)
                }
                .padding(.bottom, 6)
            }

            DirectionalSwitcher(selection: shownRound, order: Array(block.roundTitles.indices)) { round in
                VStack(alignment: .leading, spacing: 0) {
                    ForEach(block.brackets) { bracket in
                        if block.brackets.count > 1 {
                            Text("Bracket \(bracket.number)")
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(Color.inkSoft)
                                .padding(.top, 14)
                                .accessibilityAddTraits(.isHeader)
                        }
                        ForEach(bracket.rounds[round].matches) { match in
                            EventBracketRow(match: match)
                        }
                    }
                }
                .padding(.horizontal, Space.gutter)
            }
        }
    }

    private var title: LocalizedStringKey {
        if block.brackets.count > 1 { return "Brackets" }
        guard block.isNumbered, let number = block.brackets.first?.number else { return "Bracket" }
        return "Bracket \(number)"
    }
}

/// A bracket match in the shape of every other match, with its day on the grey line.
private struct EventBracketRow: View {
    let match: V3EventMatch

    var body: some View {
        let facts = MatchFacts(match)
        NavigationLink {
            MatchDetailView(matchID: match.id, fallbackURL: match.url)
        } label: {
            // Brackets are hidden as a whole, so one that is on screen was asked for.
            MatchRowLabel(facts: facts, note: note(facts), showsResult: true)
        }
        .buttonStyle(PressableStyle(.row))
        .accessibilityHint("Opens the match")
    }

    private func note(_ facts: MatchFacts) -> String {
        if facts.status == .live { return String(localized: "Live") }
        if let startsAt = match.startsAt { return MatchDay.title(for: startsAt) }
        return match.statusText.nilIfBlank ?? match.dateText.nilIfBlank ?? String(localized: "Date to be decided")
    }
}

private extension MatchFacts {
    /// Bracket entries carry no status, so it is read from the scores.
    init(_ match: V3EventMatch) {
        let status: V3MatchStatus = if match.isDecided {
            .completed
        } else if match.statusText?.localizedCaseInsensitiveContains("live") == true {
            .live
        } else if match.teams.contains(where: { $0.score != nil }) {
            .unknown
        } else {
            .scheduled
        }
        self.init(
            matchID: match.id,
            status: status,
            startsAt: match.startsAt,
            teams: match.teams,
            event: V3EventRef(
                id: nil, name: "", stage: nil, stageSlug: nil, series: match.series, url: nil, image: .emptyValue
            ),
            format: match.format.nilIfBlank
        )
    }
}
