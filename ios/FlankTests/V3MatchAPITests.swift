import XCTest
@testable import Flank

final class V3MatchAPITests: XCTestCase {
    func testScheduledMatchDecodesNullableDetails() throws {
        let envelope = try decodeDetail(scheduledPayload)

        XCTAssertEqual(envelope.apiVersion, "3")
        XCTAssertEqual(envelope.data.id, 712826)
        XCTAssertEqual(envelope.data.status, .scheduled)
        XCTAssertNil(envelope.data.startsAt)
        XCTAssertNil(envelope.data.patch)
        XCTAssertTrue(envelope.data.games.isEmpty)
        XCTAssertEqual(envelope.data.teams.count, 2)
        XCTAssertNil(envelope.data.teams[0].score)
    }

    func testLiveMatchDecodesPartialMapData() throws {
        let detail = try decodeDetail(livePayload).data

        XCTAssertEqual(detail.status, .live)
        XCTAssertEqual(detail.games.count, 1)
        XCTAssertNil(detail.games[0].mapName)
        XCTAssertEqual(detail.games[0].status, .inProgress)
        XCTAssertEqual(detail.games[0].score.team1, 6)
        XCTAssertNil(detail.games[0].score.team2)
        XCTAssertNil(detail.games[0].players.team1[0].rating)
        XCTAssertEqual(detail.games[0].players.team1[0].agent, "Omen")
        XCTAssertTrue(detail.games[0].rounds.isEmpty)
    }

    func testCompletedMatchDecodesAllDetailSections() throws {
        let detail = try decodeDetail(completedPayload).data

        XCTAssertEqual(detail.status, .completed)
        XCTAssertEqual(detail.patch, "13.01")
        XCTAssertEqual(detail.mapVetos, "Alpha pick Lotus; Beta pick Haven")
        XCTAssertEqual(detail.streams.first?.platform, "twitch")
        XCTAssertEqual(detail.vods.first?.mapNumber, 1)
        XCTAssertEqual(detail.games.first?.mapName, "Lotus")
        XCTAssertEqual(detail.games.first?.sideScores.team1.attack, 5)
        XCTAssertEqual(detail.games.first?.players.team1.first?.averageCombatScore, 242)
        XCTAssertEqual(detail.games.first?.rounds.first?.methodCode, "elim")
        XCTAssertEqual(detail.economy.first?.full.wins, 3)
        XCTAssertEqual(detail.performance.advancedStats.first?.multiKills.three, 1)
        XCTAssertEqual(detail.performance.advancedStats.first?.clutches.oneVsOne, 1)
        XCTAssertEqual(detail.headToHead.first?.id, 644674)
    }

    func testRFC3339TimestampWithFractionalSeconds() throws {
        let detail = try decodeDetail(
            scheduledPayload.replacingOccurrences(
                of: "\"starts_at\": null",
                with: "\"starts_at\": \"2026-07-30T11:00:00.125Z\""
            )
        ).data

        let startsAt = try XCTUnwrap(detail.startsAt)
        XCTAssertEqual(startsAt.timeIntervalSince1970, 1_785_409_200.125, accuracy: 0.001)
    }

    func testMissingOptionalFieldsRemainNil() throws {
        let detail = try decodeDetail(scheduledPayload).data

        XCTAssertNil(detail.statsID)
        XCTAssertNil(detail.dateText)
        XCTAssertNil(detail.format)
        XCTAssertNil(detail.event.stageSlug)
        XCTAssertNil(detail.teams[0].countryCode)
    }

    func testInvalidPayloadFailsDecoding() {
        let invalid = scheduledPayload.replacingOccurrences(of: "\"id\": 712826", with: "\"id\": \"not-an-integer\"")

        XCTAssertThrowsError(try decodeDetail(invalid))
    }

    func testHTTPErrorPreservesStatusAndRetryability() async throws {
        StubURLProtocol.handler = { request in
            XCTAssertEqual(request.url?.path, "/v3/matches")
            XCTAssertEqual(request.url?.query, "q=results")
            let response = try XCTUnwrap(HTTPURLResponse(
                url: try XCTUnwrap(request.url),
                statusCode: 503,
                httpVersion: nil,
                headerFields: nil
            ))
            return (response, Data())
        }
        defer { StubURLProtocol.handler = nil }

        let client = VLRAPIClient(
            configuration: .init(host: "https://example.test"),
            session: stubSession()
        )

        do {
            _ = try await client.fetchMatches(query: .results)
            XCTFail("Expected an HTTP error")
        } catch let error as VLRAPIError {
            XCTAssertEqual(error, .httpStatus(503))
            XCTAssertTrue(error.isRetryable)
        }
    }

    func testInvalidHTTPPayloadReturnsDecodingError() async throws {
        StubURLProtocol.handler = { request in
            let response = try XCTUnwrap(HTTPURLResponse(
                url: try XCTUnwrap(request.url),
                statusCode: 200,
                httpVersion: nil,
                headerFields: nil
            ))
            return (response, Data("{\"api_version\":\"3\",\"data\":{}}".utf8))
        }
        defer { StubURLProtocol.handler = nil }

        let client = VLRAPIClient(
            configuration: .init(host: "https://example.test"),
            session: stubSession()
        )

        do {
            _ = try await client.fetchMatches(query: .upcoming)
            XCTFail("Expected a decoding error")
        } catch let error as VLRAPIError {
            guard case .requestFailed(let message) = error else {
                return XCTFail("Unexpected error: \(error)")
            }
            XCTAssertTrue(message?.contains("could not be decoded") == true)
        }
    }

    func testRepositoryDeduplicatesAndReusesCachedDetail() async throws {
        let counter = CallCounter()
        let detail = try decodeDetail(completedPayload).data
        let repository = V3MatchDetailRepository(loader: { id, _ in
            XCTAssertEqual(id, detail.id)
            await counter.increment()
            try await Task.sleep(for: .milliseconds(80))
            return (detail, false)
        })

        async let first = repository.detail(id: detail.id)
        async let second = repository.detail(id: detail.id)
        let results = try await (first, second)

        XCTAssertEqual(results.0.detail.id, detail.id)
        XCTAssertEqual(results.1.detail.id, detail.id)
        let callsAfterConcurrentRequests = await counter.value
        XCTAssertEqual(callsAfterConcurrentRequests, 1)

        let cached = try await repository.detail(id: detail.id)
        XCTAssertFalse(cached.isStale)
        let callsAfterCacheHit = await counter.value
        XCTAssertEqual(callsAfterCacheHit, 1)
    }

