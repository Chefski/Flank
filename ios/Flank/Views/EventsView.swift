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

    private var store: EventListStore {
        switch segment {
        case .ongoing, .upcoming: upcomingEvents
        case .completed: completedEvents
        }
    }

    var body: some View {
        NavigationStack {
            ZStack {
                VStack {
                    LinearGradient(
                        colors: [.primary.opacity(0.08), .clear],
                        startPoint: .top,
                        endPoint: .bottom
                    )
                    .frame(height: 120)
                    Spacer()
                }
                .ignoresSafeArea()

                ScrollView(showsIndicators: false) {
                    LazyVStack(spacing: 10) {
                        Picker("Event status", selection: $segment) {
                            ForEach(EventsSegment.allCases) { segment in
                                Text(segment.title).tag(segment)
                            }
                        }
                        .pickerStyle(.segmented)
                        .padding(.bottom, 6)

                        EventListContent(store: store, liveStore: liveEvents, segment: segment) {
                            Analytics.track(.retryTapped(surface: "events_\(segment.rawValue)"))
                            Task { await refresh() }
                        }
                    }
                    .padding(.horizontal)
                    .padding(.bottom, 24)
                }
                .refreshable {
                    await refresh()
                }
            }
            .navigationTitle("Events")
            .task(id: segment) {
                // Segments keep what they loaded; only pull-to-refresh and retry reload.
                async let live: Void = segment == .ongoing ? liveEvents.fetchIfNeeded() : ()
                await store.fetchIfNeeded()
                await live
            }
        }
    }

    private func refresh() async {
        let store = store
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
        if case .showingSaved(let message, let isOffline) = store.state {
            SavedDataBanner(
                offlineText: "Offline — showing saved events",
                failedText: "Couldn’t refresh — showing saved events",
                message: message,
                isOffline: isOffline
            )
        }

        let events = events
        if events.isEmpty {
            switch store.state {
            case .idle, .loading:
                ProgressView("Loading events…")
                    .frame(maxWidth: .infinity)
                    .padding(.top, 50)
            case .failed(let message, let retryable):
                ListFailureView(title: "Events unavailable", message: message, retryable: retryable, retry: retry)
                    .padding(.top, 30)
            case .empty, .loaded, .showingSaved:
                ContentUnavailableView(
                    emptyTitle,
                    systemImage: "trophy",
                    description: Text("VLR.GG didn’t list any events here.")
                )
                .padding(.top, 30)
            }
        } else {
            let liveIDs = segment == .completed ? [] : liveIDs
            ForEach(events) { event in
                EventRow(event: event, isLive: liveIDs.contains(event.id))
            }
            if store.query.supportsPagination {
                loadMoreFooter
            }
        }
    }

    private var emptyTitle: LocalizedStringKey {
        switch segment {
        case .ongoing: "No ongoing events"
        case .upcoming: "No upcoming events"
        case .completed: "No completed events"
        }
    }

    @ViewBuilder
    private var loadMoreFooter: some View {
        if store.isLoadingMore {
            ProgressView("Loading more events…")
                .frame(maxWidth: .infinity)
                .padding(.vertical, 16)
        } else if let error = store.loadMoreError {
            VStack(spacing: 8) {
                Text(error)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                Button("Try Again") {
                    Task { await store.loadMore() }
                }
                .buttonStyle(.bordered)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 16)
        } else if store.canLoadMore {
            Button {
                Task { await store.loadMore() }
            } label: {
                Text("Load More Events")
                    .frame(maxWidth: .infinity, minHeight: 44)
            }
            .buttonStyle(.bordered)
            .padding(.vertical, 8)
            .onAppear {
                Task { await store.loadMore() }
            }
        }
    }
}

