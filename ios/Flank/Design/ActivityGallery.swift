//
//  ActivityGallery.swift
//  Flank
//
//  A made-up match for trying the Live Activity without waiting for a real one. It goes
//  the same way as a real match, from following it to the final score.
//

#if DEBUG
import SwiftUI

struct ActivityGallery: View {
    @State private var step = DemoMatch.secondMap
    @State private var problem: String?

    var body: some View {
        ScreenScaffold("Demo match") {
            VStack(alignment: .leading, spacing: 0) {
                ForEach(DemoMatch.allCases, id: \.self) { option in
                    OptionRow(title: option.rawValue, isSelected: option == step) {
                        step = option
                    }
                }
                Notice(
                    problem ?? "Pick a moment, then go to the Home Screen or lock the phone.",
                    systemImage: problem == nil ? "info.circle" : "exclamationmark.circle"
                )
                .padding(.top, 12)
            }
            .padding(.horizontal, Space.gutter)
        }
        // Starts by itself, so opening the app is all it takes.
        .task(id: step) {
            // The teams of a real match, for updates sent to a channel made by hand.
            let matchID = UserDefaults.standard.integer(forKey: "FLANKActivityMatch")
            if matchID > 0 { await show(matchID: matchID) } else { await show(step) }
        }
    }

    private func show(matchID: Int) async {
        do {
            SpoilerGuard.shared.reveal(matchID: DemoMatch.matchID)
            await MatchActivityController.shared.unfollow(matchID: DemoMatch.matchID)
            let match = try await V3MatchDetailRepository.shared.detail(id: matchID, light: true).detail
            // Under its own number the app would soon see that it is over, and end the activity.
            var values = try JSONSerialization.jsonObject(with: VLRAPI.encoder.encode(match)) as? [String: Any] ?? [:]
            values["id"] = DemoMatch.matchID
            let detail = try VLRAPI.decoder.decode(
                V3MatchDetail.self, from: JSONSerialization.data(withJSONObject: values)
            )
            try MatchActivityController.shared.start(
                detail, channel: UserDefaults.standard.string(forKey: "FLANKActivityChannel")
            )
            problem = nil
        } catch {
            problem = error.localizedDescription
        }
    }

    private func show(_ step: DemoMatch) async {
        let controller = MatchActivityController.shared
        do {
            // The demo is about the score, also for someone who hides real ones.
            SpoilerGuard.shared.reveal(matchID: DemoMatch.matchID)
            await controller.unfollow(matchID: DemoMatch.matchID)
            // Another moment was picked in the meantime.
            guard !Task.isCancelled else { return }
            // An activity can't start with a match that is over.
            let start = step == .final ? DemoMatch.secondMap : step
            // A channel made by hand tries the updates from the server too.
            try controller.start(start.detail(), channel: UserDefaults.standard.string(forKey: "FLANKActivityChannel"))
            if step == .final { await controller.update(with: try step.detail(), askedAt: .now) }
            problem = nil
        } catch {
            problem = error.localizedDescription
        }
    }
}

/// The moments of a match that look different from each other.
private enum DemoMatch: String, CaseIterable {
    case startingSoon = "Starting soon"
    case firstMap = "First map"
    case secondMap = "Second map"
    case thirdMap = "Third map"
    case final = "Final"
    case bestOfFive = "Best of 5"

    /// No real match has it, so nothing is ever loaded for it.
    static let matchID = -1

    private struct Game {
        let map: String
        var score: (Int, Int)?
        var isLive = false
    }

    private var games: [Game] {
        switch self {
        case .startingSoon:
            [Game(map: "Corrode"), Game(map: "Abyss"), Game(map: "Pearl")]
        case .firstMap:
            [Game(map: "Corrode", score: (4, 2), isLive: true), Game(map: "Abyss"), Game(map: "Pearl")]
        case .secondMap:
            [Game(map: "Corrode", score: (10, 13)), Game(map: "Abyss", score: (8, 9), isLive: true), Game(map: "Pearl")]
        case .thirdMap:
            [Game(map: "Corrode", score: (10, 13)), Game(map: "Abyss", score: (15, 13)),
             Game(map: "Pearl", score: (11, 12), isLive: true)]
        case .final:
            [Game(map: "Corrode", score: (10, 13)), Game(map: "Abyss", score: (11, 13)), Game(map: "Pearl")]
        case .bestOfFive:
            [Game(map: "Corrode", score: (10, 13)), Game(map: "Abyss", score: (15, 13)),
             Game(map: "Lotus", score: (2, 1), isLive: true), Game(map: "Haven"), Game(map: "Split")]
        }
    }

    func detail() throws -> V3MatchDetail {
        let status = switch self {
        case .startingSoon: "scheduled"
        case .final: "completed"
        default: "live"
        }
        let played = games.filter { !$0.isLive }.compactMap(\.score)
        let series = [played.count { $0.0 > $0.1 }, played.count { $0.0 < $0.1 }]
        let teams = [("Sentinels", "SEN", 2, "62875027c8e06"), ("FNATIC", "FNC", 2593, "62a40cc2b5e29")]
        let json: [String: Any] = [
            "id": Self.matchID,
            "url": "",
            "status": status,
            "starts_at": Date.now.addingTimeInterval(self == .startingSoon ? 600 : -3600).formatted(.iso8601),
            "format": games.count == 5 ? "Bo5" : "Bo3",
            "event": ["name": "Demo Cup"],
            "teams": teams.enumerated().map { index, team -> [String: Any] in
                var values: [String: Any] = [
                    "id": team.2, "name": team.0, "tag": team.1, "image": ["url": "https://owcdn.net/img/\(team.3).png"]
                ]
                if self != .startingSoon { values["score"] = series[index] }
                return values
            },
            "games": games.enumerated().map { index, game -> [String: Any] in
                var values: [String: Any] = [
                    "id": index + 1, "number": index + 1, "map_name": game.map,
                    "status": game.isLive ? "in_progress" : game.score == nil ? "scheduled" : "completed"
                ]
                if let score = game.score { values["score"] = ["team1": score.0, "team2": score.1] }
                return values
            }
        ]
        return try VLRAPI.decoder.decode(V3MatchDetail.self, from: JSONSerialization.data(withJSONObject: json))
    }
}
#endif