    func testRepositoryCancelsUnderlyingRequestWhenLastWaiterCancels() async throws {
        let cancellation = XCTestExpectation(description: "Loader cancelled")
        let detail = try decodeDetail(scheduledPayload).data
        let repository = V3MatchDetailRepository(loader: { _, _ in
            do {
                try await Task.sleep(for: .seconds(30))
                return (detail, false)
            } catch is CancellationError {
                cancellation.fulfill()
                throw CancellationError()
            }
        })

        let task = Task { try await repository.detail(id: 712826) }
        await Task.yield()
        task.cancel()

        do {
            _ = try await task.value
            XCTFail("Expected cancellation")
        } catch is CancellationError {
            // Expected.
        }
        await fulfillment(of: [cancellation], timeout: 1)
    }

    func testExpiredCacheFallsBackToStaleDetailOnNetworkError() async throws {
        let clock = LockedClock(Date(timeIntervalSince1970: 1_000))
        let counter = CallCounter()
        let detail = try decodeDetail(scheduledPayload).data
        let repository = V3MatchDetailRepository(
            cacheTTL: 300,
            now: { clock.now },
            loader: { _, _ in
                let call = await counter.increment()
                if call == 1 { return (detail, false) }
                throw VLRAPIError.transport(.notConnectedToInternet)
            }
        )

        let fresh = try await repository.detail(id: detail.id)
        XCTAssertFalse(fresh.isStale)

        clock.advance(by: 301)
        let stale = try await repository.detail(id: detail.id)
        XCTAssertTrue(stale.isStale)
        XCTAssertEqual(stale.detail.id, detail.id)
        let calls = await counter.value
        XCTAssertEqual(calls, 2)
    }

    func testLightDetailIsCachedApartFromFullDetail() async throws {
        let loads = LoadLog()
        let detail = try decodeDetail(completedPayload).data
        let repository = V3MatchDetailRepository(loader: { _, light in
            loads.append(light)
            return (detail, false)
        })

        // A light result never answers a request for the full detail…
        _ = try await repository.detail(id: detail.id, light: true)
        _ = try await repository.detail(id: detail.id, light: true)
        XCTAssertEqual(loads.values, [true])
        _ = try await repository.detail(id: detail.id)
        XCTAssertEqual(loads.values, [true, false])

        // …while a cached full detail answers a light request.
        let other = V3MatchDetailRepository(loader: { _, light in
            loads.append(light)
            return (detail, false)
        })
        _ = try await other.detail(id: detail.id)
        _ = try await other.detail(id: detail.id, light: true)
        XCTAssertEqual(loads.values, [true, false, false])
    }

    func testFetchMatchDetailSendsLightFlag() async throws {
        let detailJSON = scheduledPayload
        StubURLProtocol.handler = { request in
            XCTAssertEqual(request.url?.path, "/v3/matches/712826")
            XCTAssertEqual(request.url?.query, "light=true")
            let response = try XCTUnwrap(HTTPURLResponse(
                url: try XCTUnwrap(request.url),
                statusCode: 200,
                httpVersion: nil,
                headerFields: nil
            ))
            return (response, Data(detailJSON.utf8))
        }
        defer { StubURLProtocol.handler = nil }

        let client = VLRAPIClient(configuration: .init(host: "https://example.test"), session: stubSession())
        let answer = try await client.fetchMatchDetail(id: 712826, light: true)
        XCTAssertEqual(answer.detail.id, 712826)
        XCTAssertFalse(answer.isStale)
    }

    func testAnswerTheAPIOnlyRepeatsCountsAsSavedAndIsAskedForAgain() async throws {
        let clock = LockedClock(Date(timeIntervalSince1970: 1_000))
        let counter = CallCounter()
        let live = try decodeDetail(livePayload).data
        let repository = V3MatchDetailRepository(now: { clock.now }, loader: { _, _ in
            let call = await counter.increment()
            return (live, call == 1)
        })

        let repeated = try await repository.detail(id: live.id)
        XCTAssertTrue(repeated.isStale)
        clock.advance(by: 5)
        let fresh = try await repository.detail(id: live.id)
        XCTAssertFalse(fresh.isStale)
        XCTAssertEqual(fresh.askedAt, clock.now)
        clock.advance(by: 5)
        let cached = try await repository.detail(id: live.id)
        XCTAssertEqual(cached.askedAt, fresh.askedAt, "Keeps the time of the answer, not of the question")
    }

    func testLiveDetailExpiresAfterThirtySeconds() async throws {
        let clock = LockedClock(Date(timeIntervalSince1970: 1_785_400_000))
        let counter = CallCounter()
        let live = try decodeDetail(livePayload).data
        let repository = V3MatchDetailRepository(now: { clock.now }, loader: { _, _ in
            await counter.increment()
            return (live, false)
        })

        _ = try await repository.detail(id: live.id)
        clock.advance(by: 20)
        _ = try await repository.detail(id: live.id)
        var calls = await counter.value
        XCTAssertEqual(calls, 1)

        clock.advance(by: 11)
        _ = try await repository.detail(id: live.id)
        calls = await counter.value
        XCTAssertEqual(calls, 2)
    }

    func testRepeatedAnswerIsThereToFallBackOn() async throws {
        let counter = CallCounter()
        let live = try decodeDetail(livePayload).data
        let repository = V3MatchDetailRepository(loader: { _, _ in
            if await counter.increment() == 1 { return (live, true) }
            throw VLRAPIError.transport(.notConnectedToInternet)
        })

        _ = try await repository.detail(id: live.id)
        let fallback = try await repository.detail(id: live.id)
        XCTAssertTrue(fallback.isStale)
        let calls = await counter.value
        XCTAssertEqual(calls, 2, "A repeated answer is never fresh enough to skip asking")
    }

    func testRepeatedAnswerOnlyReplacesAnOldDetail() async throws {
        let clock = LockedClock(Date(timeIntervalSince1970: 1_785_400_000))
        let counter = CallCounter()
        let live = try decodeDetail(livePayload).data
        let repository = V3MatchDetailRepository(now: { clock.now }, loader: { _, _ in
            (live, await counter.increment() > 1)
        })

        let first = try await repository.detail(id: live.id)
        clock.advance(by: 60)
        let recent = try await repository.detail(id: live.id)
        XCTAssertTrue(recent.isStale)
        XCTAssertEqual(recent.askedAt, first.askedAt)
        clock.advance(by: 600)
        let later = try await repository.detail(id: live.id)
        XCTAssertTrue(later.isStale)
        XCTAssertEqual(later.askedAt, clock.now)
    }

