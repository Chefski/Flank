//
//  MatchHistorySection.swift
//  Flank
//

import SwiftUI

/// Earlier meetings: the tally first, then a row for each with the winner's logo.
struct MatchHistorySection: View {
    let board: MatchBoard

    private struct Meeting: Identifiable {
        let match: V3HeadToHead
        /// Scores in this match's team order. Nil when the two teams can't be told apart,
        /// which is the case for the entries of a match whose opponent isn't known yet.
        let score: (first: Int?, second: Int?)?
        /// 0 or 1, in this match's team order.
        let winner: Int?

        var id: Int { match.id }
    }

    var body: some View {
        let meetings = board.detail.headToHead.map(meeting)
        let isComparable = !meetings.isEmpty && meetings.allSatisfy { $0.score != nil }
        VStack(alignment: .leading, spacing: 20) {
            if isComparable {
                VStack(spacing: 14) {
                    VersusRow(
                        label: String(localized: "Past meetings won"),
                        first: meetings.count { $0.winner == 0 },
                        second: meetings.count { $0.winner == 1 },
                        firstName: board.name(0),
                        secondName: board.name(1)
                    )
                    HStack(alignment: .firstTextBaseline, spacing: 20) {
                        Text(board.name(0))
                            .frame(maxWidth: .infinity, alignment: .leading)
                        Text(board.name(1))
                            .multilineTextAlignment(.trailing)
                            .frame(maxWidth: .infinity, alignment: .trailing)
                    }
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(Color.ink)
                    .accessibilityHidden(true)
                }
            } else {
                SectionTitle("Earlier results")
            }
            VStack(spacing: 0) {
                ForEach(meetings) { meeting in
                    NavigationLink {
                        MatchDetailView(matchID: meeting.match.id, fallbackURL: meeting.match.url)
                    } label: {
                        row(meeting, isComparable: isComparable)
                    }
                    .buttonStyle(PressableStyle(.row))
                    .accessibilityLabel(accessibilityLabel(meeting.match))
                    .accessibilityHint("Opens the match")
                }
            }
        }
        .padding(.horizontal, Space.gutter)
    }

    @ViewBuilder
    private func row(_ meeting: Meeting, isComparable: Bool) -> some View {
        let match = meeting.match
        let date = Self.date(match.dateText)
        if isComparable, let score = meeting.score {
            ListRow(
                title: EventNameFormatter.cardName(match.eventName.nilIfBlank ?? String(localized: "Match")),
                subtitle: [date, match.eventSeries.nilIfBlank].compactMap { $0 }.joined(separator: " · ")
            ) {
                let winner = meeting.winner.flatMap(board.team)
                TeamMark(image: winner?.image ?? .emptyValue, name: winner?.name, size: 44)
            } trailing: {
                ScorePair(first: score.first, second: score.second, loser: meeting.winner.map { 1 - $0 })
                    .font(.title3.weight(.bold))
            }
        } else {
            ListRow(
                title: match.teams.map(\.name).joined(separator: String(localized: " vs ")),
                subtitle: [date, match.eventName.nilIfBlank, match.eventSeries.nilIfBlank]
                    .compactMap { $0 }.joined(separator: " · "),
                trailing: {
                    ScorePair(first: match.score.team1, second: match.score.team2)
                        .font(.title3.weight(.bold))
                }
            )
        }
    }

    private func meeting(_ match: V3HeadToHead) -> Meeting {
        let positions = match.teams.prefix(2).map(position)
        // One team can go by an old name; with both sides of this match known, the other
        // one still settles who is who.
        let areKnown = [0, 1].allSatisfy { !TeamLogoLookup.isUndecided(board.team($0)?.name) }
        let isFlipped: Bool? = switch (positions.first ?? nil, positions.dropFirst().first ?? nil) {
        case (0, 1): false
        case (1, 0): true
        case (0, nil), (nil, 1): areKnown ? false : nil
        case (1, nil), (nil, 0): areKnown ? true : nil
        default: nil
        }
        guard let isFlipped else { return Meeting(match: match, score: nil, winner: nil) }
        let (one, two) = (match.score.team1, match.score.team2)
        let score = isFlipped ? (first: two, second: one) : (first: one, second: two)
        let winner: Int? = if let first = score.first, let second = score.second, first != second {
            first > second ? 0 : 1
        } else {
            nil
        }
        return Meeting(match: match, score: score, winner: winner)
    }

    private func position(_ team: V3TeamRef) -> Int? {
        [0, 1].first { position in
            guard let candidate = board.team(position),
                  !TeamLogoLookup.isUndecided(candidate.name), !TeamLogoLookup.isUndecided(team.name) else { return false }
            if let id = team.id, let candidateID = candidate.id { return id == candidateID }
            return candidate.name.compare(team.name, options: [.caseInsensitive, .diacriticInsensitive]) == .orderedSame
        }
    }

    private func accessibilityLabel(_ match: V3HeadToHead) -> String {
        let teams = match.teams.map(\.name).joined(separator: String(localized: " versus "))
        let first = match.score.team1.map(String.init) ?? String(localized: "unavailable")
        let second = match.score.team2.map(String.init) ?? String(localized: "unavailable")
        return [teams, String(localized: "score \(first) to \(second)"), match.eventName, match.eventSeries, Self.date(match.dateText)]
            .compactMap(\.nilIfBlank)
            .joined(separator: ", ")
    }

    /// VLR.GG sends "2026/07/01"; shown as "1 Jul 2026" in the user's locale.
    private static func date(_ text: String?) -> String? {
        guard let text = text.nilIfBlank else { return nil }
        guard let date = parser.date(from: text) else { return text }
        return date.formatted(.dateTime.day().month(.abbreviated).year())
    }

    private static let parser: DateFormatter = {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        // Local time zone, so the formatted day matches the one VLR.GG printed.
        formatter.dateFormat = "yyyy/MM/dd"
        return formatter
    }()
}
