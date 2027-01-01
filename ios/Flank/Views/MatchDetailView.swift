//
//  MatchDetailView.swift
//  Flank
//

import SwiftUI

/// When the match screen refreshes itself.
enum MatchDetailAutoRefresh {
    /// The API's edge cache holds live matches for 30 s, so polling at that rate adds
    /// no load on vlr.gg.
    static let liveInterval: TimeInterval = 30
    /// While refreshes keep failing (offline, rate limited, server down).
    static let failingInterval: TimeInterval = 120

    /// Seconds until the next automatic refresh, or `nil` when the match won't change
    /// on its own (completed, or no start time to wait for).
    ///
    /// Live matches, and scheduled ones past their start time, refresh every 30 s from
    /// when the last fetch finished. A scheduled match waits until its start time.
    static func delay(
        for detail: V3MatchDetail,
        lastFetchFinishedAt: Date?,
        isFailing: Bool,
        now: Date
    ) -> TimeInterval? {
        if !detail.mayBeLive(now: now) {
            guard detail.status == .scheduled, let startsAt = detail.startsAt, startsAt > now else {
                return nil
            }
            return startsAt.timeIntervalSince(now)
        }
        let interval = isFailing ? failingInterval : liveInterval
        let elapsed = lastFetchFinishedAt.map { now.timeIntervalSince($0) } ?? interval
        return max(0, interval - elapsed)
    }
}

@MainActor
final class MatchDetailViewModel: ObservableObject {
    enum State {
        case idle
        case loading
        case loaded(V3MatchDetail, isStale: Bool)
        case failed(message: String, retryable: Bool)
    }

    @Published private(set) var state: State = .idle

    let matchID: Int
    private let repository: V3MatchDetailRepository
    /// When the last load finished, successful or not.
    private(set) var lastFetchFinishedAt: Date?
    /// When the detail shown was asked for, unless it is only a saved copy.
    private(set) var lastFreshAt: Date?
    /// Whether the last load failed, so automatic refreshes back off.
    private(set) var isFailing = false

    init(matchID: Int, repository: V3MatchDetailRepository = .shared) {
        self.matchID = matchID
        self.repository = repository
    }

    var loadedDetail: V3MatchDetail? {
        if case .loaded(let detail, _) = state { return detail }
        return nil
    }

    /// Seconds until the next automatic refresh, or `nil` when none is needed.
    func autoRefreshDelay(now: Date = Date()) -> TimeInterval? {
        guard let detail = loadedDetail else { return nil }
        return MatchDetailAutoRefresh.delay(
            for: detail,
            lastFetchFinishedAt: lastFetchFinishedAt,
            isFailing: isFailing,
            now: now
        )
    }

    func load(forceRefresh: Bool = false) async {
        if case .loaded = state {
            // Keep cached content visible while an explicit refresh is in flight.
        } else {
            state = .loading
        }

        do {
            let result = try await repository.detail(id: matchID, forceRefresh: forceRefresh)
            try Task.checkCancellation()
            lastFetchFinishedAt = Date()
            isFailing = result.isStale
            if !result.isStale { lastFreshAt = result.askedAt }
            state = .loaded(result.detail, isStale: result.isStale)
        } catch is CancellationError {
            return
        } catch {
            guard !Task.isCancelled else { return }
            lastFetchFinishedAt = Date()
            isFailing = true
            let retryable = (error as? VLRAPIError)?.isRetryable ?? true
            state = .failed(
                message: (error as? LocalizedError)?.errorDescription ?? error.localizedDescription,
                retryable: retryable
            )
        }
    }
}

/// One match: its card, what to do about it, and the details in as few tabs as they need.
/// The tabs live in Design/Screens/Match.
struct MatchDetailView: View {
    private enum Section: String, CaseIterable, Identifiable {
        case overview
        case players
        case rounds
        case economy
        case history

        var id: Self { self }

        var title: LocalizedStringKey {
            switch self {
            case .overview: "Overview"
            case .players: "Players"
            case .rounds: "Rounds"
            case .economy: "Economy"
            case .history: "History"
            }
        }
    }

    /// Pages opened from inside a tray, which has no navigation of its own.
    private enum Destination: Hashable {
        case player(V3PlayerRef)
        case replay(V3Game, round: Int?)
    }

