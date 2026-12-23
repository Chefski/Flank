import Synchronization
import XCTest
@testable import Flank

final class MatchWidgetTests: XCTestCase {
    private let now = Date(timeIntervalSince1970: 1_800_000_000)
    private let sentinels = FavoriteTeam(id: 2, name: "Sentinels", logo: nil)

    // MARK: Next match

    func testNextPrefersAFavouriteOverAnEarlierMatch() {
        let snapshot = upcoming(match(1, teams: [8, 9], startsIn: 1), match(2, teams: [2, 9], startsIn: 5))

        XCTAssertEqual(MatchWidgetPicker.next(in: snapshot, favorites: [sentinels], at: now)?.id, 2)
        XCTAssertEqual(MatchWidgetPicker.next(in: snapshot, favorites: [], at: now)?.id, 1)
    }

    func testNextFallsBackToAnyMatchWhenNoFavouriteIsListed() {
        let snapshot = upcoming(match(1, teams: [8, 9], startsIn: 1))
        XCTAssertEqual(MatchWidgetPicker.next(in: snapshot, favorites: [sentinels], at: now)?.id, 1)
    }

    func testFavouriteWithoutAnIDMatchesByName() {
        var named = match(1, teams: [8, 9], startsIn: 2)
        named.teams?[0] = .init(id: nil, name: " sentinels ")
        let snapshot = upcoming(match(3, teams: [8, 9], startsIn: 1), named)
        XCTAssertEqual(MatchWidgetPicker.next(in: snapshot, favorites: [sentinels], at: now)?.id, 1)
    }

    func testNextMovesOnAfterTheStartGrace() {
        let snapshot = upcoming(match(1, teams: [8, 9], startsIn: 1), match(2, teams: [8, 9], startsIn: 3))
        let start = now.addingTimeInterval(3600)

        XCTAssertEqual(MatchWidgetPicker.next(in: snapshot, favorites: [], at: start.addingTimeInterval(60))?.id, 1)
        XCTAssertEqual(MatchWidgetPicker.next(in: snapshot, favorites: [], at: start.addingTimeInterval(16 * 60))?.id, 2)
    }

    func testNextSkipsMatchesThatAreNotScheduled() {
        var live = match(1, teams: [2, 9], startsIn: 1)
        live.status = "live"
        let snapshot = upcoming(live, match(2, teams: [8, 9], startsIn: 2))
        XCTAssertEqual(MatchWidgetPicker.next(in: snapshot, favorites: [sentinels], at: now)?.id, 2)
    }

    // MARK: Missing start times

    func testMatchesWithoutAStartTimeUseTheCountdown() {
        XCTAssertEqual(start("1h 31m"), .about(now.addingTimeInterval(91 * 60)))
        XCTAssertEqual(start("31m"), .about(now.addingTimeInterval(31 * 60)))
        XCTAssertEqual(start("5d 2h"), .roughly(now.addingTimeInterval(122 * 3600)))
        XCTAssertEqual(start("1mo"), .roughly(now.addingTimeInterval(30 * 86_400)))
        for unreadable in ["", "soon", "5x", "h", "LIVE"] {
            XCTAssertEqual(start(unreadable), .unknown, unreadable)
        }
    }

    func testMatchWithNoTimeAtAllIsStillShownForADay() {
        var timeless = match(1, teams: [2, 9], startsIn: 1)
        timeless.startsAt = nil
        let snapshot = upcoming(timeless)

        XCTAssertEqual(MatchWidgetPicker.next(in: snapshot, favorites: [], at: now.addingTimeInterval(3600))?.id, 1)
        XCTAssertNil(MatchWidgetPicker.next(in: snapshot, favorites: [], at: now.addingTimeInterval(25 * 3600)))
        XCTAssertTrue(
            MatchWidgetPicker.changeDates(live: nil, upcoming: snapshot, after: now)
                .contains(now.addingTimeInterval(24 * 3600))
        )
    }

