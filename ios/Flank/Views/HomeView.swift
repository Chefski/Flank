//
//  HomeView.swift
//  Flank
//

import SwiftUI

/// The Matches tab: what is on now (or next), then everything coming up or just played.
struct HomeView: View {
    /// Matches opened from outside the list; see `MatchRouter`.
    @Binding var path: [MatchRoute]

    @State private var list: HomeMatchList
    @State private var listRetryToken = 0
    @State private var showingSettings = false
    @State private var isSearching = false
    @State private var searchText = ""
    @State private var searchOpenings = 0
    /// The day picked in either list. Left alone when that list has no such day; see `page`.
    @State private var pickedDay: Date?
    /// The live match in front of the others.
    @State private var frontID: V3Match.ID?
    @State private var glow = ScreenGlow.none
    /// What the card above the list shows. Follows `currentLead` with an animation.
    @State private var lead = Lead()
    @AppStorage("matchesFavoritesOnly") private var favoritesOnly = false
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.scrollToTopTrigger) private var scrollToTopTrigger
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @StateObject private var pastResults = ShowResults()
    @StateObject private var upcomingMatches = ShowUpcoming()
    @StateObject private var schedule = ShowSchedule()
    @StateObject private var liveMatches = ShowLive()

    init(path: Binding<[MatchRoute]>) {
        _path = path
        // Settled before the first frame, so the lists don't slide in from a blank tab.
        _list = State(initialValue: .preferred)
    }

    private var favorites: FavoriteTeamsStore { .shared }

    /// The favourites filter only applies while there are favourites to filter by.
    private var isFilteringFavorites: Bool {
        favoritesOnly && !favorites.ids.isEmpty
    }

    /// Whether search or the favourites filter hides some of the loaded matches.
    private var isFilteringMatches: Bool {
        isFilteringFavorites || !searchText.isEmpty
    }

    /// What is below the card. Searching looks through every day.
    private func page(days: [Date]) -> HomePage {
        HomePage(list: list, day: isSearching ? nil : pickedDay.flatMap { days.contains($0) ? $0 : nil })
    }

    private var livePolling: LiveScorePolling {
        LiveScorePolling(
            isActive: scenePhase == .active,
            hasLiveMatches: !liveMatches.matches.isEmpty,
            state: liveMatches.state
        )
    }

    var body: some View {
        let scheduled = scheduledMatches
        let days = days(of: list == .upcoming ? scheduled : pastResults.matches)
        let page = page(days: days)
        TabNavigation(.matches, path: $path) {
            ScreenScaffold("Matches", glow: glow, resetID: page) {
                DirectionalSwitcher(selection: page, order: pages(days: days)) { page in
                    LazyVStack(alignment: .leading, spacing: 0) {
                        switch page.list {
                        case .upcoming: upcomingList(scheduled, day: page.day)
                        case .results: resultsList(day: page.day)
                        }
                    }
                    .padding(.horizontal, Space.gutter)
                }
            } trailing: {
                if !favorites.ids.isEmpty {
                    CircleIconButton(
                        systemImage: favoritesOnly ? "star.fill" : "star",
                        label: "Show only favourite teams",
                        isOn: favoritesOnly,
                        tint: .brand
                    ) {
                        withAnimation(Motion.unless(reduceMotion, Motion.move)) { favoritesOnly.toggle() }
                    }
                }
                CircleIconButton(systemImage: "gearshape.fill", label: "Settings") {
                    showingSettings = true
                }
                .accessibilityHint("Opens app settings")
            } lead: {
                if !isSearching, !lead.isEmpty {
                    HomeLead(
                        content: lead.content,
                        savedNotice: liveSavedNotice,
                        unavailableMessage: lead.unavailableMessage,
                        onFront: { frontID = $0 },
                        retry: { Task { await liveMatches.fetch() } }
                    )
                    .transition(.foldingUp(reduceMotion: reduceMotion))
                }
            } pinned: {
                HomeListHeader(
                    list: $list,
                    isSearching: $isSearching,
                    searchText: $searchText,
                    // One day is no choice.
                    days: days.count > 1 ? days : [],
                    isLoading: list == .upcoming
                        ? scheduled.isEmpty && scheduleState.isFirstLoad
                        : pastResults.matches.isEmpty && pastResults.state.isFirstLoad,
                    day: Binding(get: { page.day }, set: { pickedDay = $0 }),
                    onReachLastDay: loadMoreDays
                )
            }
            .updatesGlow($glow, from: glowSource)
            .entranceScope()
            .onAppear { lead = currentLead }
            .onChange(of: currentLead) { _, currentLead in
                if currentLead.takesSameSpace(as: lead) {
                    lead = currentLead
                } else {
                    withAnimation(Motion.unless(reduceMotion, Motion.move)) { lead = currentLead }
                }
            }
            // Searching starts at the top of the list, wherever the button was pressed.
            .environment(\.scrollToTopTrigger, scrollToTopTrigger + searchOpenings)
            .onChange(of: isSearching) {
                if isSearching { searchOpenings += 1 }
            }
            .scrollDismissesKeyboard(.immediately)
            .refreshable {
                async let live: Void = liveMatches.fetch()
                async let upcoming: Void = upcomingMatches.fetch()
                async let later: Void = schedule.fetch()
                async let results: Void = pastResults.fetch()
                _ = await (live, upcoming, later, results)
            }
            .task {
                await liveMatches.fetch()
            }
            .task(id: "\(list)-\(listRetryToken)") {
                switch list {
                case .upcoming:
                    async let soon: Void = upcomingMatches.fetch()
                    async let later: Void = schedule.fetch(keepingOlderPages: true)
                    _ = await (soon, later)
                case .results:
                    // The card above the results shows the next match.
                    async let next: Void = fetchNextMatchIfNeeded()
                    // Runs again on the way back from a match, so keep the pages loaded.
                    async let results: Void = pastResults.fetch(keepingOlderPages: true)
                    _ = await (next, results)
                }
            }
            .task(id: livePolling) {
                // Refresh live scores while Matches is on screen and the app is in
                // the foreground. Coming back to the foreground after the interval
                // refreshes straight away. Restarts when the interval changes, so
                // finding live matches ends a long idle wait.
                guard livePolling.isActive else { return }
                while !Task.isCancelled {
                    let interval = livePolling.interval
                    let elapsed = liveMatches.lastFetchFinishedAt.map { Date().timeIntervalSince($0) } ?? 0
                    if elapsed < interval {
                        do {
                            try await Task.sleep(for: .seconds(interval - elapsed))
                        } catch {
                            return
                        }
                        continue
                    }
                    await liveMatches.fetch()
                }
            }
            .onChange(of: liveMatches.lastFreshAt) {
                Task { await MatchActivityController.shared.refresh() }
            }
        } destination: { route in
            MatchDetailView(matchID: route.matchID)
                .id(route)
        }
        // Out here, as folding iPhone Duo moves the list and would start the sheet over.
        .sheet(isPresented: $showingSettings) {
            SettingsView()
        }
    }

    private func fetchNextMatchIfNeeded() async {
        guard upcomingMatches.lastFetchFinishedAt == nil else { return }
        await upcomingMatches.fetch()
    }

    // MARK: Days

    private var scheduledMatches: [V3Match] {
        MatchSchedule.merging(soon: upcomingMatches.matches, later: schedule.matches)
    }

    private func days(of matches: [V3Match]) -> [Date] {
        MatchDay.grouping(filteredByFavorites(matches)).compactMap(\.date)
    }

    /// Everything the switcher can go to, as the tabs and chips show it. Only the list on
    /// screen needs its days.
    private func pages(days: [Date]) -> [HomePage] {
        HomeMatchList.allCases.flatMap { list in
            [HomePage(list: list)] + (list == self.list ? days.map { HomePage(list: list, day: $0) } : [])
        }
    }

    private func loadMoreDays() {
        let store = list == .upcoming ? schedule : pastResults
        let lastDay = days(of: store.matches).last
        Task {
            // A page can be all one day, which adds no chip to scroll to.
            for _ in 0..<3 where days(of: store.matches).last == lastDay {
                await store.loadMore(automatic: true)
            }
        }
    }

    /// Whether the next page can still add to `day`, as pages end in the middle of one.
    private func mayGoOn(_ day: Date, in list: HomeMatchList) -> Bool {
        // Not the merged list: the short one can be ahead of the pages loaded so far.
        let loaded = list == .upcoming ? schedule.matches : pastResults.matches
        guard let last = loaded.last(where: { $0.scheduledAt != nil })?.scheduledAt else { return false }
        let lastDay = Calendar.current.startOfDay(for: last)
        return list == .upcoming ? lastDay <= day : lastDay >= day
    }

    // MARK: Lead

    /// The card's teams. Nil while it is still to come.
    private var glowSource: GlowSource? {
        switch lead.content {
        case .live(let matches): (matches.first { $0.id == frontID } ?? matches.first).map(GlowSource.match)
        case .next(let match): .match(match)
        case .loading: nil
        case .nothing: .logo(nil)
        }
    }

    private struct Lead: Equatable {
        var content = HomeLead.Content.loading
        var unavailableMessage: String?

        var isEmpty: Bool { content == .nothing && unavailableMessage == nil }

        func takesSameSpace(as other: Lead) -> Bool {
            content.stage == other.content.stage && unavailableMessage == other.unavailableMessage
        }
    }

    private var currentLead: Lead {
        Lead(content: leadContent, unavailableMessage: liveUnavailableMessage)
    }

    private var leadContent: HomeLead.Content {
        if !liveMatches.matches.isEmpty { return .live(liveMatches.matches) }
        if let nextMatch { return .next(nextMatch) }
        // Only a first load that can still end in a card holds a place for one.
        let isWaiting = liveMatches.state.isFirstLoad
            || (upcomingMatches.matches.isEmpty && upcomingMatches.state.isFirstLoad)
        return isWaiting ? .loading : .nothing
    }

    /// The match to look forward to: a favourite team's next one, or else the first of all.
    private var nextMatch: V3Match? {
        // A match that should have begun stays a while, until the live list picks it up.
        let earliest = Date.now.addingTimeInterval(-15 * 60)
        let ahead = upcomingMatches.matches.filter { match in
            match.status == .scheduled && match.startsAt.map { $0 > earliest } == true
        }
        let matcher = FavoriteTeamMatcher(favorites.teams)
        let favorite = ahead.first { matcher.matches($0) }
        return isFilteringFavorites ? favorite : favorite ?? ahead.first
    }

    private var liveSavedNotice: RefreshFailure? {
        guard !liveMatches.matches.isEmpty,
              case .showingSaved(let message, let isOffline) = liveMatches.state else { return nil }
        return RefreshFailure(message: message, isOffline: isOffline)
    }

    /// Left out while the list below failed too: it says the same, and its retry covers both.
    private var liveUnavailableMessage: String? {
        guard case .failed(let message, _) = liveMatches.state, liveMatches.matches.isEmpty else { return nil }
        let below = list == .upcoming ? upcomingMatches.state : pastResults.state
        return below.isFailed ? nil : message
    }

    // MARK: Lists

    @ViewBuilder
    private func upcomingList(_ scheduled: [V3Match], day: Date?) -> some View {
        let matches = filtered(scheduled, day: day)
        // The card above already shows it, so the list goes on from there. Further down
        // it stays: that is where someone reading day by day looks for it. So it does on a
        // day of its own.
        let isFirstInLead = !isSearching && day == nil && matches.first.map { lead.content == .next($0) } == true
        let rows = isFirstInLead ? Array(matches.dropFirst()) : matches
        if isFirstInLead, rows.isEmpty {
            savedNotice(for: scheduleState)
            Text(isFilteringFavorites ? "Nothing else coming up for your teams" : "Nothing else coming up")
                .font(.callout)
                .foregroundStyle(Color.inkSoft)
                .padding(.vertical, Space.row)
                .transition(rowTransition)
        } else {
            matchList(
                rows,
                state: scheduleState,
                emptyTitle: isFilteringFavorites
                    ? "No upcoming matches for your teams"
                    : searchText.isEmpty ? "No upcoming matches" : "No upcoming matches found",
                emptyIllustration: .calendar
            ) { match in
                if day == nil, !isFilteringMatches, scheduled.isNearEnd(match) {
                    Task { await schedule.loadMore(automatic: true) }
                }
            }
        }
        if !scheduleState.isFailing, schedule.state.isFailing { laterMatchesFailure }
        pagingFooter(
            for: schedule,
            title: "Load later matches",
            counted: "Looked through the next \(scheduled.count) matches",
            count: scheduled.count,
            day: day,
            isDayOpen: day.map { mayGoOn($0, in: .upcoming) } ?? false
        )
    }

    /// Under the matches of the next days, when those after them couldn't be refreshed.
    private var laterMatchesFailure: some View {
        PagingFooter(
            isLoading: schedule.paging.isRefreshing,
            error: String(localized: "Couldn’t refresh the matches after these."),
            canLoadMore: false,
            title: "Load later matches"
        ) { _ in
            Task { await schedule.fetch(keepingOlderPages: true) }
        }
    }

    /// Of both lists together. While the short one has matches, a failure of the long one is
    /// said below them; see `laterMatchesFailure`.
    private var scheduleState: ListLoadState {
        let isWaiting = upcomingMatches.matches.isEmpty && schedule.matches.isEmpty && schedule.state.isFirstLoad
        if upcomingMatches.state == .empty, isWaiting { return .loading }
        if upcomingMatches.state == .empty, schedule.state != .empty { return schedule.state }
        return upcomingMatches.state
    }

    @ViewBuilder
    private func resultsList(day: Date?) -> some View {
        matchList(
            filtered(pastResults.matches, day: day),
            state: pastResults.state,
            emptyTitle: isFilteringFavorites
                ? "No recent results for your teams"
                : searchText.isEmpty ? "No results yet" : "No results found",
            emptyIllustration: .trophy
        ) { match in
            if day == nil, !isFilteringMatches, pastResults.matches.isNearEnd(match) {
                Task { await pastResults.loadMore(automatic: true) }
            }
        }
        pagingFooter(
            for: pastResults,
            title: "Load older results",
            counted: "Looked through the latest \(pastResults.matches.count) results",
            count: pastResults.matches.count,
            day: day,
            isDayOpen: day.map { mayGoOn($0, in: .results) } ?? false
        )
    }

    @ViewBuilder
    private func matchList(
        _ matches: [V3Match],
        state: ListLoadState,
        emptyTitle: LocalizedStringKey,
        emptyIllustration: Illustration,
        onRowAppear: @escaping (V3Match) -> Void = { _ in }
    ) -> some View {
        savedNotice(for: state)

        if matches.isEmpty {
            switch state {
            case .idle, .loading:
                MatchListSkeleton()
            case .failed(let message, let retryable):
                FailureState(title: "Matches unavailable", message: message, retryable: retryable) {
                    listRetryToken += 1
                    if liveMatches.state.isFailed {
                        Task { await liveMatches.fetch() }
                    }
                }
            case .empty, .loaded, .showingSaved:
                EmptyState(
                    !searchText.isEmpty ? .magnifier : isFilteringFavorites ? .star : emptyIllustration,
                    title: emptyTitle
                )
                .transition(rowTransition)
            }
        } else {
            let entranceOrder = Dictionary(
                matches.prefix(8).enumerated().map { ($1.id, $0) },
                uniquingKeysWith: { first, _ in first }
            )
            ForEach(Array(MatchDay.grouping(matches).enumerated()), id: \.element.id) { index, day in
                MatchDayHeader(date: day.date)
                    .padding(.top, index == 0 ? 8 : 24)
                    .padding(.bottom, 4)
                    .appearIn(index: day.matches.first.flatMap { entranceOrder[$0.id] } ?? .max, list: "\(list)")
                    .transition(rowTransition)
                ForEach(day.matches) { match in
                    MatchRow(match: match)
                        .appearIn(index: entranceOrder[match.id] ?? .max, list: "\(list)")
                        .transition(rowTransition)
                        .onAppear { onRowAppear(match) }
                }
            }
        }
    }

    /// Searching and filtering move the whole list, header included, so rows wait for that.
    private var rowTransition: AnyTransition {
        .makingWay(delay: 0.24, reduceMotion: reduceMotion)
    }

    @ViewBuilder
    private func savedNotice(for state: ListLoadState) -> some View {
        if case .showingSaved(let message, let isOffline) = state {
            SavedMatchesNotice(failure: RefreshFailure(message: message, isOffline: isOffline))
                .padding(.vertical, 8)
        }
    }

    /// - Parameters:
    ///   - counted: Says how many matches a filter went through.
    ///   - isDayOpen: Whether more of `day` may be on the next page, which then loads by
    ///     itself. Any other day is complete and has no footer.
    @ViewBuilder
    private func pagingFooter(
        for store: V3MatchListStore,
        title: LocalizedStringKey,
        counted: LocalizedStringKey,
        count: Int,
        day: Date?,
        isDayOpen: Bool
    ) -> some View {
        if !store.matches.isEmpty, day == nil || isDayOpen {
            if day == nil, isFilteringMatches, store.paging.canLoadMore {
                // A page can hold no match for the filter; say the tap did something.
                Text(counted)
                    .font(.footnote.monospacedDigit())
                    .foregroundStyle(Color.inkSoft)
                    .contentTransition(.numericText())
                    .animation(Motion.unless(reduceMotion, Motion.move), value: count)
                    .frame(maxWidth: .infinity)
                    .padding(.top, 20)
                    .transition(rowTransition)
            }
            PagingFooter(
                paging: store.paging,
                title: title,
                loadsAutomatically: day != nil || !isFilteringMatches
            ) { automatic in
                Task { await store.loadMore(automatic: automatic) }
            }
            // A new one for each filter: it comes up from far below the screen, and would
            // otherwise land on the rows that are still leaving.
            .id(isFilteringMatches)
            .transition(rowTransition)
        }
    }

    private func filteredByFavorites(_ matches: [V3Match]) -> [V3Match] {
        guard isFilteringFavorites else { return matches }
        let matcher = FavoriteTeamMatcher(favorites.teams)
        return matches.filter { matcher.matches($0) }
    }

    private func filtered(_ matches: [V3Match], day: Date?) -> [V3Match] {
        var matches = filteredByFavorites(matches)
        if let day {
            matches = matches.filter { $0.scheduledAt.map { Calendar.current.isDate($0, inSameDayAs: day) } == true }
        }
        guard !searchText.isEmpty else { return matches }
        return matches.filter { match in
            match.teams.contains { $0.name.localizedCaseInsensitiveContains(searchText) }
                || match.event.name.localizedCaseInsensitiveContains(searchText)
                || match.event.stage?.localizedCaseInsensitiveContains(searchText) == true
                || match.event.series?.localizedCaseInsensitiveContains(searchText) == true
        }
    }
}

