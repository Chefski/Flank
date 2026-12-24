//
//  MatchActivityController.swift
//  Flank
//

import ActivityKit
import Foundation
import Observation

/// Turns what the app knows about a match into its Live Activity. Pure, so it's unit tested.
enum MatchActivityPlanner {
    /// How long before the start a match can be followed. An activity lasts eight hours at
    /// most, and there is nothing to see until then.
    static let leadTime: TimeInterval = 60 * 60
    /// Without news for this long the activity says that its updates have paused.
    static let staleAfter: TimeInterval = 10 * 60
    /// How long a final score stays on the Lock Screen.
    static let lingersFor: TimeInterval = 30 * 60

    static func canFollow(_ detail: V3MatchDetail, now: Date) -> Bool {
        guard detail.teams.count == 2 else { return false }
        if detail.mayBeLive(now: now) { return true }
        guard detail.status == .scheduled, let startsAt = detail.startsAt else { return false }
        return startsAt.timeIntervalSince(now) <= leadTime
    }

    static func attributes(for detail: V3MatchDetail) -> MatchActivityAttributes {
        let board = MatchBoard(detail: detail)
        return MatchActivityAttributes(
            matchID: detail.id,
            eventName: EventNameFormatter.cardName(detail.event.name),
            bestOf: MatchBoard.bestOf(detail.format),
            teams: (0..<2).map { .init(id: board.team($0)?.id, name: board.name($0), tag: board.tag($0)) }
        )
    }

    /// - Parameter previous: Fills in what `detail` doesn't say.
    static func state(
        for detail: V3MatchDetail,
        previous: MatchActivityAttributes.ContentState? = nil,
        now: Date
    ) -> MatchActivityAttributes.ContentState {
        let start = detail.startsAt.map { Int($0.timeIntervalSince1970) } ?? previous?.startsAt
        let phase: MatchActivityAttributes.Phase = switch detail.status {
        case .live: .live
        case .completed: .ended
        case .scheduled: start.map { Double($0) <= now.timeIntervalSince1970 } == true ? .delayed : .scheduled
        case .unknown: .unknown
        }
        let series: [Int]? = if let first = detail.firstTeam?.score, let second = detail.secondTeam?.score {
            [first, second]
        } else if phase == .ended {
            // The last score known isn't the final one.
            nil
        } else {
            previous?.series
        }
        return .init(
            phase: phase.rawValue,
            series: series,
            maps: maps(in: detail) ?? (phase == .ended ? nil : previous?.maps),
            startsAt: start,
            updatedAt: Int(now.timeIntervalSince1970),
            redraw: previous?.redraw
        )
    }

    private static func maps(in detail: V3MatchDetail) -> [MatchActivityAttributes.Map]? {
        let board = MatchBoard(detail: detail)
        let maps = board.listedGames.map { game in
            let status: MatchActivityAttributes.MapStatus = switch board.state(of: game) {
            case .live: .live
            case .played: .played
            case .upNext, .unplayed: detail.status == .completed ? .skipped : .next
            }
            var map = MatchActivityAttributes.Map(name: board.mapTitle(game), status: status.rawValue)
            if status == .live || status == .played, let first = game.score.team1, let second = game.score.team2 {
                map.score = [first, second]
            }
            return map
        }
        return maps.isEmpty ? nil : maps
    }

    static func content(
        _ state: MatchActivityAttributes.ContentState, now: Date
    ) -> ActivityContent<MatchActivityAttributes.ContentState> {
        // A final score doesn't get old.
        ActivityContent(state: state, staleDate: state.knownPhase == .ended ? nil : now.addingTimeInterval(staleAfter))
    }
}

/// The activities that are still going. Apart from the controller, as an `Activity` can't be
/// passed between the main actor and the system's own calls.
private enum RunningActivities {
    static func all(matchID: Int? = nil) -> [Activity<MatchActivityAttributes>] {
        Activity<MatchActivityAttributes>.activities.filter { activity in
            guard matchID == nil || activity.attributes.matchID == matchID else { return false }
            return switch activity.activityState {
            case .ended, .dismissed: false
            default: true
            }
        }
    }

    static func update(with detail: V3MatchDetail, now: Date) async {
        for activity in all(matchID: detail.id) {
            let state = MatchActivityPlanner.state(for: detail, previous: activity.content.state, now: now)
            let content = MatchActivityPlanner.content(state, now: now)
            // An answer that a newer one overtook.
            guard now.timeIntervalSince1970 >= TimeInterval(activity.content.state.updatedAt) else { continue }
            if state.knownPhase == .ended {
                let removal = now.addingTimeInterval(MatchActivityPlanner.lingersFor)
                await activity.end(content, dismissalPolicy: .after(removal))
            } else {
                await activity.update(content)
            }
        }
    }

    static func remove(matchID: Int) async {
        for activity in all(matchID: matchID) {
            await activity.end(nil, dismissalPolicy: .immediate)
        }
    }

    /// Takes finished matches off the Lock Screen whose score may no longer be shown. They
    /// can't be drawn again.
    static func removeEndedSpoilers() async {
        for activity in Activity<MatchActivityAttributes>.activities
        where activity.activityState == .ended && SpoilerSetting.hidesScore(ofMatch: activity.attributes.matchID) {
            await activity.end(nil, dismissalPolicy: .immediate)
        }
    }

    static func redraw() async {
        for activity in all() {
            var state = activity.content.state
            state.redraw = (state.redraw ?? 0) + 1
            await activity.update(ActivityContent(state: state, staleDate: activity.content.staleDate))
        }
    }
}