    func testScheduledDetailPastItsStartUsesTheLiveTTL() throws {
        let scheduled = try decodeDetail(
            scheduledPayload.replacingOccurrences(
                of: "\"starts_at\": null",
                with: "\"starts_at\": \"2026-07-30T11:00:00Z\""
            )
        ).data
        let startsAt = try XCTUnwrap(scheduled.startsAt)

        XCTAssertFalse(scheduled.mayBeLive(now: startsAt.addingTimeInterval(-60)))
        XCTAssertTrue(scheduled.mayBeLive(now: startsAt.addingTimeInterval(60)))
        XCTAssertFalse(try decodeDetail(completedPayload).data.mayBeLive(now: startsAt))
        XCTAssertTrue(try decodeDetail(livePayload).data.mayBeLive(now: startsAt))
    }

    func testMatchDetailAutoRefreshPolicy() throws {
        let now = Date(timeIntervalSince1970: 1_785_409_200)
        let live = try decodeDetail(livePayload).data

        // Counted from when the last fetch finished; overdue refreshes run at once.
        XCTAssertEqual(
            MatchDetailAutoRefresh.delay(for: live, lastFetchFinishedAt: now.addingTimeInterval(-10), isFailing: false, now: now),
            20
        )
        XCTAssertEqual(
            MatchDetailAutoRefresh.delay(for: live, lastFetchFinishedAt: now.addingTimeInterval(-300), isFailing: false, now: now),
            0
        )
        // Failing refreshes back off.
        XCTAssertEqual(
            MatchDetailAutoRefresh.delay(for: live, lastFetchFinishedAt: now.addingTimeInterval(-10), isFailing: true, now: now),
            110
        )

        // A scheduled match waits for its start, then polls like a live one.
        let scheduled = try decodeDetail(
            scheduledPayload.replacingOccurrences(
                of: "\"starts_at\": null",
                with: "\"starts_at\": \"2026-07-30T11:00:00Z\""
            )
        ).data
        let startsAt = try XCTUnwrap(scheduled.startsAt)
        XCTAssertEqual(
            MatchDetailAutoRefresh.delay(for: scheduled, lastFetchFinishedAt: nil, isFailing: false, now: startsAt.addingTimeInterval(-600)),
            600
        )
        XCTAssertEqual(
            MatchDetailAutoRefresh.delay(for: scheduled, lastFetchFinishedAt: startsAt, isFailing: false, now: startsAt.addingTimeInterval(5)),
            25
        )

        XCTAssertNil(MatchDetailAutoRefresh.delay(
            for: try decodeDetail(completedPayload).data,
            lastFetchFinishedAt: nil,
            isFailing: false,
            now: now
        ))
        XCTAssertNil(MatchDetailAutoRefresh.delay(
            for: try decodeDetail(scheduledPayload).data,
            lastFetchFinishedAt: nil,
            isFailing: false,
            now: now
        ), "A scheduled match without a start time has nothing to wait for")
    }

    func testLiveScorePollingBacksOffWhileFailing() {
        XCTAssertEqual(LiveScorePolling.interval(hasLiveMatches: true, state: .loaded), 30)
        XCTAssertEqual(LiveScorePolling.interval(hasLiveMatches: false, state: .empty), 120)
        XCTAssertEqual(
            LiveScorePolling.interval(hasLiveMatches: true, state: .showingSaved(message: "x", isOffline: true)),
            120
        )
        XCTAssertEqual(
            LiveScorePolling.interval(hasLiveMatches: false, state: .failed(message: "x", retryable: true)),
            120
        )
    }

    func testLiveScorePollingRestartsWhenLiveMatchesArrive() {
        let launch = LiveScorePolling(isActive: true, hasLiveMatches: false, state: .loading)
        let empty = LiveScorePolling(isActive: true, hasLiveMatches: false, state: .empty)
        let live = LiveScorePolling(isActive: true, hasLiveMatches: true, state: .loaded)

        XCTAssertEqual(launch, empty, "Nothing live yet: the idle wait carries on")
        XCTAssertNotEqual(launch, live)
        XCTAssertEqual(live.interval, 30)
        XCTAssertNotEqual(live, LiveScorePolling(isActive: false, hasLiveMatches: true, state: .loaded))
    }

    func testTeamLogoDirectoryMatchesByIDThenName() throws {
        let teams = try VLRAPI.decoder.decode([V3TeamRef].self, from: Data("""
        [{"id": 2, "name": "Sentinels", "image": {"url": "https://owcdn.net/img/sen.png"}},
         {"name": "Paper Rex", "image": {"url": "https://owcdn.net/img/prx.png"}},
         {"id": 9, "name": "No Logo"}]
        """.utf8))
        let directory = TeamLogoDirectory(teams: teams)
        let rows = try VLRAPI.decoder.decode([V3TeamRef].self, from: Data("""
        [{"id": 2, "name": "SEN (renamed)"}, {"name": "  paper rex "}, {"id": 9, "name": "No Logo"}, {"name": "Unknown"}]
        """.utf8))

        XCTAssertEqual(directory.image(for: rows[0])?.url, "https://owcdn.net/img/sen.png")
        XCTAssertEqual(directory.image(for: rows[1])?.url, "https://owcdn.net/img/prx.png")
        XCTAssertNil(directory.image(for: rows[2]), "Teams without a logo aren't recorded")
        XCTAssertNil(directory.image(for: rows[3]))
    }

    func testUnknownEnumValuesDecodeAsUnknown() throws {
        let json = livePayload
            .replacingOccurrences(of: "\"status\": \"live\"", with: "\"status\": \"postponed\"")
            .replacingOccurrences(of: "\"status\": \"in_progress\"", with: "\"status\": \"paused\"")
        XCTAssertFalse(json.contains("\"in_progress\""), "Fixture no longer contains the game status")

        let detail = try decodeDetail(json).data

        XCTAssertEqual(detail.status, .unknown)
        XCTAssertEqual(detail.games.first?.status, .unknown)
    }