/// The two lists of the Matches tab.
enum HomeMatchList: Hashable, CaseIterable {
    case upcoming
    case results

    /// The one picked in Settings.
    static var preferred: Self {
        UserDefaults.standard.string(forKey: "defaultTab") == "Results" ? .results : .upcoming
    }
}

private extension FavoriteTeamMatcher {
    func matches(_ match: V3Match) -> Bool {
        match.teams.contains { matches(id: $0.id, name: $0.name) }
    }
}

private extension ListLoadState {
    var isFirstLoad: Bool { self == .idle || self == .loading }
}

/// How often the Matches tab refreshes live scores, counted from when the last fetch
/// finished. Equal values mean the running poll loop can carry on.
struct LiveScorePolling: Equatable {
    /// The API's edge cache holds live scores for 30 s, so polling at that rate adds no
    /// load on vlr.gg.
    static let liveInterval: TimeInterval = 30
    /// Nothing live, or the last refresh failed (offline, rate limited, server down).
    static let idleInterval: TimeInterval = 120

    /// Whether the app is in the foreground.
    let isActive: Bool
    let interval: TimeInterval

    init(isActive: Bool, hasLiveMatches: Bool, state: ListLoadState) {
        self.isActive = isActive
        interval = Self.interval(hasLiveMatches: hasLiveMatches, state: state)
    }

    static func interval(hasLiveMatches: Bool, state: ListLoadState) -> TimeInterval {
        if state.isFailing || !hasLiveMatches {
            return idleInterval
        }
        return liveInterval
    }
}