/// Where the updates of a followed match come from while Flank is closed: a broadcast channel
/// that `push/` sends to. Everyone who follows the match gets the same one, so the server
/// never learns who does.
struct MatchActivityChannels: Sendable {
    enum Problem: LocalizedError, Equatable {
        case notFollowable
        case unreachable

        var errorDescription: String? {
            switch self {
            case .notFollowable: String(localized: "This match can’t be followed right now.")
            case .unreachable: String(localized: "Live scores can’t be reached right now. Try again in a moment.")
            }
        }
    }

    #if DEBUG
    static let environment = "sandbox"
    #else
    static let environment = "production"
    #endif

    var host = "https://flank-live.chef.ski"
    var session = URLSession.shared

    func channel(forMatch matchID: Int) async throws -> String {
        guard let url = URL(string: "\(host)/v1/\(Self.environment)/matches/\(matchID)/channel") else {
            throw Problem.unreachable
        }
        var request = URLRequest(url: url, timeoutInterval: 15)
        request.httpMethod = "POST"
        guard let (data, response) = try? await session.data(for: request) else { throw Problem.unreachable }
        switch (response as? HTTPURLResponse)?.statusCode {
        case 200:
            struct Answer: Decodable { let channel: String }
            guard let answer = try? JSONDecoder().decode(Answer.self, from: data) else { throw Problem.unreachable }
            return answer.channel
        case 409: throw Problem.notFollowable
        default: throw Problem.unreachable
        }
    }
}

/// Starts, updates and ends the Live Activities of followed matches. The server in `push/`
/// updates them too, which is all they have while Flank is closed.
@MainActor
@Observable
final class MatchActivityController {
    typealias MatchActivity = Activity<MatchActivityAttributes>

    static let shared = MatchActivityController()

    /// Matches with an activity that is still going.
    private(set) var followedMatches: Set<Int> = []
    /// When the last answer passed on was asked for, by match. An activity's own `updatedAt`
    /// only has whole seconds.
    @ObservationIgnored private var lastAskedAt: [Int: Date] = [:]
    @ObservationIgnored private var observers: [String: Task<Void, Never>] = [:]

    /// Whether Live Activities are allowed for Flank in the system Settings.
    var isAllowed: Bool { ActivityAuthorizationInfo().areActivitiesEnabled }

    /// Picks up the activities left from before the app was launched.
    func configure() {
        for activity in MatchActivity.activities { observe(activity) }
        refreshFollowed()
    }

    /// - Parameter now: When `detail` was known to be true.
    func follow(_ detail: V3MatchDetail, now: Date = .now) async throws {
        guard RunningActivities.all(matchID: detail.id).isEmpty else { return }
        // Without a channel the score would stand still once Flank is closed, so rather not start.
        let channel = try await MatchActivityChannels().channel(forMatch: detail.id)
        try start(detail, channel: channel, now: now)
    }

    /// - Parameter channel: Nil for an activity that only changes while Flank is open.
    func start(_ detail: V3MatchDetail, channel: String?, now: Date = .now) throws {
        guard RunningActivities.all(matchID: detail.id).isEmpty else { return }
        let activity = try MatchActivity.request(
            attributes: MatchActivityPlanner.attributes(for: detail),
            content: MatchActivityPlanner.content(MatchActivityPlanner.state(for: detail, now: now), now: now),
            pushType: channel.map { .channel($0) }
        )
        observe(activity)
        refreshFollowed()
        // Starts without pictures instead of waiting for them.
        Task {
            if await MatchActivityArtSaver.save(for: detail) { await redraw() }
        }
    }

    func unfollow(matchID: Int) async {
        await RunningActivities.remove(matchID: matchID)
        refreshFollowed()
    }

    /// Passes a newly loaded match on to the activity that follows it, if any, and ends that
    /// once the match is over.
    ///
    /// - Parameter askedAt: When the match was asked for. An answer that took so long that a
    ///   newer one overtook it is dropped.
    func update(with detail: V3MatchDetail, askedAt: Date) async {
        guard followedMatches.contains(detail.id),
              askedAt >= lastAskedAt[detail.id] ?? .distantPast else { return }
        lastAskedAt[detail.id] = askedAt
        await RunningActivities.update(with: detail, now: askedAt)
        refreshFollowed()
    }

    /// Asks how the followed matches stand: when the app comes back to the foreground, and
    /// along with the live matches. Those lists know no maps, so they can't be used as they are.
    func refresh() async {
        // Gallery activities have synthetic IDs and are driven by demo updates.
        for matchID in followedMatches where matchID > 0 {
            guard let result = try? await V3MatchDetailRepository.shared.detail(
                id: matchID, light: true, forceRefresh: true
            ), !result.isStale else { continue }
            await update(with: result.detail, askedAt: result.askedAt)
        }
    }

    /// Has every activity drawn again, once it may show more or less than before.
    func redraw() async {
        await RunningActivities.removeEndedSpoilers()
        await RunningActivities.redraw()
    }

    // MARK: Pieces

    private func refreshFollowed() {
        let followed = Set(RunningActivities.all().map(\.attributes.matchID))
        if followed != followedMatches { followedMatches = followed }
    }

    /// Notices when an activity is swiped away from the Lock Screen.
    private func observe(_ activity: MatchActivity) {
        guard observers[activity.id] == nil else { return }
        observers[activity.id] = Task { [weak self] in
            for await state in activity.activityStateUpdates {
                self?.refreshFollowed()
                if state == .dismissed { break }
            }
            self?.observers[activity.id] = nil
        }
    }
}
