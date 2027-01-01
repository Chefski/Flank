import XCTest
@testable import Flank

/// Paging of results and news, through the real stores and a stubbed API.
@MainActor
final class ListPagingTests: XCTestCase {
    private var directory: URL!

    override func setUp() async throws {
        directory = FileManager.default.temporaryDirectory.appending(path: UUID().uuidString)
    }

    override func tearDown() async throws {
        PagingStubURLProtocol.server = nil
        try? FileManager.default.removeItem(at: directory)
    }

    // MARK: Results

    func testLoadsOnePageAtATimeAndDropsMatchesThatShiftedPages() async {
        let server = PagingStubServer(pages: [1: [9, 8, 7], 2: [7, 6, 6, 5], 3: [4]])
        let store = resultsStore(server)

        await store.fetch()
        await store.loadMore()
        XCTAssertEqual(store.matches.map(\.id), [9, 8, 7, 6, 5])

        await store.loadMore()
        XCTAssertEqual(store.matches.map(\.id), [9, 8, 7, 6, 5, 4])
        XCTAssertEqual(server.queries, [
            "q=results",
            "q=results&from_page=2&to_page=2",
            "q=results&from_page=3&to_page=3",
        ])
    }

    func testEmptyPageEndsTheList() async {
        let server = PagingStubServer(pages: [1: [2], 2: [1]])
        let store = resultsStore(server)

        await store.fetch()
        XCTAssertTrue(store.paging.canLoadMore)
        await store.loadMore()
        await store.loadMore()
        XCTAssertFalse(store.paging.canLoadMore)
        XCTAssertNil(store.paging.error)

        await store.loadMore()
        XCTAssertEqual(server.queries.count, 3, "The end must not be asked for again")
        XCTAssertEqual(store.matches.map(\.id), [2, 1])
    }

    func testPageOfKnownMatchesMovesOnToTheNextPage() async {
        // A page's worth of new results arrived since page 1 loaded.
        let server = PagingStubServer(pages: [1: [4, 3], 2: [4, 3], 3: [2, 1]])
        let store = resultsStore(server)

        await store.fetch()
        await store.loadMore()

        XCTAssertEqual(store.matches.map(\.id), [4, 3, 2, 1])
        XCTAssertTrue(store.paging.canLoadMore)
    }

    func testSeveralRepeatedPagesWaitForATapInsteadOfEndingTheList() async {
        // Pages 2 to 5 repeat page 1; older matches only start on page 6.
        let server = PagingStubServer(pages: [1: [4, 3], 6: [2, 1]], fallback: [4, 3])
        let store = resultsStore(server)

        await store.fetch()
        await store.loadMore(automatic: true)
        XCTAssertEqual(server.queries.count, 4, "Page 1, then three repeats")
        XCTAssertTrue(store.paging.canLoadMore)
        XCTAssertFalse(store.paging.isLoadingMore)

        await store.loadMore(automatic: true)
        XCTAssertEqual(server.queries.count, 4, "Scrolling must not go on")

        await store.loadMore()
        XCTAssertEqual(server.queries.count, 6)
        XCTAssertEqual(store.matches.map(\.id), [4, 3, 2, 1])
    }

    func testRevisitsThatAddSeveralPagesStillReachOlderMatches() async {
        let server = PagingStubServer(pages: [1: [4, 3], 2: [2, 1]])
        let store = resultsStore(server)
        await store.fetch()
        await store.loadMore()

        // Four visits add a page's worth each, overlapping the last.
        for newest in stride(from: 5, through: 11, by: 2) {
            server.setPage(1, [newest + 1, newest, newest - 1])
            await store.fetch(keepingOlderPages: true)
        }
        XCTAssertEqual(store.matches.map(\.id), Array((1...12).reversed()))

        for page in 2...6 { server.setPage(page, [12 - 2 * (page - 1), 11 - 2 * (page - 1)]) }
        server.setPage(7, [0])
        await store.loadMore(automatic: true)
        XCTAssertTrue(store.paging.canLoadMore)
        await store.loadMore()
        XCTAssertEqual(store.matches.last?.id, 0)
    }