    func testMissingSectionsDecodeAsEmpty() throws {
        let json = """
        {
          "api_version": "3",
          "data": {
            "id": 1,
            "url": "https://www.vlr.gg/1/example",
            "status": "completed",
            "event": {"name": "Event"},
            "teams": [{"name": "Alpha"}, {"name": "Beta"}],
            "games": [{"id": 5, "number": 1, "status": "completed"}]
          },
          "meta": {"id": 1}
        }
        """

        let detail = try decodeDetail(json).data

        XCTAssertTrue(detail.streams.isEmpty)
        XCTAssertTrue(detail.headToHead.isEmpty)
        XCTAssertTrue(detail.performance.isEmpty)
        XCTAssertNil(detail.teams[0].image.url)
        XCTAssertNil(detail.event.image.url)
        let game = try XCTUnwrap(detail.games.first)
        XCTAssertTrue(game.players.team1.isEmpty)
        XCTAssertTrue(game.rounds.isEmpty)
        XCTAssertNil(game.score.team1)
        XCTAssertNil(game.sideScores.team1.attack)
    }

    func testMatchListToleratesNewValuesAndSurvivesCacheRoundTrip() throws {
        let json = """
        {
          "api_version": "3",
          "data": [
            {
              "id": 9,
              "source": "bracket",
              "url": "https://www.vlr.gg/9/example",
              "status": "delayed",
              "event": {"name": "Event", "image": {"url": null}},
              "teams": [{"name": "Alpha", "image": {}}, {"name": "Beta", "image": null}]
            }
          ],
          "meta": {"query": "something_new"}
        }
        """

        let response = try VLRAPI.decoder.decode(
            V3Response<[V3Match], V3MatchListMeta>.self,
            from: Data(json.utf8)
        )
        let match = try XCTUnwrap(response.data.first)
        XCTAssertEqual(match.source, .unknown)
        XCTAssertEqual(match.status, .unknown)
        XCTAssertNil(match.display.relative)
        XCTAssertNil(match.secondTeam?.image.url)
        XCTAssertTrue(response.meta.failedPages.isEmpty)

        // The offline cache encodes and re-decodes matches.
        let cached = try VLRAPI.decoder.decode(
            [V3Match].self,
            from: VLRAPI.encoder.encode(response.data)
        )
        XCTAssertEqual(cached, response.data)
    }

    @MainActor
    func testFailedLoadKeepsCachedContentVisible() {
        let error = VLRAPIError.transport(.notConnectedToInternet)

        XCTAssertEqual(
            ListLoadState.afterFailure(error, hasContent: true),
            .showingSaved(message: error.errorDescription ?? "", isOffline: true)
        )
        // A server error with saved content must not be reported as being offline.
        let serverError = VLRAPIError.httpStatus(502)
        XCTAssertEqual(
            ListLoadState.afterFailure(serverError, hasContent: true),
            .showingSaved(message: serverError.errorDescription ?? "", isOffline: false)
        )
        XCTAssertEqual(
            ListLoadState.afterFailure(error, hasContent: false),
            .failed(message: error.errorDescription ?? "", retryable: true)
        )
        XCTAssertEqual(
            ListLoadState.afterFailure(VLRAPIError.invalidResponse, hasContent: false),
            .failed(message: VLRAPIError.invalidResponse.errorDescription ?? "", retryable: false)
        )
    }

    @MainActor
    func testTeamProfileKeepsLoadedContentOnReappearAndFailedRefresh() async throws {
        let requests = RequestCounter()
        let failing = RequestCounter()
        StubURLProtocol.handler = { request in
            requests.increment()
            let url = try XCTUnwrap(request.url)
            let isFailing = failing.value > 0
            let response = try XCTUnwrap(HTTPURLResponse(
                url: url,
                statusCode: isFailing ? 503 : 200,
                httpVersion: nil,
                headerFields: nil
            ))
            let body = url.query?.contains("q=profile") == true
                ? #"{"status":"success","data":{"segments":[{"id":"42","name":"Alpha"}]}}"#
                : #"{"status":"success","data":{"segments":[]}}"#
            return (response, isFailing ? Data() : Data(body.utf8))
        }
        defer { StubURLProtocol.handler = nil }

        let viewModel = TeamProfileViewModel(
            teamID: 42,
            client: VLRAPIClient(configuration: .init(host: "https://example.test"), session: stubSession())
        )

        await viewModel.load()
        XCTAssertEqual(loadedTeamName(viewModel.state), "Alpha")
        XCTAssertEqual(requests.value, 2)

        // Coming back to the screen must not refetch.
        await viewModel.load()
        XCTAssertEqual(requests.value, 2)

        // A failed pull-to-refresh keeps the profile on screen.
        failing.increment()
        await viewModel.load(forceRefresh: true)
        XCTAssertEqual(requests.value, 4)
        XCTAssertEqual(loadedTeamName(viewModel.state), "Alpha")
    }

    private func loadedTeamName(_ state: TeamProfileViewModel.State) -> String? {
        guard case .loaded(let profile, _, _, _) = state else { return nil }
        return profile?.name
    }

    func testListCacheMigratesLegacyDefaultsAndRoundTrips() throws {
        let suiteName = "ListCacheTests.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defer { defaults.removePersistentDomain(forName: suiteName) }
        let directory = FileManager.default.temporaryDirectory.appending(path: UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: directory) }

        defaults.set(try VLRAPI.encoder.encode(["Alpha", "Beta"]), forKey: "cachedRankings.eu")
        defaults.set("na", forKey: "defaultRegion")

        let cache = ListCache(directory: directory)
        cache.migrateLegacyEntries(from: defaults)

        XCTAssertEqual(cache.load([String].self, forKey: "cachedRankings.eu"), ["Alpha", "Beta"])
        XCTAssertNil(defaults.object(forKey: "cachedRankings.eu"), "Migrated cache should leave UserDefaults")
        XCTAssertEqual(defaults.string(forKey: "defaultRegion"), "na", "Preferences must not be touched")

