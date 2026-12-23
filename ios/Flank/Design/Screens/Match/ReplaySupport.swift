//
//  ReplaySupport.swift
//  Flank
//

import SwiftUI

/// Names, tags and logos for the two teams, preferring the replay's own names and
/// falling back to the match's team list.
struct ReplayTeamInfo {
    let replay: MatchReplay
    let teams: [V3TeamRef]

    func team(_ slot: ReplayTeamSlot) -> V3TeamRef? {
        slot.position.flatMap { teams.dropFirst($0).first }
    }

    func name(_ slot: ReplayTeamSlot) -> String {
        if let name = replay.teams[slot]?.name.nilIfBlank ?? team(slot)?.name.nilIfBlank { return name }
        return switch slot {
        case .team1: String(localized: "Team 1")
        case .team2: String(localized: "Team 2")
        case .unknown: String(localized: "Unknown team")
        }
    }

    func tag(_ slot: ReplayTeamSlot) -> String {
        replay.teams[slot]?.tag.nilIfBlank ?? team(slot)?.tag.nilIfBlank ?? name(slot)
    }

    func side(_ slot: ReplayTeamSlot, in round: ReplayRound) -> String? {
        guard slot != .unknown, round.attackingSide != .unknown else { return nil }
        return round.attackingSide == slot ? String(localized: "Attack") : String(localized: "Defence")
    }
}

extension ReplayTeamSlot {
    var position: Int? {
        switch self {
        case .team1: 0
        case .team2: 1
        case .unknown: nil
        }
    }

    var tint: Color { MatchTint.color(position) }
}

extension ReplayEvent {
    var hasPlotData: Bool {
        positions.contains { $0.cgPoint != nil } || position?.cgPoint != nil
    }
}

extension ReplayPoint {
    var cgPoint: CGPoint? {
        guard let x, let y else { return nil }
        return CGPoint(x: x, y: y)
    }
}

extension ReplayPosition {
    var cgPoint: CGPoint? {
        guard let x, let y else { return nil }
        return CGPoint(x: x, y: y)
    }
}

/// The part of the replay's canvas a map is played on: the smallest square around every
/// position of every round. The same for all rounds, so places stay where they are.
///
/// Players who fall off the map are recorded thousands of units below it. They would
/// squeeze everyone else into a corner, so they don't count, and aren't in the picture.
struct ReplayFrame: Equatable {
    let origin: CGPoint
    let side: CGFloat

    /// Nil when the replay has no usable positions.
    init?(_ replay: MatchReplay) {
        guard replay.canvasSize != nil else { return nil }
        let events = replay.rounds.flatMap(\.events)
        let points = events.flatMap { event in
            event.positions.compactMap(\.cgPoint) + [event.position?.cgPoint, event.origin?.cgPoint].compactMap { $0 }
        }
        // vlr.gg's canvas is 1024 wide, or 1 when it is normalised, and a map can run a
        // little past it.
        let middle = points.map { max($0.x, $0.y) }.sorted().dropFirst(points.count / 2).first ?? 0
        let limit: CGFloat = (middle <= 1 ? 1 : 1024) * 1.5
        let onMap = points.filter { $0.x <= limit && $0.y <= limit }
        guard let first = onMap.first else { return nil }
        let bounds = onMap.reduce(CGRect(origin: first, size: .zero)) {
            $0.union(CGRect(origin: $1, size: .zero))
        }
        side = max(bounds.width, bounds.height, .ulpOfOne)
        origin = CGPoint(x: bounds.midX - side / 2, y: bounds.midY - side / 2)
    }
}

/// Players alive on each team after each event of a round.
enum ReplayAliveCounts {
    struct Count {
        let team1: Int
        let team2: Int
    }

    static func after(_ round: ReplayRound) -> [Count] {
        let rosterOne = round.buys(for: .team1).count
        let rosterTwo = round.buys(for: .team2).count
        var team1 = rosterOne > 0 ? rosterOne : 5
        var team2 = rosterTwo > 0 ? rosterTwo : 5
        return round.events.map { event in
            if event.kind == .kill {
                switch event.victimSlot {
                case .team1: team1 = max(team1 - 1, 0)
                case .team2: team2 = max(team2 - 1, 0)
                case .unknown: break
                }
            }
            return Count(team1: team1, team2: team2)
        }
    }
}

enum ReplayEventText {
    static func actor(_ event: ReplayEvent) -> String {
        event.player.nilIfBlank ?? String(localized: "Unknown player")
    }

    static func victim(_ event: ReplayEvent) -> String {
        event.victim.nilIfBlank ?? String(localized: "Unknown player")
    }

    /// Short visible description, e.g. "fluxx killed Garv".
    static func summary(_ event: ReplayEvent) -> String {
        switch event.kind {
        case .kill:
            if event.isSpikeKill { return String(localized: "\(victim(event)) killed by the spike") }
            return String(localized: "\(actor(event)) killed \(victim(event))")
        case .plant:
            return event.site.nilIfBlank.map { String(localized: "\(actor(event)) planted on \($0)") }
                ?? String(localized: "\(actor(event)) planted the spike")
        case .defuse:
            return event.site.nilIfBlank.map { String(localized: "\(actor(event)) defused on \($0)") }
                ?? String(localized: "\(actor(event)) defused the spike")
        case .unknown:
            return String(localized: "Round event")
        }
    }

    /// Full sentence for VoiceOver, including teams, weapon and headshot.
    static func spoken(_ event: ReplayEvent, teamInfo: ReplayTeamInfo) -> String {
        let actor = "\(actor(event)), \(teamInfo.name(event.slot)),"
        let site = event.site.nilIfBlank.map { String(localized: " on site \($0)") } ?? ""
        let sentence: String
        switch event.kind {
        case .kill where event.isSpikeKill:
            sentence = String(localized: "\(victim(event)), \(teamInfo.name(event.victimSlot)), killed by the spike")
        case .kill:
            let source = event.source.nilIfBlank.map { String(localized: " with \($0)") } ?? ""
            let headshot = event.headshot == true ? String(localized: ", headshot") : ""
            sentence = String(localized: "\(actor) killed \(victim(event)), \(teamInfo.name(event.victimSlot))")
                + source + headshot
        case .plant:
            sentence = String(localized: "\(actor) planted the spike") + site
        case .defuse:
            sentence = String(localized: "\(actor) defused the spike") + site
        case .unknown:
            sentence = String(localized: "Round event")
        }
        return [event.time, sentence].compactMap { $0 }.joined(separator: ", ")
    }

    /// The moment and who is still alive in it.
    static func positions(_ event: ReplayEvent, teamInfo: ReplayTeamInfo) -> String {
        let alive = event.positions.map(\.player).filter { !$0.isEmpty }
        let summary = spoken(event, teamInfo: teamInfo)
        guard !alive.isEmpty else { return summary }
        return String(localized: "\(summary). Alive: \(alive.joined(separator: ", "))")
    }
}
