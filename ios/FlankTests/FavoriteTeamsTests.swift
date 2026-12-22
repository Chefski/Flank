import XCTest
@testable import Flank

@MainActor
final class FavoriteTeamsTests: XCTestCase {
    private var defaults: UserDefaults!
    private var suiteName: String!
    private var clock = Date(timeIntervalSince1970: 1_000_000)

    override func setUp() {
        super.setUp()
        suiteName = "FavoriteTeamsTests.\(UUID().uuidString)"
        defaults = UserDefaults(suiteName: suiteName)
    }

    override func tearDown() {
        defaults.removePersistentDomain(forName: suiteName)
        super.tearDown()
    }

    private func makeStore() -> FavoriteTeamsStore {
        FavoriteTeamsStore(defaults: defaults, cloud: nil, now: { [unowned self] in clock })
    }

    func testToggleAddsAndRemovesFavorite() {
        let store = makeStore()
        store.toggle(teamID: 2, name: "Sentinels", logo: nil)
        XCTAssertTrue(store.isFavorite(2))
        XCTAssertEqual(store.teams.map(\.name), ["Sentinels"])

        clock += 1
        store.toggle(teamID: 2, name: "Sentinels", logo: nil)
        XCTAssertFalse(store.isFavorite(2))
        XCTAssertTrue(store.teams.isEmpty)
    }

    func testFavoritesPersistAcrossLaunchesSortedByName() {
        let store = makeStore()
        store.setFavorite(true, teamID: 1, name: "Team Liquid", logo: "liquid.png")
        store.setFavorite(true, teamID: 2, name: "fnatic", logo: nil)

        let relaunched = makeStore()
        XCTAssertEqual(relaunched.teams.map(\.name), ["fnatic", "Team Liquid"])
        XCTAssertEqual(relaunched.teams.last?.logo, "liquid.png")
    }

    func testRefreshDetailsUpdatesOnlyFavorites() {
        let store = makeStore()
        store.setFavorite(true, teamID: 1, name: "Old Name", logo: "old.png")
        store.refreshDetails(teamID: 1, name: "New Name", logo: nil)
        store.refreshDetails(teamID: 99, name: "Not Followed", logo: nil)

        XCTAssertEqual(store.teams, [FavoriteTeam(id: 1, name: "New Name", logo: "old.png")])
    }

    func testMergeKeepsNewestRecordPerTeam() {
        let base = Date(timeIntervalSince1970: 1_000)
        let removedOnPhone = FavoriteTeamRecord(id: 1, name: "A", logo: nil, isFavorite: false, updatedAt: base + 10)
        let staleOnPad = FavoriteTeamRecord(id: 1, name: "A", logo: nil, isFavorite: true, updatedAt: base)
        let addedOnPad = FavoriteTeamRecord(id: 2, name: "B", logo: nil, isFavorite: true, updatedAt: base + 5)

        let merged = FavoriteTeamRecord.merge([removedOnPhone], [staleOnPad, addedOnPad], now: base + 20)

        XCTAssertEqual(merged, [removedOnPhone, addedOnPad])
    }

    func testMergeDropsExpiredTombstones() {
        let base = Date(timeIntervalSince1970: 1_000)
        let tombstone = FavoriteTeamRecord(id: 1, name: "A", logo: nil, isFavorite: false, updatedAt: base)

        XCTAssertEqual(FavoriteTeamRecord.merge([tombstone], [], now: base + 50, tombstoneLifetime: 100), [tombstone])
        XCTAssertEqual(FavoriteTeamRecord.merge([tombstone], [], now: base + 150, tombstoneLifetime: 100), [])
    }
}

final class MatchReminderPlannerTests: XCTestCase {
    private let now = Date(timeIntervalSince1970: 1_800_000_000)
    private let sentinels = FavoriteTeam(id: 2, name: "Sentinels", logo: nil)

    private func candidate(
        id: Int,
        startsIn minutes: Double?,
        status: V3MatchStatus = .scheduled,
        teams: [MatchReminderCandidate.Team] = [.init(id: 2, name: "Sentinels"), .init(id: 1034, name: "NRG")]
    ) -> MatchReminderCandidate {
        MatchReminderCandidate(
            matchID: id,
            status: status,
            startsAt: minutes.map { now.addingTimeInterval($0 * 60) },
            eventName: "VCT 2027: Americas Kickoff",
            teams: teams
        )
    }

    func testSchedulesOnlyScheduledMatchesWithFavoriteAndStartTime() {
        let reminders = MatchReminderPlanner.plan(
            candidates: [
                candidate(id: 1, startsIn: 120),
                candidate(id: 2, startsIn: 120, status: .live),
                candidate(id: 3, startsIn: nil),
                candidate(id: 4, startsIn: 120, teams: [.init(id: 5, name: "FNATIC"), .init(id: 6, name: "NAVI")]),
                candidate(id: 1, startsIn: 120),
            ],
            favorites: [sentinels],
            leadTime: .fifteenMinutes,
            now: now
        )

        XCTAssertEqual(reminders.map(\.matchID), [1])
        XCTAssertEqual(reminders.first?.identifier, "match-1")
        XCTAssertEqual(reminders.first?.title, "Sentinels vs NRG starts in 15 min")
        XCTAssertEqual(reminders.first?.body, "VCT 2027: Americas Kickoff")
    }