        cache.save(["Gamma"], forKey: "v3.news.page.1")
        XCTAssertEqual(cache.load([String].self, forKey: "v3.news.page.1"), ["Gamma"])
        XCTAssertNil(cache.load([String].self, forKey: "missing"))
    }

    private func decodeDetail(_ json: String) throws -> V3Response<V3MatchDetail, V3EntityMeta> {
        try VLRAPI.decoder.decode(
            V3Response<V3MatchDetail, V3EntityMeta>.self,
            from: Data(json.utf8)
        )
    }

    private func stubSession() -> URLSession {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [StubURLProtocol.self]
        return URLSession(configuration: configuration)
    }

    private var scheduledPayload: String {
        """
        {
          "api_version": "3",
          "data": {
            "id": 712826,
            "url": "https://www.vlr.gg/712826/example",
            "status": "scheduled",
            "starts_at": null,
            "notes": [],
            "event": {"name": "VCT 2026 EMEA", "image": {}},
            "teams": [
              {"name": "Alpha", "image": {}},
              {"name": "Beta", "image": {}}
            ],
            "streams": [],
            "vods": [],
            "games": [],
            "head_to_head": [],
            "performance": {"kill_matrix": [], "advanced_stats": []},
            "performance_by_game": [],
            "economy": [],
            "economy_by_game": []
          },
          "meta": {"source": "vlr.gg", "id": 712826}
        }
        """
    }

    private var livePayload: String {
        """
        {
          "api_version": "3",
          "data": {
            "id": 698903,
            "url": "https://www.vlr.gg/698903/example",
            "status": "live",
            "starts_at": "2026-07-30T07:15:00Z",
            "notes": [],
            "event": {"id": 2776, "name": "VCT Pacific", "image": {}},
            "teams": [
              {"id": 1, "name": "Alpha", "image": {}, "score": 0},
              {"id": 2, "name": "Beta", "image": {}, "score": 0}
            ],
            "streams": [],
            "vods": [],
            "games": [{
              "id": 1001,
              "number": 1,
              "map_name": null,
              "status": "in_progress",
              "score": {"team1": 6, "team2": null},
              "side_scores": {"team1": {}, "team2": {}},
              "players": {
                "team1": [{
                  "player": {"id": 10, "name": "Player A"},
                  "agent": "Omen",
                  "attack": {},
                  "defense": {}
                }],
                "team2": []
              },
              "rounds": [],
              "performance": {"kill_matrix": [], "advanced_stats": []},
              "economy": []
            }],
            "head_to_head": [],
            "performance": {"kill_matrix": [], "advanced_stats": []},
            "performance_by_game": [],
            "economy": [],
            "economy_by_game": []
          },
          "meta": {"id": 698903}
        }
        """
    }

    private var completedPayload: String {
        """
        {
          "api_version": "3",
          "data": {
            "id": 698902,
            "stats_id": 77,
            "url": "https://www.vlr.gg/698902/example",
            "status": "completed",
            "starts_at": "2026-07-30T04:00:00Z",
            "date_text": "4:00 AM",
            "patch": "13.01",
            "format": "Bo3",
            "map_vetos": "Alpha pick Lotus; Beta pick Haven",
            "notes": ["Final map was not required"],
            "event": {
              "id": 2776,
              "name": "VCT Pacific",
              "stage": "Group Stage",
              "series": "Week 3",
              "image": {"url": "https://example.test/event.png"}
            },
            "teams": [
              {"id": 1, "name": "Alpha", "tag": "ALP", "image": {"light_url": "https://example.test/a-light.png", "dark_url": "https://example.test/a-dark.png"}, "score": 1},
              {"id": 2, "name": "Beta", "tag": "BET", "image": {}, "score": 2, "is_winner": true}
            ],
            "streams": [{"name": "English", "url": "https://twitch.tv/example", "platform": "twitch", "embedded": true}],
            "vods": [{"name": "Map 1", "url": "https://youtube.com/watch?v=example", "platform": "youtube", "map_number": 1}],
            "games": [{
              "id": 273253,
              "number": 1,
              "map_name": "Lotus",
              "status": "completed",
              "duration": "1:04:17",
              "pick": {"slot": "team1", "team": {"id": 1, "name": "Alpha", "image": {}}},
              "score": {"team1": 11, "team2": 13},
              "side_scores": {
                "team1": {"total": 11, "attack": 5, "defense": 6},
                "team2": {"total": 13, "attack": 6, "defense": 7}
              },
              "players": {
                "team1": [{
                  "rating": 1.36,
                  "average_combat_score": 242,
                  "kills": 22,
                  "deaths": 18,
                  "assists": 9,
                  "kast_percent": 79,
                  "average_damage_per_round": 168,
                  "headshot_percent": 42,
                  "first_kills": 2,
                  "first_deaths": 1,
                  "player": {"id": 10, "name": "Player A"},
                  "agent": "Fade",
                  "attack": {"kills": 9},
                  "defense": {"kills": 13}
                }],
                "team2": []
              },
              "rounds": [{
                "number": 1,
                "winner": "team2",
                "side": "defense",
                "method": "elimination",
                "method_code": "elim",
                "score_after": {"team1": 0, "team2": 1}
              }],
              "performance": {"kill_matrix": [], "advanced_stats": []},
              "economy": [{"team_id": 1, "eco": {"rounds": 3, "wins": 1}, "low": {}, "medium": {}, "full": {"rounds": 9, "wins": 3}}]
            }],
            "head_to_head": [{
              "id": 644674,
              "url": "https://www.vlr.gg/644674/example",
              "event_name": "Previous event",
              "teams": [
                {"id": 1, "name": "Alpha", "image": {}},
                {"id": 2, "name": "Beta", "image": {}, "is_winner": true}
              ],
              "score": {"team1": 1, "team2": 2}
            }],
            "performance": {
              "kill_matrix": [{
                "player": {"id": 10, "name": "Player A"},
                "matchups": [{"opponent": {"id": 11, "name": "Player B"}, "kills": 5, "deaths": 3, "differential": 2}]
              }],
              "advanced_stats": [{
                "player": {"id": 10, "name": "Player A"},
                "agent": "Fade",
                "multi_kills": {"two": 2, "three": 1},
                "clutches": {"one_vs_one": 1},
                "economy_rating": 68,
                "plants": 5,
                "defuses": 0
              }]
            },
            "performance_by_game": [{"game_id": 273253, "kill_matrix": [], "advanced_stats": []}],
            "economy": [{"team_id": 1, "eco": {}, "low": {}, "medium": {}, "full": {"wins": 3}}],
            "economy_by_game": [{"game_id": 273253, "teams": []}]
          },
          "meta": {"source": "vlr.gg", "id": 698902}
        }
        """
    }
}

private final class StubURLProtocol: URLProtocol {
    // Tests set this one at a time before making requests.
    nonisolated(unsafe) static var handler: ((URLRequest) throws -> (HTTPURLResponse, Data))?

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        guard let handler = Self.handler else {
            client?.urlProtocol(self, didFailWithError: URLError(.badServerResponse))
            return
        }
        do {
            let (response, data) = try handler(request)
            client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: data)
            client?.urlProtocolDidFinishLoading(self)
        } catch {
            client?.urlProtocol(self, didFailWithError: error)
        }
    }

    override func stopLoading() {}
}

private actor CallCounter {
    private(set) var value = 0

    @discardableResult
    func increment() -> Int {
        value += 1
        return value
    }
}