    func testFailedPageKeepsMatchesAndOnlyATapRetries() async {
        let server = PagingStubServer(pages: [1: [2], 2: [1]])
        let store = resultsStore(server)
        await store.fetch()

        server.failingPages = [2]
        await store.loadMore(automatic: true)
        XCTAssertEqual(store.matches.map(\.id), [2])
        XCTAssertEqual(store.state, .loaded)
        XCTAssertNotNil(store.paging.error)
        XCTAssertFalse(store.paging.isLoadingMore)

        // Scrolling around after a failure must not keep asking.
        await store.loadMore(automatic: true)
        XCTAssertEqual(server.queries.count, 2)

        server.failingPages = []
        await store.loadMore()
        XCTAssertEqual(store.matches.map(\.id), [2, 1])
        XCTAssertNil(store.paging.error)
    }

    func testRefreshDuringAPageLoadDropsThePage() async throws {
        let server = PagingStubServer(pages: [1: [3], 2: [2]])
        let store = resultsStore(server)
        await store.fetch()

        server.hold(page: 2)
        let pageLoad = Task { await store.loadMore() }
        try await server.waitForRequest(page: 2)
        XCTAssertTrue(store.paging.isLoadingMore)

        server.setPage(1, [4, 3])
        await store.fetch()
        XCTAssertFalse(store.paging.isLoadingMore)

        server.release(page: 2)
        await pageLoad.value
        XCTAssertEqual(store.matches.map(\.id), [4, 3], "The old list's page 2 must not land in the new list")

        // The refreshed list still pages from 2.
        await store.loadMore()
        XCTAssertEqual(store.matches.map(\.id), [4, 3, 2])
    }

    func testNoPageLoadsWhileRefreshing() async throws {
        let server = PagingStubServer(pages: [1: [3], 2: [2]])
        let store = resultsStore(server)
        await store.fetch()

        server.hold(page: 1)
        let refresh = Task { await store.fetch() }
        try await server.waitForRequest(page: 1, count: 2)
        await store.loadMore()
        XCTAssertEqual(server.queries.count, 2)

        server.release(page: 1)
        await refresh.value
        XCTAssertTrue(store.paging.canLoadMore)
    }

    func testPullToRefreshGoesBackToPageOneButARevisitKeepsPages() async {
        let server = PagingStubServer(pages: [1: [4, 3], 2: [2, 1]])
        let store = resultsStore(server)
        await store.fetch()
        await store.loadMore()

        // Back from a match: the new result goes on top and the older page stays.
        server.setPage(1, [5, 4])
        await store.fetch(keepingOlderPages: true)
        XCTAssertEqual(store.matches.map(\.id), [5, 4, 3, 2, 1])

        await store.fetch()
        XCTAssertEqual(store.matches.map(\.id), [5, 4])
        XCTAssertTrue(store.paging.canLoadMore)
    }

    func testRevisitStartsOverWhenNewestPageDoesNotReachTheLoadedOnes() async {
        let server = PagingStubServer(pages: [1: [4, 3], 2: [2, 1]])
        let store = resultsStore(server)
        await store.fetch()
        await store.loadMore()

        server.setPage(1, [9, 8])
        server.setPage(2, [7, 6])
        await store.fetch(keepingOlderPages: true)
        XCTAssertEqual(store.matches.map(\.id), [9, 8], "Keeping the old pages would hide 7 to 5")
        await store.loadMore()
        XCTAssertEqual(store.matches.map(\.id), [9, 8, 7, 6])
    }

    func testFailedRefreshKeepsLoadedPages() async {
        let server = PagingStubServer(pages: [1: [3], 2: [2], 3: [1]])
        let store = resultsStore(server)
        await store.fetch()
        await store.loadMore()

        server.failingPages = [1]
        await store.fetch()
        XCTAssertEqual(store.matches.map(\.id), [3, 2])
        XCTAssertTrue(store.state.isShowingSaved)

        await store.loadMore()
        XCTAssertEqual(store.matches.map(\.id), [3, 2, 1])
    }

    func testOnlyTheFirstPageIsSavedAndASavedListDoesNotPage() async {
        let server = PagingStubServer(pages: [1: [3], 2: [2]])
        let store = resultsStore(server)
        await store.fetch()
        await store.loadMore()

        let relaunched = resultsStore(server)
        XCTAssertEqual(relaunched.matches.map(\.id), [3])
        await relaunched.loadMore()
        XCTAssertEqual(server.queries.count, 2, "Today's page 2 doesn't continue a saved list")
    }

    func testLiveMatchesDoNotPage() async {
        let server = PagingStubServer(pages: [1: [3], 2: [2]])
        PagingStubURLProtocol.server = server
        let store = ShowLive(client: client(), cache: ListCache(directory: directory))
        await store.fetch()
        XCTAssertFalse(store.paging.canLoadMore)
    }

