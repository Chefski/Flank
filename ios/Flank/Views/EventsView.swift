//
//  EventsView.swift
//  Flank
//

import SwiftUI

/// The Events tab's segments. "Ongoing" and "Upcoming" both come from VLR.GG's
/// upcoming list, which mixes the two; the live list only marks which ongoing events
/// have a match on right now.
enum EventsSegment: String, CaseIterable, Identifiable {
    case ongoing
    case upcoming
    case completed

    var id: Self { self }

    var title: LocalizedStringKey {
        switch self {
        case .ongoing: "Ongoing"
        case .upcoming: "Upcoming"
        case .completed: "Completed"
        }
    }
}

struct EventsView: View {
    @State private var segment: EventsSegment = .ongoing

    @StateObject private var liveEvents = EventListStore(query: .live)
    @StateObject private var upcomingEvents = EventListStore(query: .upcoming)
    @StateObject private var completedEvents = EventListStore(query: .completed)

    private func store(for segment: EventsSegment) -> EventListStore {
        switch segment {
        case .ongoing, .upcoming: upcomingEvents
        case .completed: completedEvents
        }
    }

    var body: some View {
        TabNavigation(.events) {
            ScreenScaffold("Events", resetID: segment) {
                DirectionalSwitcher(selection: segment, order: EventsSegment.allCases) { segment in
                    EventListContent(store: store(for: segment), liveStore: liveEvents, segment: segment) {
                        Task { await refresh() }
                    }
                }
            } pinned: {
                TextTabs(
                    selection: $segment,
                    items: EventsSegment.allCases.map { TabItem($0.title, value: $0) }
                )
                .padding(.bottom, 4)
            }
            .entranceScope()
            .refreshable {
                await refresh()
            }
            .task(id: segment) {
                // Segments keep what they loaded; only pull-to-refresh and retry reload.
                async let live: Void = segment == .ongoing ? liveEvents.fetchIfNeeded() : ()
                await store(for: segment).fetchIfNeeded()
                await live
            }
        }
    }

    private func refresh() async {
        let store = store(for: segment)
        async let live: Void = segment == .ongoing ? liveEvents.fetch() : ()
        await store.fetch()
        await live
    }
}

/// The rows of one segment, observing its store so pagination updates redraw.
private struct EventListContent: View {
    @ObservedObject var store: EventListStore
    @ObservedObject var liveStore: EventListStore
    let segment: EventsSegment
    let retry: () -> Void

    /// IDs of events with a match live right now.
    private var liveIDs: Set<Int> {
        Set(liveStore.events.map(\.id))
    }

    private var events: [V3EventSummary] {
        switch segment {
        case .ongoing:
            let liveIDs = liveIDs
            let ongoing = store.events.filter { $0.status == .ongoing || liveIDs.contains($0.id) }
            let listed = Set(ongoing.map(\.id))
            // A live event missing from the upcoming list still belongs here. Wait only
            // while the upcoming list has nothing to show yet, so a saved or failed
            // list (offline) doesn't hide live events.
            let upcomingSettled: Bool = {
                if store.hasLoaded || !store.events.isEmpty { return true }
                if case .failed = store.state { return true }
                return false
            }()
            let unlisted = upcomingSettled ? liveStore.events.filter { !listed.contains($0.id) } : []
            let live = ongoing.filter { liveIDs.contains($0.id) } + unlisted
            return live + ongoing.filter { !liveIDs.contains($0.id) }
        case .upcoming:
            return store.events.filter { $0.status != .ongoing && !liveIDs.contains($0.id) }
        case .completed:
            return store.events
        }
    }

    var body: some View {
        LazyVStack(spacing: 0) {
            if case .showingSaved(let message, let isOffline) = store.state {
                SavedDataNotice(
                    offlineText: "Offline. Showing saved events.",
                    failedText: "Couldn’t refresh. Showing saved events.",
                    message: message,
                    isOffline: isOffline
                )
                .padding(.vertical, 8)
            }

            let events = events
            if events.isEmpty {
                switch store.state {
                case .idle, .loading:
                    SkeletonRows(count: 7)
                case .failed(let message, let retryable):
                    FailureState(title: "Events unavailable", message: message, retryable: retryable, retry: retry)
                case .empty, .loaded, .showingSaved:
                    EmptyState(.trophy, title: emptyTitle, message: "VLR.GG didn’t list any events here.")
                }
            } else {
                let liveIDs = segment == .completed ? [] : liveIDs
                ForEach(Array(events.enumerated()), id: \.element.id) { index, event in
                    EventRow(event: event, isLive: liveIDs.contains(event.id))
                        .appearIn(index: index, list: segment.rawValue)
                }
                if store.query.supportsPagination {
                    PagingFooter(
                        // Also covers a refresh, so the footer loads after it, not during.
                        isLoading: store.isLoadingMore || (store.isRefreshing && store.canLoadMore),
                        error: store.loadMoreError,
                        canLoadMore: store.canLoadMore,
                        title: "Load more events"
                    ) { _ in
                        Task { await store.loadMore() }
                    }
                }
            }
        }
        .padding(.horizontal, Space.gutter)
    }

    private var emptyTitle: LocalizedStringKey {
        switch segment {
        case .ongoing: "No ongoing events"
        case .upcoming: "No upcoming events"
        case .completed: "No completed events"
        }
    }
}

#Preview {
    EventsView()
}