private final class LockedClock: @unchecked Sendable {
    private let lock = NSLock()
    private var value: Date

    init(_ value: Date) {
        self.value = value
    }

    var now: Date {
        lock.lock()
        defer { lock.unlock() }
        return value
    }

    func advance(by interval: TimeInterval) {
        lock.lock()
        value = value.addingTimeInterval(interval)
        lock.unlock()
    }
}

private final class LoadLog: @unchecked Sendable {
    private let lock = NSLock()
    private var log: [Bool] = []

    var values: [Bool] { lock.withLock { log } }

    func append(_ value: Bool) {
        lock.withLock { log.append(value) }
    }
}

private final class RequestCounter: @unchecked Sendable {
    private let lock = NSLock()
    private var count = 0

    var value: Int { lock.withLock { count } }

    func increment() {
        lock.withLock { count += 1 }
    }
}

/// The upcoming matches, put together from the API's short list and its long one.
final class MatchScheduleTests: XCTestCase {
    private let now = Date(timeIntervalSince1970: 1_798_848_000) // 2 January 2027, 00:00 UTC
    private let calendar: Calendar = {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = .gmt
        return calendar
    }()

    func testShortListWinsAndLongListGoesOnFromIt() throws {
        let soon = [try match(1, hours: 10), try match(2, hours: 12)]
        let later = [try match(2, hours: 17), try match(3, hours: 40)]

        let merged = merge(soon, later)
        XCTAssertEqual(merged.map(\.id), [1, 2, 3])
        XCTAssertEqual(merged[1], soon[1], "The short list has the exact time")
    }

    func testMatchesLandInTheirPlaceWithinADay() throws {
        // The short list can stop in the middle of a day, and leave one out.
        let merged = merge([try match(1, hours: 10), try match(3, hours: 14)], [try match(2, hours: 12)])
        XCTAssertEqual(merged.map(\.id), [1, 2, 3])
    }

    func testBegunLiveAndFinishedMatchesAreLeftOut() throws {
        let later = [
            try match(1, hours: -2),
            try match(2, hours: 1, status: "live"),
            try match(3, hours: 1, status: "completed"),
            try match(4, hours: 1),
        ]
        XCTAssertEqual(merge([], later).map(\.id), [4])
    }

    func testMatchesWithoutATimeEndTheirDayAndUndatedOnesTheList() throws {
        let later = [
            try match(1, display: nil),
            try match(2, display: "Sat, January 2, 2027"),
            try match(3, hours: 20),
            try match(4, hours: 30),
        ]
        // The printed day is read in the time zone of the device.
        let merged = MatchSchedule.merging(soon: [], later: later, now: now, calendar: .current)
        XCTAssertEqual(merged.last?.id, 1)
        XCTAssertEqual(merged.count, 4)
    }

    private func merge(_ soon: [V3Match], _ later: [V3Match]) -> [V3Match] {
        MatchSchedule.merging(soon: soon, later: later, now: now, calendar: calendar)
    }

    private func match(
        _ id: Int, hours: Double? = nil, display: String? = nil, status: String = "scheduled"
    ) throws -> V3Match {
        let start = hours.map { "\"\(now.addingTimeInterval($0 * 3600).ISO8601Format())\"" } ?? "null"
        let day = display.map { "\"\($0)\"" } ?? "null"
        return try VLRAPI.decoder.decode(V3Match.self, from: Data("""
        {"id": \(id), "source": "matches", "url": "https://www.vlr.gg/\(id)", "status": "\(status)",
         "starts_at": \(start), "display": {"date": \(day), "time": \(display == nil ? "null" : "\"TBD\"")},
         "event": {"name": "Event"}, "teams": []}
        """.utf8))
    }
}

final class CardAndNewsFormattingTests: XCTestCase {
    func testCardNameDropsTopTierCircuitPrefixOnly() {
        XCTAssertEqual(
            EventNameFormatter.cardName("VCT 2027: EMEA Kickoff - Europe Qualifier Playoffs"),
            "EMEA Kickoff - Europe Qualifier Playoffs"
        )
        XCTAssertEqual(EventNameFormatter.cardName("Champions Tour 2023: Americas League"), "Americas League")
        XCTAssertEqual(EventNameFormatter.cardName("VCL 26: EMEA Stage 3"), "VCL 26: EMEA Stage 3")
        XCTAssertEqual(
            EventNameFormatter.cardName("Challengers 2026: Spain Rising Split 2"),
            "Challengers 2026: Spain Rising Split 2"
        )
        XCTAssertEqual(EventNameFormatter.cardName("VCT 2027:"), "VCT 2027:")
        XCTAssertEqual(EventNameFormatter.cardName("SEN City Classic"), "SEN City Classic")
    }

    func testNewsSectionsGroupConsecutiveDaysInFeedOrder() {
        let articles = [
            newsSummary(id: 1, date: "2026-11-28"),
            newsSummary(id: 2, date: "2026-11-28"),
            newsSummary(id: 3, date: "2026-11-27"),
            newsSummary(id: 4, date: nil)
        ]

        let sections = NewsDaySection.group(articles, calendar: utcCalendar)

        XCTAssertEqual(sections.map { $0.articles.map(\.id) }, [[1, 2], [3], [4]])
        XCTAssertNil(sections[2].day)
    }

    func testNewsSectionsMergeOutOfOrderArticlesSoIDsStayUnique() {
        let articles = [
            newsSummary(id: 1, date: "2026-11-29"),
            newsSummary(id: 2, date: "2026-11-28"),
            newsSummary(id: 3, date: "2026-11-29"),
            newsSummary(id: 4, date: nil),
            newsSummary(id: 5, date: "2026-11-28"),
            newsSummary(id: 6, date: nil)
        ]

        let sections = NewsDaySection.group(articles, calendar: utcCalendar)

        XCTAssertEqual(sections.map { $0.articles.map(\.id) }, [[1, 3], [2, 5], [4, 6]])
        XCTAssertEqual(Set(sections.map(\.id)).count, sections.count)
    }