    func testCountdownMatchGivesWayOnceItsEstimatedStartPassed() {
        let soon = countdownMatch(1, "30m")
        let snapshot = upcoming(soon, countdownMatch(2, "3h 0m"))
        XCTAssertEqual(MatchWidgetPicker.next(in: snapshot, favorites: [], at: now.addingTimeInterval(3600))?.id, 2)
    }

    // MARK: Live

    func testLivePutsFavouritesFirstAndKeepsTheRestInOrder() {
        let snapshot = live(match(1, teams: [8, 9]), match(2, teams: [7, 6]), match(3, teams: [5, 2]))
        XCTAssertEqual(
            MatchWidgetPicker.live(in: snapshot, favorites: [sentinels], at: now).map(\.id),
            [3, 1, 2]
        )
    }

    func testOldScoresAreNotShownAsLive() {
        let snapshot = live(match(1, teams: [8, 9]))
        XCTAssertEqual(MatchWidgetPicker.live(in: snapshot, favorites: [], at: now.addingTimeInterval(3600)).count, 1)
        XCTAssertTrue(MatchWidgetPicker.live(in: snapshot, favorites: [], at: now.addingTimeInterval(3 * 3600)).isEmpty)
        XCTAssertFalse(MatchWidgetPicker.isCurrent(snapshot, at: now.addingTimeInterval(3 * 3600)), "Not \"nothing live\"")
    }

    func testScoresExpireOnTimeHoweverManyMatchesStartFirst() {
        let expiry = now.addingTimeInterval(MatchWidgetPicker.liveLifetime)
        let many = WidgetSnapshot(
            fetchedAt: now,
            matches: (1...30).map { match($0, teams: [8, 9], startsIn: Double($0) / 10) }
        )
        let dates = MatchWidgetPicker.changeDates(live: live(match(99, teams: [8, 9])), upcoming: many, after: now)

        XCTAssertEqual(dates.first, expiry, "Starts hidden behind live scores need no entry")
        XCTAssertTrue(MatchWidgetPicker.changeDates(live: live(), upcoming: many, after: now).contains(expiry))
    }

    // MARK: Wording

    func testTomorrowBecomesTodayAtMidnight() throws {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = try XCTUnwrap(TimeZone(identifier: "Europe/Dublin"))
        let evening = try XCTUnwrap(calendar.date(from: DateComponents(year: 2026, month: 12, day: 22, hour: 23, minute: 30)))
        let midnight = try XCTUnwrap(calendar.date(from: DateComponents(year: 2026, month: 12, day: 23)))
        let start = WidgetMatchStart.exact(evening.addingTimeInterval(90 * 60))

        XCTAssertTrue(start.text(at: evening, calendar: calendar).hasPrefix("Tomorrow"))
        XCTAssertTrue(start.text(at: midnight, calendar: calendar).hasPrefix("Today"))
        XCTAssertTrue(
            MatchWidgetPicker.changeDates(live: nil, upcoming: nil, after: evening, calendar: calendar).contains(midnight)
        )
    }

    func testCountdownInDaysKeepsCountingDown() {
        let countdown = start("5d 2h")
        XCTAssertTrue(countdown.text(at: now).contains("5"), countdown.text(at: now))
        let later = countdown.text(at: now.addingTimeInterval(3 * 86_400))
        XCTAssertTrue(later.contains("2"), later)
        XCTAssertEqual(countdown.text(at: now.addingTimeInterval(123 * 3600)), "Starting now")
    }

    // MARK: Refreshing

