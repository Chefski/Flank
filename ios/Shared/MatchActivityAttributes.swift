//
//  MatchActivityAttributes.swift
//  Flank
//
//  Built into both the app and the widget extension.
//

import ActivityKit
import Foundation

/// A followed match on the Lock Screen and in the Dynamic Island.
///
/// A server will send `ContentState` as JSON to whatever version of the app is installed.
/// Fields may be added, as optionals, but never renamed or removed, and neither may this
/// type: an app that can't read an update shows nothing.
struct MatchActivityAttributes: ActivityAttributes, Hashable {
    struct Team: Codable, Hashable, Sendable {
        var id: Int?
        var name: String
        var tag: String?

        /// A few letters for where there is room for no more: the tag, or the start of the name.
        var shortName: String {
            if let tag, !tag.isEmpty { return tag }
            var words = name.split(separator: " ")
            // Half the scene is called "Team something".
            if words.count > 1, words[0].lowercased() == "team" { words.removeFirst() }
            return words.first.map { $0.prefix(4).uppercased() } ?? "TBD"
        }
    }

    enum Phase: String, Sendable {
        case scheduled, delayed, live, `break`, ended, cancelled, unknown
    }

    enum MapStatus: String, Sendable {
        case played, live, next
        /// The series was over before it.
        case skipped
    }

    /// One map of the series. Everything can be missing, so that a map the server knows
    /// little about costs a tile rather than the whole update.
    struct Map: Codable, Hashable, Sendable {
        var name: String?
        /// Rounds won, in the order of `teams`.
        var score: [Int]?
        /// A `MapStatus`, kept as text like `phase`.
        var status: String?

        var knownStatus: MapStatus? { status.flatMap(MapStatus.init) }

        var rounds: (first: Int, second: Int)? {
            guard let score, score.count == 2 else { return nil }
            return (score[0], score[1])
        }
    }

    struct ContentState: Codable, Hashable, Sendable {
        /// A `Phase`, kept as text: a new one mustn't make the update unreadable. This and
        /// `updatedAt` are the two fields every update must have.
        var phase: String
        /// Maps won, in the order of `teams`.
        var series: [Int]?
        /// The maps in the order they are played, once they are picked.
        var maps: [Map]?
        /// Unix seconds, as are all times here: `Date` would be read as seconds since 2001.
        var startsAt: Int?
        /// When these facts were last known to be true.
        var updatedAt: Int
        /// Counted up on this device to have the activity drawn again, for example once its
        /// score may be shown.
        var redraw: Int?

        var knownPhase: Phase { Phase(rawValue: phase) ?? .unknown }

        var score: (first: Int, second: Int)? {
            guard let series, series.count == 2 else { return nil }
            return (series[0], series[1])
        }

        /// What is going on, in a word or two.
        func statusText(bestOf: Int?, isStale: Bool) -> String {
            let updated = Date(timeIntervalSince1970: TimeInterval(updatedAt))
                .formatted(date: .omitted, time: .shortened)
            switch knownPhase {
            case .ended: return String(localized: "Final")
            case .cancelled: return String(localized: "Cancelled")
            case _ where isStale: return String(localized: "Updates paused at \(updated)")
            case .live, .break:
                return [String(localized: "Live"), bestOf.map { String(localized: "Best of \($0)") }]
                    .compactMap { $0 }.joined(separator: " · ")
            case .scheduled:
                guard let startsAt else { return String(localized: "Starting soon") }
                let start = Date(timeIntervalSince1970: TimeInterval(startsAt))
                return String(localized: "Starts at \(start.formatted(date: .omitted, time: .shortened))")
            case .delayed: return String(localized: "Starting soon")
            case .unknown: return String(localized: "Last updated at \(updated)")
            }
        }
    }

    var matchID: Int
    var eventName: String
    var bestOf: Int?
    var teams: [Team]

    func team(_ position: Int) -> Team {
        teams.indices.contains(position) ? teams[position] : Team(name: "TBD")
    }
}