    func testNewsSectionTitlesAreRelativeToNow() throws {
        let calendar = utcCalendar
        let now = try XCTUnwrap(calendar.date(from: DateComponents(year: 2026, month: 11, day: 29, hour: 12)))
        func title(_ date: String) -> String {
            NewsDaySection(day: newsSummary(id: 0, date: date).publishedDay(in: calendar), articles: [])
                .title(now: now, calendar: calendar)
        }

        XCTAssertEqual(NewsDaySection(day: nil, articles: []).title(now: now, calendar: calendar), "Earlier")
        XCTAssertEqual(title("2026-11-29"), "Today")
        XCTAssertEqual(title("2026-11-28"), "Yesterday")
        let wednesday = try XCTUnwrap(newsSummary(id: 0, date: "2026-11-25").publishedDay(in: calendar))
        XCTAssertEqual(
            title("2026-11-25"),
            wednesday.formatted(Date.FormatStyle(calendar: calendar, timeZone: calendar.timeZone).weekday(.wide))
        )
        XCTAssertNotEqual(title("2026-11-22"), title("2026-11-29"))
        XCTAssertNotEqual(title("2026-10-01"), title("2025-10-01"))
    }

    /// Santiago's clocks go forward at midnight, so 6 September 2026 starts at 01:00.
    func testNewsSectionTitlesAcrossMidnightClockChange() throws {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "America/Santiago")!
        let day = try XCTUnwrap(newsSummary(id: 1, date: "2026-09-06").publishedDay(in: calendar))
        let section = NewsDaySection(day: day, articles: [])
        func title(onSeptember dayOfMonth: Int, hour: Int = 12, minute: Int = 0) throws -> String {
            let now = DateComponents(year: 2026, month: 9, day: dayOfMonth, hour: hour, minute: minute)
            return section.title(now: try XCTUnwrap(calendar.date(from: now)), calendar: calendar)
        }

