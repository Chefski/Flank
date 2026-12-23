//
//  PlayerPhotos.swift
//  Flank
//

import Foundation
import Observation

/// The line-up's photos. Match pages have none, so they come from the two teams' rosters:
/// one request per team, and only once the line-up is on screen.
@MainActor
@Observable
final class PlayerPhotos {
    typealias Loader = @Sendable (_ teamID: Int) async throws -> [V2TeamRosterMember]

    private enum TeamState {
        case loaded, failed
    }

    private var urls: [Int: String] = [:]
    private var teams: [Int: TeamState] = [:]
    @ObservationIgnored private let loader: Loader

    init(loader: @escaping Loader = { try await VLRAPIClient().fetchTeamProfile(id: $0)?.roster ?? [] }) {
        self.loader = loader
    }

    /// Nil for a player without a photo, or who isn't on their team's roster.
    func url(for player: V3PlayerRef) -> String? {
        player.id.flatMap { urls[$0] }
    }

    /// Whether the team's photos may still come, so initials don't flash before them.
    func isPending(teamID: Int?) -> Bool {
        teamID.map { teams[$0] == nil } ?? false
    }

    /// Loads each team once. One that failed is tried again on the next call.
    func load(teamIDs: [Int]) async {
        let loader = loader
        await withTaskGroup(of: (Int, [V2TeamRosterMember]?).self) { group in
            for id in Set(teamIDs) where teams[id] != .loaded {
                group.addTask { (id, try? await loader(id)) }
            }
            for await (id, roster) in group {
                // Left the screen: still unknown, not failed.
                guard !Task.isCancelled else { return }
                for member in roster ?? [] {
                    guard let playerID = member.id.flatMap(Int.init),
                          let url = ProfilePicture.real(member.avatar) else { continue }
                    urls[playerID] = url
                }
                teams[id] = roster == nil ? .failed : .loaded
            }
        }
    }
}