    func testScheduleLoadsLaterPages() async {
        let server = PagingStubServer(pages: [1: [1, 2], 2: [2, 3]])
        PagingStubURLProtocol.server = server
        let store = ShowSchedule(client: client(), cache: ListCache(directory: directory))
        await store.fetch()
        await store.loadMore()
        XCTAssertEqual(store.matches.map(\.id), [1, 2, 3])
        XCTAssertEqual(server.queries, [
            "q=upcoming_extended",
            "q=upcoming_extended&from_page=2&to_page=2",
        ])
    }

    func testScheduleReadsTheLastPageAgainAfterMatchesLeftItsFront() async {
        let server = PagingStubServer(pages: [1: [1, 2], 2: [3, 4], 3: [5, 6]])
        PagingStubURLProtocol.server = server
        let store = ShowSchedule(client: client(), cache: ListCache(directory: directory))
        await store.fetch()
        await store.loadMore()

        // Match 1 began, and the rest moved up by one.
        server.setPage(1, [2, 3])
        server.setPage(2, [4, 5])
        server.setPage(3, [6, 7])
        await store.fetch(keepingOlderPages: true)
        await store.loadMore()
        XCTAssertTrue(store.matches.contains { $0.id == 5 }, "5 is on a page that was loaded before")
        await store.loadMore()
        XCTAssertEqual(Set(store.matches.map(\.id)), [1, 2, 3, 4, 5, 6, 7])
    }

    // MARK: News

    func testNewsPagesUntilTheAPISaysThereIsNoNext() async {
        let server = PagingStubServer(pages: [1: [4, 3], 2: [3, 2], 3: [1]], lastPage: 3)
        PagingStubURLProtocol.server = server
        let store = ShowNews(client: client(), cache: ListCache(directory: directory))

        await store.fetch()
        await store.loadMore()
        XCTAssertEqual(store.articles.map(\.id), [4, 3, 2])
        await store.loadMore()
        XCTAssertEqual(store.articles.map(\.id), [4, 3, 2, 1])
        XCTAssertFalse(store.paging.canLoadMore)

        await store.loadMore()
        XCTAssertEqual(server.queries, ["page=1", "page=2", "page=3"])
    }

    func testNewsPageFailureThenRetry() async {
        let server = PagingStubServer(pages: [1: [2], 2: [1]])
        PagingStubURLProtocol.server = server
        let store = ShowNews(client: client(), cache: ListCache(directory: directory))
        await store.fetch()

        server.failingPages = [2]
        await store.loadMore()
        XCTAssertEqual(store.articles.map(\.id), [2])
        XCTAssertNotNil(store.paging.error)

        server.failingPages = []
        await store.loadMore()
        XCTAssertEqual(store.articles.map(\.id), [2, 1])
    }

    // MARK: Rules

    func testPagingStopsAtTheLastPageTheAPIAccepts() throws {
        var paging = ListPaging(maximumPage: 2)
        let first = paging.applyFirstPage(
            [Row(id: 1)], refresh: paging.beginRefresh(), to: [], keepingOlderPages: false
        )
        paging.endRefresh()

        let request = try XCTUnwrap(paging.beginPage(automatic: true))
        XCTAssertNil(paging.beginPage(automatic: false), "One page at a time")
        XCTAssertEqual(paging.finishPage([Row(id: 2)], for: request, after: first ?? []), [Row(id: 2)])
        XCTAssertFalse(paging.canLoadMore)
    }

    func testOlderRefreshCannotReplaceANewerOne() {
        var paging = ListPaging(maximumPage: 100)
        let older = paging.beginRefresh()
        let newer = paging.beginRefresh()

        XCTAssertEqual(
            paging.applyFirstPage([Row(id: 2)], refresh: newer, to: [], keepingOlderPages: false),
            [Row(id: 2)]
        )
        XCTAssertNil(paging.applyFirstPage([Row(id: 1)], refresh: older, to: [], keepingOlderPages: false))
    }

    func testNearEnd() {
        let rows = (1...20).map(Row.init)
        XCTAssertFalse(rows.isNearEnd(Row(id: 12)))
        XCTAssertTrue(rows.isNearEnd(Row(id: 13)))
        XCTAssertTrue(rows.isNearEnd(Row(id: 20)))
    }

    private struct Row: Identifiable, Equatable {
        let id: Int
    }

    private func resultsStore(_ server: PagingStubServer) -> ShowResults {
        PagingStubURLProtocol.server = server
        return ShowResults(client: client(), cache: ListCache(directory: directory))
    }