    @StateObject private var viewModel: MatchDetailViewModel
    @State private var selectedSection: Section = .overview
    /// The map picked in any of the tabs, so it stays picked in the others. Nil is all.
    @State private var mapID: Int?
    @State private var playersTeam = 0
    /// Kept here so switching sections doesn't load them again.
    @State private var playerPhotos = PlayerPhotos()
    @State private var destination: Destination?
    @State private var reloadToken = 0
    /// Earlier meetings are other matches, so showing this one's result doesn't show theirs.
    @State private var historyReveal = PageReveal()
    @State private var scroll = SectionScroll()
    @State private var glow: ScreenGlow
    @State private var scrollPosition = ScrollPosition(edge: .top)
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase

    /// Restarts the auto-refresh loop when the match's status changes or the app
    /// returns to the foreground.
    private var liveRefreshID: String {
        let status = viewModel.loadedDetail?.status.rawValue ?? "none"
        return "\(viewModel.matchID)-\(status)-\(scenePhase == .active)"
    }

    private let summary: V3Match?
    private let fallbackURL: String?

    init(match: V3Match, repository: V3MatchDetailRepository = .shared) {
        summary = match
        _glow = State(initialValue: GlowSource.match(match).cached)
        fallbackURL = match.url
        _viewModel = StateObject(
            wrappedValue: MatchDetailViewModel(matchID: match.id, repository: repository)
        )
    }

    init(
        matchID: Int,
        fallbackURL: String? = nil,
        repository: V3MatchDetailRepository = .shared
    ) {
        summary = nil
        _glow = State(initialValue: .none)
        self.fallbackURL = fallbackURL
        _viewModel = StateObject(
            wrappedValue: MatchDetailViewModel(matchID: matchID, repository: repository)
        )
    }

    var body: some View {
        ScrollView {
            VStack(spacing: 0) {
                card
                content
            }
            .padding(.bottom, 32)
        }
        .scrollIndicators(.hidden)
        .scrollPosition($scrollPosition)
        .refreshable { await viewModel.load(forceRefresh: true) }
        // Already without the bar and the home indicator.
        .onScrollGeometryChange(for: CGFloat.self, of: \.containerSize.height) { _, height in
            scroll.viewport = height
        }
        .onScrollGeometryChange(for: CGFloat.self) { geometry in
            geometry.contentOffset.y + geometry.contentInsets.top
        } action: { _, offset in
            scroll.offset = offset
        }
        .entranceScope()
        .detailScreen(title: barTitle, page: .match(viewModel.matchID), glow: glow) {
            if let url = VLRAPI.pageURL(from: currentVLRURL) {
                CircleIconLink(systemImage: "arrow.up.right", label: "View on VLR.GG", destination: url)
                    .accessibilityHint("Opens the match on VLR.GG")
            }
        }
        .updatesGlow($glow, from: glowSource)
        .navigationDestination(item: $destination) { destination in
            switch destination {
            case .player(let player):
                if let id = player.id {
                    PlayerProfileView(playerID: id, name: player.name)
                }
            case .replay(let game, let round):
                replay(game, round: round)
            }
        }
        .task(id: "\(viewModel.matchID)-\(reloadToken)") {
            await viewModel.load()
        }
        // Not `onDisappear`, which also runs when a player or a replay opens from here.
        .onPageClosed { [viewModel] in
            if viewModel.loadedDetail != nil { ReviewPrompt.shared.matchRead() }
        }
        .onChange(of: viewModel.lastFreshAt) { _, askedAt in
            guard let askedAt, let detail = viewModel.loadedDetail else { return }
            Task { await MatchActivityController.shared.update(with: detail, askedAt: askedAt) }
        }
        .task(id: liveRefreshID) {
            // Live scores refresh on their own while the match is on screen and the app
            // is in the foreground, counting from the last fetch: coming back after 30 s
            // or more refreshes straight away. A scheduled match starts refreshing once
            // its start time passes; failing refreshes back off. See `MatchDetailAutoRefresh`.
            guard scenePhase == .active else { return }
            while !Task.isCancelled {
                guard let delay = viewModel.autoRefreshDelay() else { return }
                if delay > 0 {
                    do {
                        try await Task.sleep(for: .seconds(delay))
                    } catch {
                        return
                    }
                    continue
                }
                await viewModel.load(forceRefresh: true)
            }
        }
    }

    private var spoilers: SpoilerGuard { .shared }