struct EventRow: View {
    let event: V3EventSummary
    var isLive = false

    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        NavigationLink {
            EventDetailView(eventID: event.id, name: event.name, logo: event.image.preferred(for: colorScheme))
        } label: {
            HStack(alignment: .center, spacing: 14) {
                EventLogo(image: event.image, size: 52)

                VStack(alignment: .leading, spacing: 6) {
                    Text(event.name)
                        .font(.headline)
                        .foregroundStyle(.primary)
                        .multilineTextAlignment(.leading)
                        .lineLimit(2)

                    EventMetaLine(
                        dateText: event.dateText,
                        prize: event.prize.displayText,
                        regionCode: event.regionCode
                    )
                }

                Spacer(minLength: 4)

                statusBadge
            }
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Color(.secondarySystemBackground))
            .matchCardChrome(strokeOpacity: colorScheme == .dark ? 0.08 : 0.05)
        }
        .buttonStyle(MatchCardButtonStyle())
        .accessibilityElement(children: .combine)
        .accessibilityLabel(accessibilityLabel)
        .accessibilityHint("Opens event details")
    }

    /// Only "live" is called out: the segment already says ongoing, upcoming or completed.
    @ViewBuilder
    private var statusBadge: some View {
        if isLive {
            LiveBadge()
        }
    }

    private var accessibilityLabel: String {
        var parts = [event.name]
        if isLive {
            parts.append(String(localized: "Live"))
        } else if event.status == .ongoing {
            parts.append(String(localized: "Ongoing"))
        }
        if let dates = event.dateText?.nilIfBlank { parts.append(dates) }
        if let prize = event.prize.displayText {
            parts.append(String(localized: "Prize pool \(prize)"))
        }
        if let region = event.regionCode?.nilIfBlank {
            parts.append(isInternationalRegion(region) ? String(localized: "International") : region.uppercased())
        }
        return parts.joined(separator: ", ")
    }
}

/// Dates, prize pool and region as one wrapping line of captions.
struct EventMetaLine: View {
    let dateText: String?
    let prize: String?
    let regionCode: String?

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 10) { items }
            VStack(alignment: .leading, spacing: 3) { items }
        }
        .font(.caption)
        .foregroundStyle(.secondary)
        .lineLimit(1)
    }

    @ViewBuilder
    private var items: some View {
        if let dateText = dateText?.nilIfBlank {
            Label(dateText, systemImage: "calendar")
        }
        if let prize {
            Label(prize, systemImage: "dollarsign.circle")
        }
        if let region = regionCode?.nilIfBlank {
            if isInternationalRegion(region) {
                Image(systemName: "globe")
                    .accessibilityLabel("International")
            } else if let flag = countryFlag(region) {
                Text(flag)
            } else {
                Text(region.uppercased())
                    .fontWeight(.semibold)
            }
        }
    }
}

/// VLR.GG tags international and unknown locations "un", which isn't a country to
/// show a flag for.
func isInternationalRegion(_ code: String?) -> Bool {
    guard let code = code?.nilIfBlank?.lowercased() else { return false }
    return code == "un" || code == "int" || code == "world"
}

/// The flag for an event's region code, or nil for international and unknown regions.
func eventRegionFlag(_ code: String?) -> String? {
    isInternationalRegion(code) ? nil : countryFlag(code)
}

/// An event logo that follows the colour scheme, with a trophy while it loads.
struct EventLogo: View {
    let image: V3Image
    var fallback: String?
    let size: CGFloat

    @Environment(\.colorScheme) private var colorScheme

    private var resolvedLogo: String? {
        image.preferred(for: colorScheme) ?? fallback
    }

    var body: some View {
        AsyncImage(url: VLRAPI.imageURL(from: resolvedLogo)) { phase in
            if let image = phase.image {
                image
                    .resizable()
                    .scaledToFit()
                    // Many events have one black logo for both themes.
                    .logoContrast(for: resolvedLogo)
            } else {
                Image(systemName: "trophy.fill")
                    .font(.system(size: size * 0.4))
                    .foregroundStyle(.tertiary)
            }
        }
        .frame(width: size, height: size)
        .accessibilityHidden(true)
    }
}

#Preview {
    EventsView()
}