    func testRefreshIsFrequentOnlyWhileSomethingIsLive() {
        let nothingLive = live()
        let playing = live(match(1, teams: [8, 9]))
        XCTAssertEqual(refreshMinutes(live: playing, upcoming: nil), 15)
        XCTAssertEqual(refreshMinutes(live: nothingLive, upcoming: nil), 60)
        XCTAssertEqual(
            refreshMinutes(live: nothingLive, upcoming: upcoming(match(2, teams: [8, 9], startsIn: 0.5))),
            35,
            "Shortly after the next match should have started"
        )
        XCTAssertEqual(
            refreshMinutes(live: nothingLive, upcoming: upcoming(match(2, teams: [8, 9], startsIn: 0.05))),
            15,
            "Never sooner than the refresh budget allows"
        )
        XCTAssertEqual(refreshMinutes(live: playing, upcoming: nil, failed: true), 30)
    }

    // MARK: Data

    func testDecodesAPIListAndSkipsUnreadableMatches() throws {
        let matches = try WidgetMatchDecoder.response(Data("""
        {"api_version": "3", "data": [
          {"id": 5, "status": "scheduled", "status_text": "1h 31m", "starts_at": null,
           "display": {"date": null, "time": null, "relative": "1h 31m"},
           "event": {"name": "Cup", "stage": "Main Event"},
           "teams": [{"id": 2, "name": "Sentinels", "score": null, "is_winner": false,
                      "image": {"url": "//owcdn.net/a.png", "light_url": null, "dark_url": "https://owcdn.net/d.png"}},
                     {"id": null, "name": "TBD"}]},
          {"status": "scheduled"},
          {"id": 6, "status": "live", "starts_at": "2026-12-22T10:00:00Z"}
        ], "meta": {}}
        """.utf8))

        XCTAssertEqual(matches.map(\.id), [5, 6])
        XCTAssertEqual(matches[0].firstTeam?.logo(dark: false)?.absoluteString, "https://owcdn.net/a.png")
        XCTAssertEqual(matches[0].firstTeam?.logo(dark: true)?.absoluteString, "https://owcdn.net/d.png")
        XCTAssertEqual(matches[0].secondTeam?.displayName, "TBD")
        XCTAssertNotNil(matches[1].startsAt)
    }

    func testReadsTheListTheAppSaves() throws {
        let response = try VLRAPI.decoder.decode([V3Match].self, from: Data("""
        [{"id": 7, "source": "upcoming", "url": "https://www.vlr.gg/7", "status": "scheduled",
          "starts_at": "2026-12-22T10:00:00Z", "display": {"relative": "2h 5m"},
          "event": {"name": "Cup"}, "teams": [{"id": 2, "name": "Sentinels"}]}]
        """.utf8))
        let saved = try WidgetMatchDecoder.savedList(VLRAPI.encoder.encode(response))

        XCTAssertEqual(saved.first?.id, 7)
        XCTAssertEqual(saved.first?.startsAt, response.first?.startsAt)
        XCTAssertEqual(saved.first?.display?.relative, "2h 5m")
        XCTAssertEqual(saved.first?.firstTeam?.id, 2)
    }

