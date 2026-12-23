//
//  PlayerLine.swift
//  Flank
//

import Foundation

/// One player's numbers, on one map or over every map of the match.
struct PlayerLine: Identifiable {
    struct Duel: Identifiable {
        let opponent: V3PlayerRef
        var kills: Int?
        var deaths: Int?
        var differential: Int?

        var id: String { opponent.identityKey }
    }

    let player: V3PlayerRef
    let countryCode: String?
    /// 0 or 1, as in the match.
    let position: Int
    /// Most played first.
    var agents: [String] = []

    var rating: Double?
    var combatScore: Double?
    var kills: Int?
    var deaths: Int?
    var assists: Int?
    var killDeathDifferential: Int?
    var kastPercent: Double?
    var damagePerRound: Double?
    /// Single maps only: an average over maps would need the number of hits on each.
    var headshotPercent: Double?
    var firstKills: Int?
    var firstDeaths: Int?

    var advanced: V3AdvancedPlayerStats?
    var duels: [Duel] = []

    var id: String { player.identityKey }

    var hasStats: Bool {
        rating != nil || combatScore != nil || kills != nil
    }
}

extension PlayerLine {
    /// Both teams' players on `game`, or over all maps when it is `nil`, best first.
    static func teams(on game: V3Game?, in board: MatchBoard) -> [[PlayerLine]] {
        let games = game.map { [$0] } ?? board.gamesWithStats
        let lines = [0, 1].map { position in
            team(position, games: games)
        }
        let showsRating = lines.joined().contains { $0.rating != nil }
        return lines.map { team in
            team.sorted { value($0, showsRating) > value($1, showsRating) }
        }
    }

    /// Who is expected to play, for a match without numbers yet.
    static func lineups(in board: MatchBoard) -> [[PlayerLine]] {
        [0, 1].map { position in
            let game = board.detail.games.first { !players(of: position, on: $0).isEmpty }
            return game.map { players(of: position, on: $0) }?.map {
                PlayerLine(player: $0.player, countryCode: $0.countryCode, position: position)
            } ?? []
        }
    }

    private static func value(_ line: PlayerLine, _ showsRating: Bool) -> Double {
        (showsRating ? line.rating : line.combatScore) ?? -1
    }

    private static func players(of position: Int, on game: V3Game) -> [V3MapPlayerStats] {
        position == 0 ? game.players.team1 : game.players.team2
    }

    private static func team(_ position: Int, games: [V3Game]) -> [PlayerLine] {
        var order: [String] = []
        var appearances: [String: [(stats: V3MapPlayerStats, game: V3Game)]] = [:]
        for game in games {
            for stats in players(of: position, on: game) {
                let key = stats.player.identityKey
                if appearances[key] == nil { order.append(key) }
                appearances[key, default: []].append((stats, game))
            }
        }
        return order.compactMap { key in
            appearances[key].flatMap { line($0, position: position) }
        }
    }

    private static func line(
        _ maps: [(stats: V3MapPlayerStats, game: V3Game)],
        position: Int
    ) -> PlayerLine? {
        guard let first = maps.first?.stats else { return nil }
        var line = PlayerLine(player: first.player, countryCode: first.countryCode, position: position)

        let agents = maps.compactMap(\.stats.agent.nilIfBlank)
        line.agents = agents.reduce(into: []) { if !$0.contains($1) { $0.append($1) } }
            .enumerated()
            .sorted { a, b in
                let (countA, countB) = (agents.count { $0 == a.element }, agents.count { $0 == b.element })
                return countA == countB ? a.offset < b.offset : countA > countB
            }
            .map(\.element)

        // Each map counts by its number of rounds, which is how VLR.GG's own "All maps"
        // figures come out.
        func average(_ value: (V3MapPlayerStats) -> Double?) -> Double? {
            var sum = 0.0
            var rounds = 0.0
            for (stats, game) in maps {
                guard let value = value(stats) else { continue }
                let weight = Double(max((game.score.team1 ?? 0) + (game.score.team2 ?? 0), 1))
                sum += value * weight
                rounds += weight
            }
            return rounds > 0 ? sum / rounds : nil
        }
        func total(_ value: (V3MapPlayerStats) -> Int?) -> Int? {
            let values = maps.compactMap { value($0.stats) }
            return values.isEmpty ? nil : values.reduce(0, +)
        }

        line.rating = average(\.rating)
        line.combatScore = average(\.averageCombatScore)
        line.kastPercent = average(\.kastPercent)
        line.damagePerRound = average(\.averageDamagePerRound)
        line.headshotPercent = maps.count == 1 ? first.headshotPercent : nil
        line.kills = total(\.kills)
        line.deaths = total(\.deaths)
        line.assists = total(\.assists)
        line.killDeathDifferential = total(\.killDeathDifferential)
        line.firstKills = total(\.firstKills)
        line.firstDeaths = total(\.firstDeaths)

        let key = first.player.identityKey
        line.advanced = combined(maps.compactMap { map in
            map.game.performance.advancedStats.first { $0.player.identityKey == key }
        })
        line.duels = duels(of: key, games: maps.map(\.game))
        return line
    }