    func testNoFavoritesSchedulesNothing() {
        XCTAssertTrue(
            MatchReminderPlanner.plan(
                candidates: [candidate(id: 1, startsIn: 120)],
                favorites: [],
                leadTime: .atStart,
                now: now
            ).isEmpty
        )
    }

    func testFireDateSubtractsLeadTimeAndSkipsPastReminders() {
        let candidates = [candidate(id: 1, startsIn: 90), candidate(id: 2, startsIn: 30)]

        let oneHour = MatchReminderPlanner.plan(candidates: candidates, favorites: [sentinels], leadTime: .oneHour, now: now)
        XCTAssertEqual(oneHour.map(\.matchID), [1])
        XCTAssertEqual(oneHour.first?.fireDate, now.addingTimeInterval(30 * 60))
        XCTAssertEqual(oneHour.first?.title, "Sentinels vs NRG starts in 1 hour")

        let atStart = MatchReminderPlanner.plan(candidates: candidates, favorites: [sentinels], leadTime: .atStart, now: now)
        XCTAssertEqual(atStart.map(\.matchID), [2, 1])
        XCTAssertEqual(atStart.first?.fireDate, now.addingTimeInterval(30 * 60))
        XCTAssertEqual(atStart.first?.title, "Sentinels vs NRG starts now")
    }

    func testOrdersNearestFirstAndCapsAtLimit() {
        let candidates = (1...80).reversed().map { candidate(id: $0, startsIn: Double($0) * 60) }

        let reminders = MatchReminderPlanner.plan(
            candidates: candidates,
            favorites: [sentinels],
            leadTime: .fifteenMinutes,
            now: now
        )

        XCTAssertEqual(reminders.count, MatchReminderPlanner.pendingLimit)
        XCTAssertEqual(reminders.map(\.matchID), Array(1...MatchReminderPlanner.pendingLimit))
    }

    func testTeamWithoutIDMatchesFavoriteByName() {
        let unnamedOpponent = candidate(
            id: 7,
            startsIn: 120,
            teams: [.init(id: nil, name: " sentinels "), .init(id: nil, name: "")]
        )
        let otherTeamSameName = candidate(
            id: 8,
            startsIn: 120,
            teams: [.init(id: 99, name: "Sentinels"), .init(id: 5, name: "FNATIC")]
        )

        let reminders = MatchReminderPlanner.plan(
            candidates: [unnamedOpponent, otherTeamSameName],
            favorites: [sentinels],
            leadTime: .fifteenMinutes,
            now: now
        )

        XCTAssertEqual(reminders.map(\.matchID), [7])
        XCTAssertEqual(reminders.first?.title, "sentinels vs TBD starts in 15 min")
    }

    func testFavoriteMatcherUsesTheNameOnlyWithoutAnID() {
        let matcher = FavoriteTeamMatcher([sentinels, FavoriteTeam(id: 3, name: "", logo: nil)])

        XCTAssertTrue(matcher.matches(id: 2, name: "SEN"))
        XCTAssertTrue(matcher.matches(id: nil, name: " sentinels "))
        XCTAssertFalse(matcher.matches(id: 99, name: "Sentinels"))
        XCTAssertFalse(matcher.matches(id: nil, name: ""), "A blank name identifies no team")
    }

    @MainActor
    func testTriggerComponentsPinTheInstantAcrossTimeZones() throws {
        let fireDate = Date(timeIntervalSince1970: 1_800_000_000)
        let components = MatchReminderScheduler.triggerComponents(for: fireDate)

        XCTAssertEqual(components.timeZone, .gmt)
        // Resolving with a calendar in another zone still lands on the same instant.
        var warsaw = Calendar(identifier: .gregorian)
        warsaw.timeZone = try XCTUnwrap(TimeZone(identifier: "Europe/Warsaw"))
        XCTAssertEqual(warsaw.date(from: components), fireDate)
        var tokyo = Calendar(identifier: .gregorian)
        tokyo.timeZone = try XCTUnwrap(TimeZone(identifier: "Asia/Tokyo"))
        XCTAssertEqual(tokyo.date(from: components), fireDate)
    }

    func testReminderTeamsRoundTripThroughUserInfo() {
        let teams = [
            MatchReminderCandidate.Team(id: 2, name: "Sentinels"),
            MatchReminderCandidate.Team(id: nil, name: "TBD"),
        ]
        let userInfo: [AnyHashable: Any] = MatchReminderPlanner.userInfo(for: teams)
        XCTAssertEqual(MatchReminderPlanner.teams(fromUserInfo: userInfo), teams)
        XCTAssertNil(MatchReminderPlanner.teams(fromUserInfo: ["matchID": 7]))
    }

    func testMatchIDIsReadFromUserInfo() {
        XCTAssertEqual(MatchReminderPlanner.matchID(fromUserInfo: ["matchID": 802312]), 802312)
        XCTAssertNil(MatchReminderPlanner.matchID(fromUserInfo: ["teamIDs": [1, 2]]))
    }

    @MainActor
    func testRouterKeepsTheLatestMatchUntilTaken() {
        let router = MatchRouter()
        router.open(matchID: 1, source: "test")
        router.open(matchID: 2, source: "test")

        let first = router.take()
        XCTAssertEqual(first?.matchID, 2)
        XCTAssertNil(router.take())

        router.open(matchID: 2, source: "test")
        let second = router.take()
        XCTAssertEqual(second?.matchID, 2)
        XCTAssertNotEqual(first, second, "Asking for the same match again must navigate again")
    }
}