    func testUpcomingSavedBeforeTheWidgetsExistedIsCopiedWithItsAge() throws {
        let root = FileManager.default.temporaryDirectory.appending(path: UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        let cache = ListCache(directory: root.appending(path: "ListCache"))
        cache.save([match(1, teams: [2, 9])], forKey: "v3.matches.upcoming")
        let savedAt = Date(timeIntervalSince1970: 1_700_000_000)
        try FileManager.default.setAttributes(
            [.modificationDate: savedAt],
            ofItemAtPath: root.appending(path: "ListCache/v3.matches.upcoming.json").path
        )
        let store = WidgetStore(directory: root.appending(path: "Widgets"))

        cache.save([match(3, teams: [2, 9])], forKey: "v3.matches.live_score")

        MatchWidgetBridge.seedUpcoming(from: cache, into: store)
        XCTAssertEqual(store.snapshot(.upcoming)?.fetchedAt, savedAt)
        XCTAssertNil(store.snapshot(.live), "Saved scores may be older than their file")
        XCTAssertEqual(store.snapshot(.upcoming)?.matches.map(\.id), [1])

        cache.save([match(5, teams: [2, 9])], forKey: "v3.matches.upcoming")
        MatchWidgetBridge.seedUpcoming(from: cache, into: store)
        XCTAssertEqual(store.snapshot(.upcoming)?.matches.map(\.id), [1], "Only fills a missing list")
    }

    func testListsMigratedFromOldVersionsNeverLookFresh() throws {
        let root = FileManager.default.temporaryDirectory.appending(path: UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        let suite = "MatchWidgetTests.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        defaults.set(try VLRAPI.encoder.encode([match(1, teams: [2, 9])]), forKey: "v3.matches.upcoming")
        let cache = ListCache(directory: root.appending(path: "ListCache"))
        let store = WidgetStore(directory: root.appending(path: "Widgets"))

        // Two launches: the second finds the migrated file already there.
        for _ in 1...2 {
            cache.migrateLegacyEntries(from: defaults)
            MatchWidgetBridge.seedUpcoming(from: cache, into: store)
            XCTAssertNil(store.snapshot(.upcoming))
        }
        XCTAssertEqual(cache.load([WidgetMatch].self, forKey: "v3.matches.upcoming")?.map(\.id), [1])
    }

    /// During an outage the API repeats old scores; they mustn't get a new "Updated" time.
    func testListsTheAPIRepeatsAreNotPassedToWidgets() throws {
        let directory = FileManager.default.temporaryDirectory.appending(path: UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: directory) }
        let passedOn = Mutex<[String]>([])
        let cache = ListCache(directory: directory, onSave: { _, key in passedOn.withLock { $0.append(key) } })

        cache.save([match(1, teams: [2, 9])], forKey: "fresh")
        cache.save([match(1, teams: [2, 9])], forKey: "stale", isStale: true)
        XCTAssertEqual(passedOn.withLock { $0 }, ["fresh"])
        XCTAssertNotNil(cache.savedData(forKey: "fresh"))
        XCTAssertNil(cache.savedData(forKey: "stale"), "Its age is unknown")
        XCTAssertEqual(cache.load([WidgetMatch].self, forKey: "stale")?.map(\.id), [1], "The app still shows it")

        let url = try XCTUnwrap(URL(string: "https://example.test"))
        for (headers, expected) in [(["X-Data-Stale": "1"], true), ([:], false)] {
            let response = try XCTUnwrap(
                HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: headers)
            )
            XCTAssertEqual(FlankAPIHost.isStale(response), expected)
        }
    }

    func testStoreKeepsTheNewestList() {
        let directory = FileManager.default.temporaryDirectory.appending(path: UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: directory) }
        let store = WidgetStore(directory: directory)
        let first = WidgetSnapshot(fetchedAt: now, matches: [match(1, teams: [2, 9])])

        XCTAssertTrue(store.save(first, as: .live))
        XCTAssertTrue(store.save(WidgetSnapshot(fetchedAt: now.addingTimeInterval(30), matches: first.matches), as: .live))
        XCTAssertEqual(store.snapshot(.live)?.fetchedAt, now.addingTimeInterval(30))
        XCTAssertFalse(store.save(WidgetSnapshot(fetchedAt: now, matches: []), as: .live), "Older than the saved list")
        XCTAssertEqual(store.snapshot(.live)?.matches.map(\.id), [1])
        XCTAssertNil(store.snapshot(.upcoming))