    private static func combined(_ stats: [V3AdvancedPlayerStats]) -> V3AdvancedPlayerStats? {
        guard let first = stats.first, stats.count > 1 else { return stats.first }
        func sum(_ value: (V3AdvancedPlayerStats) -> Int?) -> Int? {
            let values = stats.compactMap(value)
            return values.isEmpty ? nil : values.reduce(0, +)
        }
        return V3AdvancedPlayerStats(
            player: first.player,
            teamTag: first.teamTag,
            agent: nil,
            agentSlug: nil,
            multiKills: V3MultiKills(
                two: sum(\.multiKills.two),
                three: sum(\.multiKills.three),
                four: sum(\.multiKills.four),
                five: sum(\.multiKills.five)
            ),
            clutches: V3Clutches(
                oneVsOne: sum(\.clutches.oneVsOne),
                oneVsTwo: sum(\.clutches.oneVsTwo),
                oneVsThree: sum(\.clutches.oneVsThree),
                oneVsFour: sum(\.clutches.oneVsFour),
                oneVsFive: sum(\.clutches.oneVsFive)
            ),
            // A rating, so it can't be added up.
            economyRating: nil,
            plants: sum(\.plants),
            defuses: sum(\.defuses)
        )
    }

    /// The API lists duels from the first team's side only; the second team's are the
    /// same ones turned around.
    private static func duels(of key: String, games: [V3Game]) -> [Duel] {
        var order: [String] = []
        var duels: [String: Duel] = [:]
        func add(_ opponent: V3PlayerRef, kills: Int?, deaths: Int?, differential: Int?) {
            let id = opponent.identityKey
            guard var duel = duels[id] else {
                order.append(id)
                duels[id] = Duel(opponent: opponent, kills: kills, deaths: deaths, differential: differential)
                return
            }
            duel.kills = sum(duel.kills, kills)
            duel.deaths = sum(duel.deaths, deaths)
            duel.differential = sum(duel.differential, differential)
            duels[id] = duel
        }
        for row in games.flatMap(\.performance.killMatrix) {
            for matchup in row.matchups {
                if row.player.identityKey == key {
                    add(matchup.opponent, kills: matchup.kills, deaths: matchup.deaths, differential: matchup.differential)
                } else if matchup.opponent.identityKey == key {
                    add(row.player, kills: matchup.deaths, deaths: matchup.kills, differential: matchup.differential.map { -$0 })
                }
            }
        }
        return order.compactMap { duels[$0] }
    }

    private static func sum(_ first: Int?, _ second: Int?) -> Int? {
        guard first != nil || second != nil else { return nil }
        return (first ?? 0) + (second ?? 0)
    }
}

// MARK: - Words

extension PlayerLine {
    /// Two decimals, so 1 reads "1.00" like the rest of the column.
    var ratingText: String? {
        rating.map { $0.formatted(.number.precision(.fractionLength(2))) }
    }

    var combatScoreText: String? {
        combatScore.map { $0.formatted(.number.precision(.fractionLength(0))) }
    }

    /// "29 / 8 / 3"
    var killsDeathsAssists: String? {
        guard kills != nil || deaths != nil || assists != nil else { return nil }
        return [kills, deaths, assists].map { $0.map(String.init) ?? "–" }.joined(separator: " / ")
    }

    var firstKillsDeaths: String? {
        guard firstKills != nil || firstDeaths != nil else { return nil }
        return [firstKills, firstDeaths].map { $0.map(String.init) ?? "–" }.joined(separator: " / ")
    }

    /// "3 × 2K, 1 × 3K"
    var multiKillsText: String? {
        advanced.map { stats in
            Self.counted([
                (stats.multiKills.two, "2K"), (stats.multiKills.three, "3K"),
                (stats.multiKills.four, "4K"), (stats.multiKills.five, "5K")
            ])
        }
    }

    /// "1 × 1v2"
    var clutchesText: String? {
        advanced.map { stats in
            Self.counted([
                (stats.clutches.oneVsOne, "1v1"), (stats.clutches.oneVsTwo, "1v2"),
                (stats.clutches.oneVsThree, "1v3"), (stats.clutches.oneVsFour, "1v4"),
                (stats.clutches.oneVsFive, "1v5")
            ])
        }
    }

    private static func counted(_ values: [(count: Int?, name: String)]) -> String {
        let parts = values.compactMap { value in
            value.count.flatMap { $0 > 0 ? "\($0) × \(value.name)" : nil }
        }
        return parts.isEmpty ? String(localized: "None") : parts.joined(separator: ", ")
    }

    static func signed(_ value: Int) -> String {
        value > 0 ? "+\(value)" : value < 0 ? "−\(-value)" : "0"
    }

    static func percent(_ value: Double) -> String {
        (value / 100).formatted(.percent.precision(.fractionLength(0)))
    }

    var accessibilityLabel: String {
        var parts = [player.name]
        if !agents.isEmpty { parts.append(agents.joined(separator: ", ")) }
        if let ratingText { parts.append(String(localized: "rating \(ratingText)")) }
        if let combatScoreText { parts.append(String(localized: "average combat score \(combatScoreText)")) }
        if let kills { parts.append(String(localized: "\(kills) kills")) }
        if let deaths { parts.append(String(localized: "\(deaths) deaths")) }
        if let assists { parts.append(String(localized: "\(assists) assists")) }
        return parts.joined(separator: ", ")
    }
}