    private var glowSource: GlowSource? {
        guard let teams = viewModel.loadedDetail?.teams ?? summary?.teams else { return nil }
        return .match(teams, matchID: viewModel.matchID)
    }

    // MARK: Card

    /// One card through loading and refreshes, so its score rolls and nothing jumps when
    /// the details land. Until then the list's own copy of the match fills it.
    @ViewBuilder
    private var card: some View {
        let detail = viewModel.loadedDetail
        if let facts = detail.map(MatchFacts.init) ?? summary.map(MatchFacts.init) {
            MatchCard(facts, style: .hero, linksTeams: true)
                .detailHeading()
                .padding(.horizontal, Space.gutter)
                .padding(.top, 8)
                .onGeometryChange(for: CGFloat.self, of: \.size.height) { scroll.cardHeight = $0 }
        }
    }

    /// The score once the card has scrolled away: "JL 2–1 MIR".
    private var barTitle: String? {
        if let detail = viewModel.loadedDetail {
            let board = MatchBoard(detail: detail)
            let (one, two) = (board.shortName(0), board.shortName(1))
            if spoilers.facts(MatchFacts(detail)).hasScore, let first = board.team(0)?.score, let second = board.team(1)?.score {
                return "\(one) \(first)–\(second) \(two)"
            }
            return String(localized: "\(one) vs \(two)")
        }
        return summary.map { String(localized: "\($0.firstTeam?.name ?? "TBD") vs \($0.secondTeam?.name ?? "TBD")") }
    }

    // MARK: Content

    @ViewBuilder
    private var content: some View {
        switch viewModel.state {
        case .idle, .loading:
            VStack(spacing: 20) {
                if summary == nil {
                    SkeletonCard(height: 280)
                }
                SkeletonCard(height: 54, cornerRadius: 27)
                SkeletonRows(count: 5)
            }
            .skeletonGroup()
            .padding(.horizontal, Space.gutter)
            .padding(.top, summary == nil ? 8 : 12)
        case .failed(let message, let retryable):
            // The list's copy of the match still has the score.
            if let summary, spoilers.hidesResult(matchID: summary.id, status: summary.status) {
                Button("Show result") {
                    withAnimation(Motion.unless(reduceMotion, Motion.move)) { spoilers.reveal(matchID: summary.id) }
                }
                .buttonStyle(.pillQuiet)
                .padding(.horizontal, Space.gutter)
                .padding(.top, 12)
                .transition(.makingWay(reduceMotion: reduceMotion))
            }
            FailureState(title: "Couldn’t load the match", message: message, retryable: retryable) {
                reloadToken += 1
            }
            .padding(.horizontal, Space.gutter)
            .padding(.top, summary == nil ? 80 : 0)
        case .loaded(let detail, let isStale):
            loadedContent(MatchBoard(detail: detail), isStale: isStale)
        }
    }

    @ViewBuilder
    private func loadedContent(_ board: MatchBoard, isStale: Bool) -> some View {
        let detail = board.detail
        VStack(spacing: 12) {
            if !MatchActions.isEmpty(for: detail, isStale: isStale) {
                MatchActions(detail: detail, isStale: isStale)
            }
            if isStale {
                Notice("Showing a saved copy. Pull to try again.", systemImage: "icloud.slash")
            }
        }
        .padding(.horizontal, Space.gutter)
        .padding(.top, 12)
        .onGeometryChange(for: CGFloat.self, of: \.size.height) { scroll.actionsHeight = $0 }
        .appearIn(index: 0)

        if spoilers.hidesResult(matchID: detail.id, status: detail.status) {
            HiddenResults(
                title: "No spoilers",
                message: detail.status == .live
                    ? "The score and everything about the maps so far are hidden."
                    : "The score and everything about the maps are hidden.",
                actionTitle: detail.status == .live ? "Show score" : "Show result"
            ) {
                spoilers.reveal(matchID: detail.id)
            }
            .appearIn(index: 1)
        } else {
            Group { sections(board) }
                .transition(.makingWay(reduceMotion: reduceMotion))
        }
    }