        XCTAssertEqual(try title(onSeptember: 6), "Today")
        XCTAssertEqual(try title(onSeptember: 7), "Yesterday")
        // Less than 24 hours after the 6th began.
        XCTAssertEqual(try title(onSeptember: 7, hour: 0, minute: 30), "Yesterday")
        XCTAssertNotEqual(try title(onSeptember: 8), "Yesterday")
    }

    /// The user's calendar on a Thai device: the year is 2569 for Gregorian 2026.
    func testNewsDatesStayGregorianOnBuddhistCalendar() throws {
        var calendar = Calendar(identifier: .buddhist)
        calendar.timeZone = TimeZone(identifier: "Asia/Bangkok")!
        calendar.locale = Locale(identifier: "th_TH")
        let gregorian = Calendar.apiGregorian(timeZone: calendar.timeZone)

        let day = try XCTUnwrap(newsSummary(id: 1, date: "2026-11-28").publishedDay(in: calendar))
        XCTAssertEqual(gregorian.dateComponents([.year, .month, .day, .hour], from: day),
                       DateComponents(year: 2026, month: 11, day: 28, hour: 0))
        XCTAssertEqual(calendar.component(.year, from: day), 2569, "Display still uses the user's calendar")

        let now = try XCTUnwrap(gregorian.date(from: DateComponents(year: 2026, month: 11, day: 29, hour: 12)))
        let sections = NewsDaySection.group(
            [newsSummary(id: 1, date: "2026-11-29"), newsSummary(id: 2, date: "2026-11-28")],
            calendar: calendar
        )
        XCTAssertEqual(sections.map { $0.title(now: now, calendar: calendar) }, ["Today", "Yesterday"])
    }

    func testNewsRegionTreatsUNAsInternational() {
        XCTAssertNil(newsSummary(id: 1, date: nil, region: "un").regionFlag)
        XCTAssertNil(newsSummary(id: 1, date: nil, region: nil).regionFlag)
        XCTAssertEqual(newsSummary(id: 1, date: nil, region: "jp").regionFlag, "🇯🇵")
        XCTAssertEqual(newsSummary(id: 1, date: nil, region: "eu").regionName, "Europe")
    }

    func testArticleBlocksKeepListsInOrder() {
        let blocks = NativeArticleBlock.blocks(in: """
        <h2><div>Roster</div></h2><p>The roster is now:</p>

        <ul>
        <li><i class="flag mod-vn"></i> Ngô "<a href="https://www.vlr.gg/player/1430">crazyguy</a>"</li>
        <li>Zhou <em>(Coach)</em></li>
        </ul>
        <ol start="3"><li>Third</li><li>Fourth</ol><p>End</p>
        """)

        XCTAssertEqual(blocks.map(\.kind), [
            .heading,
            .paragraph,
            .listItem(marker: "•", depth: 1),
            .listItem(marker: "•", depth: 1),
            .listItem(marker: "3.", depth: 1),
            .listItem(marker: "4.", depth: 1),
            .paragraph,
        ])
        XCTAssertEqual(blocks[3].html, "<p>Zhou <em>(Coach)</em></p>")
        XCTAssertEqual(blocks[5].html, "<p>Fourth</p>")
    }

    func testArticleBlocksDoNotRepeatNestedText() {
        let blocks = NativeArticleBlock.blocks(in: """
        <blockquote><p>One</p><p>Two</p></blockquote>
        <ul><li><p>Outer</p><ol><li>Inner</li></ol>Tail</li><li>Next</li></ul>
        """)

        XCTAssertEqual(blocks, [
            NativeArticleBlock(kind: .paragraph, html: "<p>One</p>"),
            NativeArticleBlock(kind: .paragraph, html: "<p>Two</p>"),
            NativeArticleBlock(kind: .listItem(marker: "•", depth: 1), html: "<p>Outer</p>"),
            NativeArticleBlock(kind: .listItem(marker: "1.", depth: 2), html: "<p>Inner</p>"),
            NativeArticleBlock(kind: .listItem(marker: nil, depth: 1), html: "<p>Tail</p>"),
            NativeArticleBlock(kind: .listItem(marker: "•", depth: 1), html: "<p>Next</p>"),
        ])
    }

    func testArticleBlocksKeepTextOutsideBlocksButNotHoverCards() {
        let blocks = NativeArticleBlock.blocks(in: """
        Intro <div>Roster update</div><ul><li>Alice</li></ul><div>Effective today</div>
        <div class="article-ref-card"><p>Card</p>Card</div><div><img src="a.png"></div>Outro
        """)

        XCTAssertEqual(blocks.map(\.kind), [
            .paragraph, .paragraph, .listItem(marker: "•", depth: 1), .paragraph, .paragraph,
        ])
        XCTAssertEqual(blocks.map(\.html), [
            "<p>Intro </p>", "<p>Roster update</p>", "<p>Alice</p>", "<p>Effective today</p>", "<p>Outro</p>",
        ])
    }

    func testArticleBlocksSkipOnlyHiddenBlocks() {
        let blocks = NativeArticleBlock.blocks(in: """
        <div style="color: red; display:none">Old roster</div><div hidden=""><p>Draft</p></div>
        <div class="card article-ref-card">Card</div>
        <div class="article-ref-card-wrapper"><p>Alice</p></div><p class="was hidden once">Bob</p>
        """)

        XCTAssertEqual(blocks.map(\.html), ["<p>Alice</p>", "<p>Bob</p>"])
    }

    func testArticleBlocksNumberItemsThatStartWithANestedList() {
        let blocks = NativeArticleBlock.blocks(
            in: "<ol><li><ul><li>Inner</li></ul>Outer</li><li></li><li>Last</li></ol>"
        )

        XCTAssertEqual(blocks.map(\.kind), [
            .listItem(marker: "•", depth: 2),
            .listItem(marker: "1.", depth: 1),
            .listItem(marker: "3.", depth: 1),
        ])
    }

    func testArticleBlocksIgnoreAnAbsurdListStart() {
        let blocks = NativeArticleBlock.blocks(in: #"<ol start="9223372036854775807"><li>One</li></ol>"#)

        XCTAssertEqual(blocks.map(\.kind), [.listItem(marker: "1.", depth: 1)])
    }

    @MainActor
    func testArticleSectionsShowListItemsWithLinks() throws {
        let sections = NativeArticleBody.makeSections(from: V3ArticleContent(
            html: """
            <p><span class="article-ref"><a href="/team/1">GAM</a><span class="article-ref-card">\
            <span>Unranked</span></span></span>'s roster is now:</p><ul><li><i class="flag mod-vn"></i> <span>Ngô\t\t"<a \
            href="https://www.vlr.gg/player/1430/crazyguy">crazyguy</a>"\n\t\tCông Anh</span> </li></ul>
            """,
            text: "GAM's roster is now: Ngô \"crazyguy\" Công Anh",
            links: [],
            media: []
        ))

        XCTAssertEqual(sections.map { String($0.text.characters) }, [
            "GAM's roster is now:",
            "Ngô \"crazyguy\" Công Anh",
        ])
        let item = try XCTUnwrap(sections.last)
        XCTAssertEqual(item.kind, .listItem(marker: "•", depth: 1))
        XCTAssertEqual(
            item.text.runs.compactMap(\.link),
            [URL(string: "https://www.vlr.gg/player/1430/crazyguy")]
        )
    }

    func testLogoToneDetectsMarksThatVanishOnTheirOwnTone() throws {
        func tone(_ image: UIImage) throws -> LogoTone {
            try XCTUnwrap(LogoAnalysis(data: XCTUnwrap(image.pngData()))).tone
        }
        XCTAssertEqual(try tone(logo(.black)), .darkMonochrome)
        XCTAssertEqual(try tone(logo(UIColor(red: 0.2, green: 0.05, blue: 0.05, alpha: 1))), .darkColored)
        XCTAssertEqual(try tone(logo(.white)), .lightMonochrome)
        XCTAssertEqual(try tone(logo(.systemRed)), .balanced)
        // A mark on its own opaque square already carries its contrast.
        XCTAssertEqual(try tone(logo(.black, opaqueSquare: true)), .balanced)
    }

    func testLogoColorsPreferARealColorOverWhite() throws {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let image = UIGraphicsImageRenderer(size: CGSize(width: 100, height: 100), format: format).image { context in
            UIColor.white.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 100, height: 60))
            UIColor(red: 0, green: 0, blue: 1, alpha: 1).setFill()
            context.fill(CGRect(x: 0, y: 60, width: 100, height: 40))
        }

        let colors = try XCTUnwrap(LogoAnalysis(data: XCTUnwrap(image.pngData()))?.colors)

        var red: CGFloat = 1, green: CGFloat = 1, blue: CGFloat = 0
        XCTAssertEqual(colors.background?.getRed(&red, green: &green, blue: &blue, alpha: nil), true)
        XCTAssertLessThan(red, 0.1)
        XCTAssertLessThan(green, 0.1)
        XCTAssertGreaterThan(blue, 0.9)
    }

    func testLogoAnalysisRejectsBadImagesWithoutCrashing() throws {
        XCTAssertNil(LogoAnalysis(data: Data()))
        XCTAssertNil(LogoAnalysis(data: Data("<html>Not found</html>".utf8)))

        let png = try XCTUnwrap(logo(.systemRed).pngData())
        for length in [1, 8, 40, png.count / 2, png.count - 1] {
            _ = LogoAnalysis(data: png.prefix(length))
        }
        // Nothing visible to sample, but still a valid image.
        let blank = try XCTUnwrap(LogoAnalysis(data: XCTUnwrap(logo(.clear).pngData())))
        XCTAssertNil(blank.colors)
        XCTAssertEqual(blank.tone, .balanced)
    }

    func testStatsCardLabelReadsEveryMetricShown() {
        let stats = PlayerStats(
            player: "berryx", org: "", agents: [], rounds_played: "213", rating: "1.25",
            average_combat_score: "280.9", kill_deaths: "1.38", kill_assists_survived_traded: "69%",
            average_damage_per_round: "178.0", kills_per_round: "0.99", assists_per_round: "0.16",
            first_kills_per_round: "0.18", first_deaths_per_round: "0.19", headshot_percentage: "26%",
            clutch_success_percentage: ""
        )
        XCTAssertEqual(
            stats.accessibilitySummary,
            "berryx, rating 1.25, kill death ratio 1.38, average combat score 280.9, "
                + "average damage per round 178.0, headshots 26%, clutch success unavailable, kills per round 0.99"
        )
    }

    private var utcCalendar: Calendar {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "UTC")!
        return calendar
    }

    private func newsSummary(id: Int, date: String?, region: String? = "jp") -> V3NewsSummary {
        V3NewsSummary(
            id: id,
            slug: "article-\(id)",
            title: "Article \(id)",
            description: nil,
            publishedDate: date,
            authorHandle: "author",
            regionCode: region,
            url: "https://www.vlr.gg/\(id)"
        )
    }

    private func logo(_ color: UIColor, opaqueSquare: Bool = false) -> UIImage {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = opaqueSquare
        return UIGraphicsImageRenderer(size: CGSize(width: 64, height: 64), format: format).image { context in
            if opaqueSquare {
                color.setFill()
                context.fill(CGRect(x: 0, y: 0, width: 64, height: 64))
            } else {
                color.setFill()
                context.fill(CGRect(x: 8, y: 8, width: 48, height: 48))
            }
        }
    }
}
