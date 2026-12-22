//
//  UpcomingMatchesViewModel.swift
//  Flank
//

import Foundation

/// Shared load state for list screens (matches, news, rankings, stats).
enum ListLoadState: Equatable {
    case idle
    case loading
    case loaded
    case empty
    /// A refresh failed, so the saved copy stays on screen. `isOffline` is true only
    /// when the connection was the problem, not the server or the data.
    case showingSaved(message: String, isOffline: Bool)
    case failed(message: String, retryable: Bool)

    /// The state after a failed load. Content already on screen stays visible with a
    /// notice saying why; otherwise the screen shows an error with an optional retry.
    ///
    /// - Parameter previous: The state before this load. The failure is only reported
    ///   when the state changes into saved or failed, so a poller that keeps failing
    ///   doesn't send an event per tick.
    @MainActor
    static func afterFailure(
        _ error: Error,
        hasContent: Bool,
        surface: String,
        previous: ListLoadState? = nil
    ) -> ListLoadState {
        let message = (error as? LocalizedError)?.errorDescription ?? error.localizedDescription
        let category = AnalyticsErrorCategory(error)
        if hasContent {
            if previous?.isShowingSaved != true {
                Analytics.track(.offlineCachePresented(surface: surface, category: category))
            }
            return .showingSaved(message: message, isOffline: category == .offline)
        }
        let retryable = (error as? VLRAPIError)?.isRetryable ?? true
        if previous?.isFailed != true {
            Analytics.track(.loadFailed(surface: surface, category: category, retryable: retryable))
        }
        return .failed(message: message, retryable: retryable)
    }

    var isShowingSaved: Bool {
        if case .showingSaved = self { return true }
        return false
    }

    var isFailed: Bool {
        if case .failed = self { return true }
        return false
    }

    /// The last refresh failed, whether or not saved content is on screen.
    var isFailing: Bool { isShowingSaved || isFailed }
}

@MainActor
class V3MatchListStore: ObservableObject {
    @Published private(set) var matches: [V3Match] = []
    @Published private(set) var state: ListLoadState = .idle
    /// Older pages; only results have them. The API rejects pages above 100.
    @Published private(set) var paging: ListPaging

    let query: V3MatchQuery
    private let client: VLRAPIClient
    private let cache: ListCache

    private var cacheKey: String { "v3.matches.\(query.rawValue)" }

    init(
        query: V3MatchQuery,
        client: VLRAPIClient = .init(),
        cache: ListCache = .shared
    ) {
        self.query = query
        self.client = client
        self.cache = cache
        paging = ListPaging(maximumPage: query == .results ? 100 : 1)
        loadCache()
    }

    /// When the last fetch finished, successful or not; periodic refreshes count their
    /// interval from here, so a slow or timed-out request doesn't shorten the gap.
    private(set) var lastFetchFinishedAt: Date?

    /// - Parameters:
    ///   - isPeriodic: True for a background poll. Only then is a repeat of the same
    ///     failure kept out of analytics; a user's retry always reports it.
    ///   - keepingOlderPages: Add new matches on top of the pages already loaded instead
    ///     of going back to page 1.
    func fetch(isPeriodic: Bool = false, keepingOlderPages: Bool = false) async {
        let previous: ListLoadState? = isPeriodic ? state : nil
        // A fetch cancelled mid-flight (e.g. by a scene-phase change) brought no new
        // data, so it must not push the next poll a full interval away.
        defer { if !Task.isCancelled { lastFetchFinishedAt = Date() } }
        if matches.isEmpty {
            state = .loading
        }
        let refresh = paging.beginRefresh()
        defer { paging.endRefresh() }

        do {
            let response = try await client.fetchMatches(query: query)
            try Task.checkCancellation()
            guard let updated = paging.applyFirstPage(
                response,
                refresh: refresh,
                to: matches,
                keepingOlderPages: keepingOlderPages
            ) else { return }
            matches = updated
            state = updated.isEmpty ? .empty : .loaded
            // Only the first page is kept offline.
            cache.save(response, forKey: cacheKey)
            if query == .upcoming {
                MatchReminderScheduler.shared.update(upcoming: response)
            }
        } catch is CancellationError {
            return
        } catch {
            guard !Task.isCancelled, paging.isLatestRefresh(refresh) else { return }
            state = .afterFailure(
                error,
                hasContent: !matches.isEmpty,
                surface: "matches_\(query.rawValue)",
                previous: previous
            )
        }
    }

    /// Loads the next page of older matches onto the end of the list.
    ///
    /// - Parameter automatic: The user scrolled near the end rather than tapping.
    func loadMore(automatic: Bool = false) async {
        var next = paging.beginPage(automatic: automatic)
        while let request = next {
            do {
                let response = try await client.fetchMatches(query: query, page: request.page)
                guard paging.isCurrent(request) else { return }
                let older = paging.finishPage(response, for: request, after: matches)
                matches += older
                // A page of matches already listed adds nothing to scroll to: go on.
                guard older.isEmpty else { return }
                next = paging.beginPage(automatic: true)
            } catch {
                paging.failPage(error, for: request)
                return
            }
        }
    }

    private func loadCache() {
        guard let cached = cache.load([V3Match].self, forKey: cacheKey) else { return }
        matches = cached
        state = cached.isEmpty ? .empty : .loaded
    }
}

@MainActor
final class ShowUpcoming: V3MatchListStore {
    init(client: VLRAPIClient = .init(), cache: ListCache = .shared) {
        super.init(query: .upcoming, client: client, cache: cache)
    }
}
