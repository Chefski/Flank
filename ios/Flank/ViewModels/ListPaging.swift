//
//  ListPaging.swift
//  Flank
//

import Foundation

/// Paging for a list that loads older pages as the user scrolls (results, news).
///
/// The list's store does the fetching; this decides which page is next, drops answers
/// that belong to a list that has since been refreshed, and filters out items that moved
/// to a later page because newer ones were added on top.
struct ListPaging: Equatable {
    /// One page to fetch, tied to the list it extends.
    struct Request: Equatable {
        let page: Int
        fileprivate let generation: Int
    }

    /// How many pages in a row may hold nothing new before loading waits for a tap.
    /// Items added since the pages loaded push known ones down, possibly by several
    /// pages, so repeated pages aren't the end of the list.
    private static let repeatedPageLimit = 3

    /// The last page the API accepts.
    let maximumPage: Int

    private(set) var isLoadingMore = false
    /// False until a first page has loaded this session: the offline copy can be days
    /// old, and today's page 2 doesn't continue it.
    private(set) var canLoadMore = false
    private(set) var error: String?

    private var nextPage = 2
    private var repeatedPages = 0
    /// Bumped by each refresh, so an older page can't append to the list it replaced.
    private var generation = 0
    private var lastAppliedRefresh = 0
    private var refreshesInFlight = 0

    init(maximumPage: Int) {
        self.maximumPage = maximumPage
    }

    var isRefreshing: Bool { refreshesInFlight > 0 }

    // MARK: First page

    /// Starts a first-page fetch. Balance it with `endRefresh()`.
    mutating func beginRefresh() -> Int {
        generation += 1
        refreshesInFlight += 1
        // An older page still in flight belongs to the old list and will be dropped.
        isLoadingMore = false
        return generation
    }

    mutating func endRefresh() {
        refreshesInFlight -= 1
    }

    func isLatestRefresh(_ refresh: Int) -> Bool {
        refresh == generation
    }

    /// The list after a first page arrived, or nil when a newer refresh already landed.
    ///
    /// - Parameters:
    ///   - keepingOlderPages: Put new items on top of the loaded pages instead of going
    ///     back to page 1, so returning to a list doesn't lose the user's place.
    ///   - losesFront: Items leave the front of the list over time, like upcoming matches
    ///     that begin. What follows then moves to earlier pages, so the last one is read again.
    ///   - hasNext: Whether the API says more pages follow; nil when it doesn't say.
    mutating func applyFirstPage<Item: Identifiable>(
        _ response: [Item],
        refresh: Int,
        to items: [Item],
        keepingOlderPages: Bool,
        losesFront: Bool = false,
        hasNext: Bool? = nil
    ) -> [Item]? {
        guard refresh > lastAppliedRefresh else { return nil }
        lastAppliedRefresh = refresh
        error = nil

        let firstPage = Self.unique(response)
        if keepingOlderPages, nextPage > 2 {
            let newest = Set(firstPage.map(\.id))
            // Without any overlap there are unloaded items between the two, so start over.
            if items.contains(where: { newest.contains($0.id) }) {
                if losesFront {
                    nextPage -= 1
                    canLoadMore = true
                }
                return firstPage + items.filter { !newest.contains($0.id) }
            }
        }

        nextPage = 2
        repeatedPages = 0
        canLoadMore = !firstPage.isEmpty && hasNext != false && nextPage <= maximumPage
        return firstPage
    }

    // MARK: Older pages

    /// The next page to fetch, or nil when there is none or a load is already running.
    ///
    /// - Parameter automatic: The user scrolled rather than tapped. After a failure, or
    ///   several pages with nothing new, only a tap goes on, so scrolling around can't
    ///   hammer the API.
    mutating func beginPage(automatic: Bool) -> Request? {
        guard canLoadMore, !isLoadingMore, !isRefreshing else { return nil }
        if automatic {
            guard error == nil, repeatedPages < Self.repeatedPageLimit else { return nil }
        } else {
            repeatedPages = 0
        }
        isLoadingMore = true
        error = nil
        return Request(page: nextPage, generation: generation)
    }

    /// Whether the list `request` was made for is still the one on screen.
    func isCurrent(_ request: Request) -> Bool {
        request.generation == generation
    }

    /// Records a loaded page and returns the items in it that aren't listed yet.
    mutating func finishPage<Item: Identifiable>(
        _ response: [Item],
        for request: Request,
        after items: [Item],
        hasNext: Bool? = nil
    ) -> [Item] {
        guard isCurrent(request) else { return [] }
        isLoadingMore = false
        nextPage = request.page + 1

        let known = Set(items.map(\.id))
        let newItems = Self.unique(response).filter { !known.contains($0.id) }
        repeatedPages = newItems.isEmpty ? repeatedPages + 1 : 0
        canLoadMore = !response.isEmpty && hasNext != false && nextPage <= maximumPage
        return newItems
    }

    mutating func failPage(_ failure: Error, for request: Request) {
        guard isCurrent(request) else { return }
        isLoadingMore = false
        if failure is CancellationError { return }
        error = (failure as? LocalizedError)?.errorDescription ?? failure.localizedDescription
    }

    private static func unique<Item: Identifiable>(_ items: [Item]) -> [Item] {
        var seen = Set<Item.ID>()
        return items.filter { seen.insert($0.id).inserted }
    }
}

extension Array where Element: Identifiable {
    /// Whether `item` is close enough to the end that the next page should start loading.
    func isNearEnd(_ item: Element, within count: Int = 8) -> Bool {
        suffix(count).contains { $0.id == item.id }
    }
}
