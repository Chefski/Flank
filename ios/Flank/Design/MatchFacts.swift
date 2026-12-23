//
//  MatchFacts.swift
//  Flank
//

import SwiftUI

/// What a row or card needs to know about a match, whichever payload it came from, and
/// how to say it.
struct MatchFacts: Equatable, Sendable {
    let matchID: Int
    let status: V3MatchStatus
    let startsAt: Date?
    /// False when `startsAt` is only good for its day.
    let hasStartTime: Bool
    private(set) var teams: [V3TeamRef]
    let event: V3EventRef
    /// The map being played, "Lotus", or whatever progress the list reports.
    private(set) var currentMap: String?
    /// "Bo3" as the API writes it.
    let format: String?
    /// The result was taken out because it would be a spoiler; see `SpoilerGuard`.
    private(set) var isResultHidden = false

    init(_ match: V3Match) {
        matchID = match.id
        status = match.status
        startsAt = match.scheduledAt
        hasStartTime = match.hasStartTime
        teams = match.teams
        event = match.event
        // Live lists sometimes say more than "LIVE" here, such as the map.
        let progress = match.statusText.nilIfBlank
        currentMap = match.status == .live && progress?.caseInsensitiveCompare("live") != .orderedSame ? progress : nil
        format = nil
    }

    init(_ detail: V3MatchDetail) {
        matchID = detail.id
        status = detail.status
        startsAt = detail.startsAt
        hasStartTime = detail.startsAt != nil
        teams = detail.teams
        event = detail.event
        let game = detail.status == .live ? detail.games.first { $0.status == .inProgress } : nil
        currentMap = game.map { $0.mapName.nilIfBlank ?? String(localized: "Map \($0.number)") }
        format = detail.format.nilIfBlank
    }

    /// For payloads that are neither, such as the matches inside a bracket.
    init(
        matchID: Int, status: V3MatchStatus, startsAt: Date?, teams: [V3TeamRef], event: V3EventRef, format: String?
    ) {
        self.matchID = matchID
        self.status = status
        self.startsAt = startsAt
        hasStartTime = startsAt != nil
        self.teams = teams
        self.event = event
        currentMap = nil
        self.format = format
    }

    /// Everything but how it went. The map being played goes too: a third map says the
    /// first two were split.
    var withoutResult: MatchFacts {
        var facts = self
        facts.teams = teams.map(\.withoutResult)
        facts.currentMap = nil
        facts.isResultHidden = true
        return facts
    }

    var first: V3TeamRef? { teams.first }
    var second: V3TeamRef? { teams.dropFirst().first }

    var hasScore: Bool {
        status != .scheduled && (first?.score != nil || second?.score != nil)
    }

    /// The side that lost, when the API marks exactly one side as the winner.
    var loser: Int? {
        guard status == .completed else { return nil }
        switch (first?.isWinner == true, second?.isWinner == true) {
        case (true, false): return 1
        case (false, true): return 0
        default: return nil
        }
    }

    /// The side the card takes its colour from: the winner, whoever is ahead, or else the
    /// first team that is known.
    var leader: Int {
        if let loser { return 1 - loser }
        if hasScore, let one = first?.score, let two = second?.score, one != two {
            return one > two ? 0 : 1
        }
        return TeamLogoLookup.isUndecided(first?.name) && !TeamLogoLookup.isUndecided(second?.name) ? 1 : 0
    }

    func team(at position: Int) -> V3TeamRef? {
        position == 0 ? first : second
    }

    var stage: String? {
        [event.stage, event.series].compactMap(\.nilIfBlank).joined(separator: " · ").nilIfBlank
    }

    /// The one line about the event. An event's own page already shows its name.
    func eventLine(hidesName: Bool) -> String {
        hidesName ? stage ?? String(localized: "Match") : EventNameFormatter.cardName(event.name)
    }

    /// Whole minutes until the start while it is less than an hour away.
    func minutesToStart(at now: Date) -> Int? {
        guard status == .scheduled, hasStartTime, let startsAt else { return nil }
        let seconds = startsAt.timeIntervalSince(now)
        guard seconds > 0, seconds < 3600 else { return nil }
        return max(1, Int((seconds / 60).rounded()))
    }

    /// The card's bottom line.
    func statusLine(at now: Date) -> String {
        switch status {
        case .live:
            return currentMap.map { String(localized: "Live · \($0)") } ?? String(localized: "Live")
        case .completed:
            return String(localized: "Final")
        case .scheduled, .unknown:
            if let minutes = minutesToStart(at: now) {
                return String(localized: "Starts in \(minutes) min")
            }
            guard let startsAt else {
                return status == .scheduled ? String(localized: "Date to be decided") : status.displayName
            }
            let day = MatchDay.title(for: startsAt, now: now)
            return hasStartTime ? "\(day) \(startsAt.formatted(date: .omitted, time: .shortened))" : day
        }
    }

    private var spokenScore: String? {
        switch (first?.score, second?.score) {
        case let (score?, otherScore?): String(localized: "score \(score) to \(otherScore)")
        case let (score?, nil): String(localized: "\(first?.name ?? "") score \(score)")
        case let (nil, score?): String(localized: "\(second?.name ?? "") score \(score)")
        case (nil, nil): nil
        }
    }

    /// Everything the row or card shows, plus the full event name, in one sentence.
    func accessibilityLabel(at now: Date = .now) -> String {
        let one = first?.name.nilIfBlank ?? String(localized: "Team to be decided")
        let two = second?.name.nilIfBlank ?? String(localized: "Team to be decided")
        var parts: [String] = []
        switch status {
        case .live, .completed:
            parts.append(statusLine(at: now))
            parts.append(String(localized: "\(one) versus \(two)"))
            parts.append(spokenScore
                ?? (isResultHidden ? String(localized: "result hidden") : String(localized: "score unavailable")))
            if let loser, let winner = team(at: 1 - loser)?.name {
                parts.append(String(localized: "\(winner) won"))
            }
            if status == .completed, let startsAt {
                parts.append(MatchDay.title(for: startsAt, now: now))
            }
        case .scheduled, .unknown:
            parts.append(String(localized: "\(one) versus \(two)"))
            // Scores can arrive before anything says whether the match is on or over.
            if hasScore, let spokenScore { parts.append(spokenScore) }
            parts.append(statusLine(at: now))
            if minutesToStart(at: now) != nil, let startsAt {
                parts.append(startsAt.formatted(date: .omitted, time: .shortened))
            }
        }
        parts.append(contentsOf: [event.name, event.stage, event.series].compactMap(\.nilIfBlank))
        return parts.joined(separator: ", ")
    }
}