    private func client() -> VLRAPIClient {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [PagingStubURLProtocol.self]
        return VLRAPIClient(
            configuration: .init(host: "https://example.test"),
            session: URLSession(configuration: configuration)
        )
    }
}

/// Serves pages of ids as match or news lists. A held page is answered when released.
private final class PagingStubServer: @unchecked Sendable {
    private let lock = NSLock()
    private var pages: [Int: [Int]]
    private let fallback: [Int]
    private let lastPage: Int?
    private var log: [(page: Int, query: String)] = []
    private var failing: Set<Int> = []
    private var held: Set<Int> = []
    private var waiting: [Int: [() -> Void]] = [:]

    init(pages: [Int: [Int]], fallback: [Int] = [], lastPage: Int? = nil) {
        self.pages = pages
        self.fallback = fallback
        self.lastPage = lastPage
    }

    var queries: [String] { lock.withLock { log.map(\.query) } }

    var failingPages: Set<Int> {
        get { lock.withLock { failing } }
        set { lock.withLock { failing = newValue } }
    }

    func setPage(_ page: Int, _ ids: [Int]) {
        lock.withLock { pages[page] = ids }
    }

    func hold(page: Int) {
        lock.withLock { _ = held.insert(page) }
    }

    func release(page: Int) {
        let answers = lock.withLock {
            held.remove(page)
            return waiting.removeValue(forKey: page) ?? []
        }
        answers.forEach { $0() }
    }

    /// Throws after five seconds, answering the held page, so a missing request fails
    /// the test instead of hanging it.
    func waitForRequest(page: Int, count: Int = 1) async throws {
        let deadline = ContinuousClock.now + .seconds(5)
        while lock.withLock({ log.count { $0.page == page } }) < count {
            guard ContinuousClock.now < deadline else {
                release(page: page)
                throw URLError(.timedOut)
            }
            try await Task.sleep(for: .milliseconds(5))
        }
    }

    func handle(_ request: URLRequest, respond: @escaping @Sendable (HTTPURLResponse, Data) -> Void) {
        guard let url = request.url,
              let items = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems else { return }
        let page = items.first { ["page", "from_page"].contains($0.name) }?.value.flatMap(Int.init) ?? 1
        let isNews = url.path.hasSuffix("news")

        let answer: @Sendable () -> Void = { [self] in
            let (ids, isFailing) = lock.withLock { (pages[page] ?? fallback, failing.contains(page)) }
            guard let response = HTTPURLResponse(
                url: url,
                statusCode: isFailing ? 502 : 200,
                httpVersion: nil,
                headerFields: nil
            ) else { return }
            let rows = ids.map { isNews ? Self.article($0) : Self.match($0) }.joined(separator: ",")
            let hasNext = lastPage.map { page < $0 ? "true" : "false" } ?? "null"
            let meta = isNews ? #"{"page": \#(page), "has_next": \#(hasNext)}"# : #"{"query": "results"}"#
            respond(response, Data(#"{"api_version": "3", "data": [\#(rows)], "meta": \#(meta)}"#.utf8))
        }

        let isHeld = lock.withLock {
            log.append((page, url.query ?? ""))
            if held.contains(page) {
                waiting[page, default: []].append(answer)
                return true
            }
            return false
        }
        if !isHeld { answer() }
    }

    private static func match(_ id: Int) -> String {
        """
        {"id": \(id), "source": "results", "url": "https://www.vlr.gg/\(id)", "status": "completed",
         "event": {"name": "Event"}, "teams": []}
        """
    }

    private static func article(_ id: Int) -> String {
        #"{"id": \#(id), "slug": "a", "title": "Article \#(id)", "url": "https://www.vlr.gg/\#(id)"}"#
    }
}

private final class PagingStubURLProtocol: URLProtocol {
    nonisolated(unsafe) static var server: PagingStubServer?

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        guard let server = Self.server else {
            client?.urlProtocol(self, didFailWithError: URLError(.badServerResponse))
            return
        }
        // `URLProtocol` isn't Sendable, but each one is answered once and not touched again.
        nonisolated(unsafe) let stub = self
        server.handle(request) { response, data in
            stub.client?.urlProtocol(stub, didReceive: response, cacheStoragePolicy: .notAllowed)
            stub.client?.urlProtocol(stub, didLoad: data)
            stub.client?.urlProtocolDidFinishLoading(stub)
        }
    }

    override func stopLoading() {}
}