        XCTAssertFalse(WidgetStore(directory: nil).save(first, as: .live), "No App Group: nothing saved, no crash")
    }

    // MARK: Links

    func testMatchLinkRoundTripsAndRejectsOtherURLs() throws {
        let url = try XCTUnwrap(MatchLink.url(matchID: 712826))
        XCTAssertEqual(MatchLink.matchID(from: url), 712826)
        for other in ["flank://team/1", "flank://match", "flank://match/x", "flank://match/-1",
                      "flank://match/1/2", "https://match/1"] {
            XCTAssertNil(MatchLink.matchID(from: try XCTUnwrap(URL(string: other))), other)
        }
    }

    func testMatchListLink() throws {
        XCTAssertTrue(MatchLink.isMatchList(try XCTUnwrap(URL(string: "flank://matches"))))
        for other in ["flank://match/1", "https://matches", "flank://rankings"] {
            XCTAssertFalse(MatchLink.isMatchList(try XCTUnwrap(URL(string: other))), other)
        }
    }

    // MARK: Favourites

    @MainActor
    func testFavouritesAreCopiedWithoutLeavingTheAppsOwnStore() throws {
        let suite = "MatchWidgetTests.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        FavoriteTeamsStore(defaults: defaults, cloud: nil)
            .setFavorite(true, teamID: 2, name: "Sentinels", logo: nil)

        // The next launch, now with a widget to copy to: existing favourites go along.
        var copied: Data?
        let store = FavoriteTeamsStore(defaults: defaults, cloud: nil, onSave: { copied = $0 })
        XCTAssertEqual(FavoriteTeamRecord.favorites(from: copied).map(\.id), [2])
        XCTAssertNotNil(defaults.data(forKey: FavoriteTeamsStore.storageKey))

        store.setFavorite(false, teamID: 2, name: "Sentinels", logo: nil)
        XCTAssertTrue(FavoriteTeamRecord.favorites(from: copied).isEmpty, "A removed team must not stay a favourite")
    }

    // MARK: Packaging

    /// App Store Connect wants an extension's version to match its app's.
    func testWidgetExtensionHasTheAppsVersion() throws {
        let plugIns = try XCTUnwrap(Bundle.main.builtInPlugInsURL)
        let widgets = try XCTUnwrap(Bundle(url: plugIns.appending(path: "FlankWidgets.appex")))
        for key in ["CFBundleShortVersionString", "CFBundleVersion"] {
            XCTAssertEqual(
                widgets.object(forInfoDictionaryKey: key) as? String,
                Bundle.main.object(forInfoDictionaryKey: key) as? String,
                key
            )
        }
    }

    /// A font missing from the extension silently falls back to the system's.
    func testWidgetExtensionBundlesItsFonts() throws {
        let plugIns = try XCTUnwrap(Bundle.main.builtInPlugInsURL)
        let widgets = try XCTUnwrap(Bundle(url: plugIns.appending(path: "FlankWidgets.appex")))
        let fonts = try XCTUnwrap(widgets.object(forInfoDictionaryKey: "UIAppFonts") as? [String])
        XCTAssertFalse(fonts.isEmpty)
        for font in fonts {
            XCTAssertNotNil(widgets.url(forResource: font, withExtension: nil), font)
        }
    }

    // MARK: Helpers

    private func match(_ id: Int, teams: [Int], startsIn hours: Double? = nil) -> WidgetMatch {
        WidgetMatch(
            id: id,
            status: hours == nil ? "live" : "scheduled",
            startsAt: hours.map { now.addingTimeInterval($0 * 3600) },
            teams: teams.map { .init(id: $0, name: "Team \($0)") }
        )
    }

    private func countdownMatch(_ id: Int, _ relative: String) -> WidgetMatch {
        WidgetMatch(id: id, status: "scheduled", display: .init(relative: relative))
    }

    private func start(_ relative: String) -> WidgetMatchStart {
        WidgetMatchStart(countdownMatch(1, relative), fetchedAt: now)
    }

    private func upcoming(_ matches: WidgetMatch...) -> WidgetSnapshot {
        WidgetSnapshot(fetchedAt: now, matches: matches)
    }

    private func live(_ matches: WidgetMatch...) -> WidgetSnapshot {
        WidgetSnapshot(fetchedAt: now, matches: matches)
    }

    private func refreshMinutes(live: WidgetSnapshot?, upcoming: WidgetSnapshot?, failed: Bool = false) -> Double {
        MatchWidgetPicker.refreshDate(showsLive: true, live: live, upcoming: upcoming, failed: failed, now: now)
            .timeIntervalSince(now) / 60
    }
}
