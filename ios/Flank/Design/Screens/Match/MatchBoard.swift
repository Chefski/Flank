//
//  MatchBoard.swift
//  Flank
//

import Foundation

/// What the match page works out from a match before showing it: which map is on, who won
/// each, whose pick it was, and which maps have something to show.
struct MatchBoard {
    let detail: V3MatchDetail

    // MARK: Teams

    func team(_ position: Int) -> V3TeamRef? {
        detail.teams.dropFirst(position).first
    }

    func name(_ position: Int) -> String {
        team(position)?.name.nilIfBlank ?? String(localized: "TBD")
    }

    /// The team's tag ("JL"), or its name. The API rarely sends team tags, so the
    /// players' tags fill in.
    func shortName(_ position: Int) -> String {
        tag(position) ?? name(position)
    }

    func tag(_ position: Int) -> String? {
        if let tag = team(position)?.tag.nilIfBlank { return tag }
        for game in detail.games {
            let players = position == 0 ? game.players.team1 : game.players.team2
            if let tag = players.lazy.compactMap(\.teamTag.nilIfBlank).first { return tag }
        }
        return nil
    }

    /// Which team a tag in the veto line means.
    func position(ofTag tag: String?) -> Int? {
        guard let tag = tag?.lowercased() else { return nil }
        if let position = [0, 1].first(where: { self.tag($0)?.lowercased() == tag }) {
            return position
        }
        // Fall back to a team whose name starts with the tag ("MIR" → "MIR Gaming").
        return detail.teams.prefix(2).firstIndex { $0.name.lowercased().hasPrefix(tag) }
    }

    // MARK: Maps

    enum MapState: Equatable {
        case live
        /// The series is on and this map comes next, or has only just started. The data
        /// can't tell warm-up from play, so it never claims more than that.
        case upNext
        case unplayed
        case played
    }

    func state(of game: V3Game) -> MapState {
        if game.id == liveGameID { return .live }
        let hasScore = (game.score.team1 ?? 0) + (game.score.team2 ?? 0) > 0
        let isUnplayed = game.status != .completed && game.status != .inProgress && game.rounds.isEmpty && !hasScore
        guard isUnplayed else { return .played }
        return game.id == upNextGameID ? .upNext : .unplayed
    }

    /// The map being played right now: the one the API marks in progress, or, while
    /// the match is live, the first unfinished map that already has rounds or a score.
    var liveGameID: Int? {
        guard detail.status == .live else { return nil }
        if let game = detail.games.first(where: { $0.status == .inProgress }) {
            return game.id
        }
        return detail.games.first { game in
            game.status != .completed && (!game.rounds.isEmpty || (game.score.team1 ?? 0) + (game.score.team2 ?? 0) > 0)
        }?.id
    }

    private var upNextGameID: Int? {
        guard detail.status == .live, liveGameID == nil else { return nil }
        return detail.games.first { $0.status != .completed }?.id
    }

    /// Maps worth a row. Before the veto every map is "TBD", and three of those say less
    /// than "Best of 3" already does.
    var listedGames: [V3Game] {
        detail.games.filter { mapName($0) != nil || state(of: $0) != .unplayed }
    }

    func mapName(_ game: V3Game) -> String? {
        guard let name = game.mapName.nilIfBlank, name.caseInsensitiveCompare("TBD") != .orderedSame else { return nil }
        return name
    }

    func mapTitle(_ game: V3Game) -> String {
        mapName(game) ?? String(localized: "Map \(game.number)")
    }

    /// 0 or 1 once a finished map has a higher score on one side.
    func winner(of game: V3Game) -> Int? {
        guard game.status == .completed,
              let first = game.score.team1, let second = game.score.team2,
              first != second else { return nil }
        return first > second ? 0 : 1
    }

    /// The map left over after the veto. Only said with evidence: the veto names it
    /// ("Lotus remains"), or, without a veto, it's the last map of a best-of series
    /// (map 3 of a Bo3). A partial map list ending early is not enough.
    func isDecider(_ game: V3Game) -> Bool {
        guard game.pick?.team == nil else { return false }
        if let remaining = veto?.last(where: { $0.action == .remains })?.map {
            return mapName(game)?.compare(
                remaining,
                options: [.caseInsensitive, .diacriticInsensitive]
            ) == .orderedSame
        }
        // Only odd series have a decider: a Bo2 is two picks and can end 1–1.
        guard let bestOf = Self.bestOf(detail.format), bestOf > 1, !bestOf.isMultiple(of: 2) else { return false }
        return game.number == bestOf
    }

    /// 3 for "Bo3" or "Best of 3"; nil when the format doesn't say.
    static func bestOf(_ format: String?) -> Int? {
        guard let format = format?.lowercased(),
              format.hasPrefix("bo") || format.hasPrefix("best of") else { return nil }
        return Int(format.filter(\.isNumber))
    }

    var veto: [MapVetoStep]? {
        detail.mapVetos.flatMap(MapVetoStep.parse)
    }

    // MARK: Sections

    var gamesWithRounds: [V3Game] {
        detail.games.filter { !$0.rounds.isEmpty }
    }

    var gamesWithEconomy: [V3Game] {
        detail.games.filter { !$0.economy.isEmpty }
    }

    /// Maps with numbers for at least one player. Maps still to come list the players
    /// with nothing next to their names.
    var gamesWithStats: [V3Game] {
        detail.games.filter { game in
            (game.players.team1 + game.players.team2).contains {
                $0.rating != nil || $0.averageCombatScore != nil || $0.kills != nil
            } || !game.performance.isEmpty
        }
    }

    var hasLineups: Bool {
        detail.games.contains { !$0.players.team1.isEmpty || !$0.players.team2.isEmpty }
    }
}

/// One step of the map veto line, e.g. "JL ban Bind" or "Lotus remains".
struct MapVetoStep: Hashable {
    enum Action: Hashable {
        case ban
        case pick
        case remains
    }

    let action: Action
    let teamTag: String?
    let map: String

    /// Parses "JL ban Bind; MIR ban Summit; JL pick Corrode; …; Lotus remains".
    /// Returns nil when any step isn't in that shape, so the raw text shows instead.
    static func parse(_ text: String) -> [MapVetoStep]? {
        let parts = text
            .split(separator: ";")
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
        guard !parts.isEmpty else { return nil }

        var steps: [MapVetoStep] = []
        for part in parts {
            let words = part.split(separator: " ").map(String.init)
            if words.count >= 2, words.last?.lowercased() == "remains" {
                steps.append(MapVetoStep(action: .remains, teamTag: nil, map: words.dropLast().joined(separator: " ")))
                continue
            }
            guard words.count >= 3,
                  let index = words.firstIndex(where: { ["ban", "pick"].contains($0.lowercased()) }),
                  index > 0, index < words.count - 1 else { return nil }
            let action: Action = words[index].lowercased() == "ban" ? .ban : .pick
            steps.append(
                MapVetoStep(
                    action: action,
                    teamTag: words[..<index].joined(separator: " "),
                    map: words[(index + 1)...].joined(separator: " ")
                )
            )
        }
        return steps
    }
}