    @ViewBuilder
    private func sections(_ board: MatchBoard) -> some View {
        let sections = availableSections(board)
        let section = sections.contains(selectedSection) ? selectedSection : .overview
        if sections.count > 1 {
            ChipPicker(
                "Match detail section",
                options: sections,
                selection: Binding(get: { section }, set: select)
            ) {
                Text($0.title)
            }
            .padding(.vertical, 8)
            .padding(.top, 4)
            .appearIn(index: 1)
            .detailPinnedHeader()
            .onGeometryChange(for: CGFloat.self, of: \.size.height) { scroll.tabsHeight = $0 }
            .sticksToTop()
        }

        DirectionalSwitcher(selection: section, order: sections) { section in
            switch section {
            case .overview:
                MatchOverviewSection(
                    board: board,
                    onReplay: { destination = .replay($0, round: nil) },
                    onPlayers: { game in
                        mapID = game.id
                        select(.players)
                    }
                )
            case .players:
                MatchPlayersSection(board: board, photos: playerPhotos, mapID: $mapID, team: $playersTeam) {
                    destination = .player($0)
                }
            case .rounds:
                MatchRoundsSection(board: board, mapID: $mapID) { game, round in
                    destination = .replay(game, round: round)
                }
            case .economy:
                MatchEconomySection(board: board, mapID: $mapID)
            case .history:
                if historyReveal.hidesResults {
                    HiddenResults(
                        title: "Earlier results are hidden",
                        message: "They may be from matches you haven’t watched yet.",
                        actionTitle: "Show results"
                    ) {
                        historyReveal.show()
                    }
                } else {
                    MatchHistorySection(board: board)
                        .transition(.makingWay(reduceMotion: reduceMotion))
                }
            }
        }
        .padding(.top, 12)
        // Room for the page to stay where it is when a short section follows a long one
        // that was scrolled.
        .frame(minHeight: scroll.holdsHeight ? scroll.sectionHeight : 0, alignment: .top)
        .appearIn(index: 2)
        .onChange(of: sections) { _, sections in
            if !sections.contains(selectedSection) { selectedSection = .overview }
        }
    }

    private func select(_ section: Section) {
        // A new section opens at its top instead of wherever the last one was scrolled
        // to. Left alone while the card is still on screen.
        let isPinned = scroll.offset > scroll.pinnedOffset
        scroll.holdHeight()
        selectedSection = section
        if isPinned { scrollPosition.scrollTo(y: scroll.pinnedOffset) }
    }

    private func availableSections(_ board: MatchBoard) -> [Section] {
        Section.allCases.filter { section in
            switch section {
            case .overview: true
            case .players: board.hasLineups || !board.gamesWithStats.isEmpty
            case .rounds: !board.gamesWithRounds.isEmpty
            case .economy: !board.detail.economy.isEmpty || !board.gamesWithEconomy.isEmpty
            case .history: !board.detail.headToHead.isEmpty
            }
        }
    }

    /// The live map counts as in progress even when the API didn't mark it so; otherwise
    /// its partial replay would be saved as final.
    private func replay(_ game: V3Game, round: Int?) -> some View {
        let board = viewModel.loadedDetail.map(MatchBoard.init)
        return MatchReplayView(
            matchID: viewModel.matchID,
            gameID: game.id,
            mapName: board?.mapName(game),
            teams: board?.detail.teams ?? [],
            isMapInProgress: game.status == .inProgress || board?.liveGameID == game.id,
            initialRound: round
        )
    }

    private var currentVLRURL: String? {
        viewModel.loadedDetail?.url ?? summary?.url ?? fallbackURL
    }
}

/// Where the page is scrolled to. Following the offset itself would redraw the page on
/// every frame, so only what changes now and then can be observed.
@MainActor
@Observable
private final class SectionScroll {
    /// Whether a short section is stretched to fill the screen, so the page can stay
    /// scrolled where it was. Ends back at the top, where giving up the room moves nothing.
    private(set) var holdsHeight = false
    var viewport: CGFloat = 0
    var tabsHeight: CGFloat = 0
    @ObservationIgnored var cardHeight: CGFloat = 0
    @ObservationIgnored var actionsHeight: CGFloat = 0
    @ObservationIgnored var offset: CGFloat = 0 {
        didSet {
            if holdsHeight, offset <= 0 { holdsHeight = false }
        }
    }

    /// Call before switching sections.
    func holdHeight() {
        if offset > 0 { holdsHeight = true }
    }

    /// Where the tabs meet the bar.
    var pinnedOffset: CGFloat { cardHeight + actionsHeight }

    /// What is left of the screen under the pinned tabs.
    var sectionHeight: CGFloat { max(0, viewport - tabsHeight) }
}
