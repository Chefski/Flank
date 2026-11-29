//
//  MatchDetailView.swift
//  Flank
//

import EventKit
import FluidGradient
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

    private var isShowingStale: Bool {
        if case .loaded(_, let isStale) = state { return isStale }
        return false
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
        let wasStale = isShowingStale
        let wasFailed: Bool
        if case .failed = state { wasFailed = true } else { wasFailed = false }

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
            // Report the cached copy once, when the screen falls back to it, not per poll.
            if result.isStale && !wasStale {
                Analytics.track(.offlineCachePresented(surface: "match_detail", category: nil))
            }
            state = .loaded(result.detail, isStale: result.isStale)
        } catch is CancellationError {
            return
        } catch {
            guard !Task.isCancelled else { return }
            lastFetchFinishedAt = Date()
            isFailing = true
            let retryable = (error as? VLRAPIError)?.isRetryable ?? true
            if !wasFailed {
                Analytics.track(
                    .loadFailed(
                        surface: "match_detail",
                        category: AnalyticsErrorCategory(error),
                        retryable: retryable
                    )
                )
            }
            state = .failed(
                message: (error as? LocalizedError)?.errorDescription ?? error.localizedDescription,
                retryable: retryable
            )
        }
    }
}

struct MatchDetailView: View {
    private enum StreamProvider: String, CaseIterable, Identifiable {
        case twitch
        case youtube
        case other

        var id: Self { self }

        var title: String {
            switch self {
            case .twitch: "Twitch"
            case .youtube: "YouTube"
            case .other: "Other streams"
            }
        }

        var assetName: String? {
            switch self {
            case .twitch: "twitchLogo"
            case .youtube: "youtubeLogo"
            case .other: nil
            }
        }

        func contains(_ platform: String?) -> Bool {
            let platform = platform?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() ?? ""
            switch self {
            case .twitch:
                return platform.contains("twitch")
            case .youtube:
                return platform.contains("youtube") || platform == "yt"
            case .other:
                return !StreamProvider.twitch.contains(platform)
                    && !StreamProvider.youtube.contains(platform)
            }
        }
    }

    private enum Section: String, CaseIterable, Identifiable {
        case overview = "Overview"
        case maps = "Maps"
        case stats = "Stats"
        case rounds = "Rounds"
        case economy = "Economy"
        case history = "History"

        var id: Self { self }

        var symbol: String {
            switch self {
            case .overview: "rectangle.grid.1x2"
            case .maps: "map"
            case .stats: "chart.bar.xaxis"
            case .rounds: "circle.grid.3x3"
            case .economy: "creditcard"
            case .history: "clock.arrow.circlepath"
            }
        }
    }

    @StateObject private var viewModel: MatchDetailViewModel
    @State private var selectedSection: Section = .overview
    @State private var reloadToken = 0
    @State private var showingCalendarAlert = false
    @State private var calendarAlertMessage = ""
    @State private var hasTrackedOpen = false
    @State private var heroHeight: CGFloat = 0
    @State private var isSectionPickerPinned = false
    @Namespace private var sectionNamespace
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
    private let analyticsSource: String

    init(match: V3Match, repository: V3MatchDetailRepository = .shared) {
        summary = match
        fallbackURL = match.url
        analyticsSource = match.source.rawValue
        _viewModel = StateObject(
            wrappedValue: MatchDetailViewModel(matchID: match.id, repository: repository)
        )
    }

    init(
        matchID: Int,
        fallbackURL: String? = nil,
        source: String = "direct",
        repository: V3MatchDetailRepository = .shared
    ) {
        summary = nil
        self.fallbackURL = fallbackURL
        analyticsSource = source
        _viewModel = StateObject(
            wrappedValue: MatchDetailViewModel(matchID: matchID, repository: repository)
        )
    }

    var body: some View {
        ZStack {
            Color(uiColor: .systemGroupedBackground)
                .ignoresSafeArea()

            content
        }
        .navigationTitle("Match")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                if let url = VLRAPI.pageURL(from: currentVLRURL) {
                    Link(destination: url) {
                        Label("View on VLR.GG", systemImage: "arrow.up.right.square")
                    }
                    .simultaneousGesture(TapGesture().onEnded {
                        Analytics.track(
                            .externalLinkOpened(
                                destination: "vlr",
                                type: .match,
                                id: String(viewModel.matchID),
                                source: "match_detail"
                            )
                        )
                    })
                    .accessibilityHint("Opens the match on VLR.GG")
                }
            }
        }
        .task(id: "\(viewModel.matchID)-\(reloadToken)") {
            await viewModel.load()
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
        .onAppear {
            guard !hasTrackedOpen else { return }
            hasTrackedOpen = true
            Analytics.track(
                .contentOpened(
                    type: .match,
                    id: String(viewModel.matchID),
                    source: analyticsSource,
                    matchState: summary?.status.rawValue
                )
            )
        }
        .alert("Calendar Access", isPresented: $showingCalendarAlert) {
            Button("OK", role: .cancel) {}
        } message: {
            Text(calendarAlertMessage)
        }
    }

    @ViewBuilder
    private var content: some View {
        switch viewModel.state {
        case .idle, .loading:
            VStack(spacing: 16) {
                if let summary {
                    MatchHeroView(
                        status: summary.status,
                        startsAt: summary.startsAt,
                        teams: summary.teams,
                        event: summary.event,
                        games: [],
                        format: nil
                    )
                }
                ProgressView("Loading match details…")
                    .controlSize(.large)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        case .failed(let message, let retryable):
            ContentUnavailableView {
                Label("Match unavailable", systemImage: "wifi.exclamationmark")
            } description: {
                Text(message)
            } actions: {
                if retryable {
                    Button("Try Again") {
                        Analytics.track(.retryTapped(surface: "match_detail"))
                        reloadToken += 1
                    }
                        .buttonStyle(.borderedProminent)
                }
            }
        case .loaded(let detail, let isStale):
            loadedContent(detail: detail, isStale: isStale)
        }
    }

    private func loadedContent(detail: V3MatchDetail, isStale: Bool) -> some View {
        ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(spacing: 0, pinnedViews: [.sectionHeaders]) {
                    MatchHeroView(
                        status: detail.status,
                        startsAt: detail.startsAt,
                        teams: detail.teams,
                        event: detail.event,
                        games: detail.games,
                        format: detail.format
                    )
                    .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { heroHeight = $0 }

                    // Where a section starts: scrolling here puts the section chips at the top
                    // of the screen with the section's first card right under them.
                    Color.clear
                        .frame(height: 0)
                        .id(Self.sectionTopAnchor)

                    SwiftUI.Section {
                        VStack(spacing: 16) {
                            if isStale {
                                Label(
                                    "Showing a cached copy. Pull to retry when you’re online.",
                                    systemImage: "icloud.slash"
                                )
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(12)
                                .background(.thinMaterial, in: .rect(cornerRadius: 16, style: .continuous))
                                .accessibilityLabel("Offline. Showing cached match details.")
                            }

                            switch selectedSection {
                            case .overview:
                                overview(detail)
                            case .maps:
                                maps(detail)
                            case .stats:
                                stats(detail)
                            case .rounds:
                                rounds(detail)
                            case .economy:
                                economy(detail)
                            case .history:
                                history(detail)
                            }
                        }
                        .id(selectedSection)
                        .padding(.horizontal, 16)
                        .padding(.top, 4)
                        .padding(.bottom, 24)
                    } header: {
                        sectionPicker(for: detail)
                    }
                }
            }
            .refreshable { await viewModel.load(forceRefresh: true) }
            .onScrollGeometryChange(for: Bool.self) { geometry in
                // True once the hero has scrolled away and the chips are pinned.
                geometry.contentOffset.y + geometry.contentInsets.top > heroHeight + 1
            } action: { _, isPinned in
                isSectionPickerPinned = isPinned
            }
            .onChange(of: selectedSection) {
                // A new section opens at its top instead of wherever the last one was
                // scrolled to. Left alone while the hero is still on screen.
                guard isSectionPickerPinned else { return }
                proxy.scrollTo(Self.sectionTopAnchor, anchor: .top)
            }
            .onChange(of: availableSections(for: detail)) { _, sections in
                if !sections.contains(selectedSection) {
                    selectedSection = .overview
                }
            }
        }
    }

    private static let sectionTopAnchor = "match-detail-section-top"

    private func availableSections(for detail: V3MatchDetail) -> [Section] {
        Section.allCases.filter { section in
            switch section {
            case .overview:
                true
            case .maps:
                !detail.games.isEmpty
            case .stats:
                detail.games.contains { !$0.players.team1.isEmpty || !$0.players.team2.isEmpty }
                    || !detail.performance.isEmpty
            case .rounds:
                detail.games.contains { !$0.rounds.isEmpty }
            case .economy:
                !detail.economy.isEmpty || detail.games.contains { !$0.economy.isEmpty }
            case .history:
                !detail.headToHead.isEmpty
            }
        }
    }

    private func sectionPicker(for detail: V3MatchDetail) -> some View {
        ScrollView(.horizontal, showsIndicators: false) {
            sectionButtons(for: detail)
        }
        .contentMargins(.horizontal, 16, for: .scrollContent)
        .padding(.top, 12)
        .padding(.bottom, 8)
        // Opaque so content scrolling under the pinned chips doesn't show through.
        .background(Color(uiColor: .systemGroupedBackground))
        .accessibilityElement(children: .contain)
        .accessibilityLabel("Match detail section")
    }

    private func sectionButtons(for detail: V3MatchDetail) -> some View {
        HStack(spacing: 8) {
            ForEach(availableSections(for: detail)) { section in
                let isSelected = selectedSection == section
                Button {
                    guard !isSelected else { return }
                    if reduceMotion {
                        selectedSection = section
                    } else {
                        withAnimation(.snappy(duration: 0.3)) { selectedSection = section }
                    }
                } label: {
                    Text(section.rawValue)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(isSelected ? Color(uiColor: .systemBackground) : .primary)
                        .padding(.horizontal, 16)
                        .frame(minHeight: 36)
                        .background {
                            if isSelected {
                                Capsule()
                                    .fill(.primary)
                                    .matchedGeometryEffect(id: "selectedSection", in: sectionNamespace)
                            } else {
                                Capsule()
                                    .fill(Color(uiColor: .secondarySystemGroupedBackground))
                            }
                        }
                        .frame(minHeight: 44)
                        .contentShape(.rect)
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(isSelected ? .isSelected : [])
            }
        }
        .sensoryFeedback(.selection, trigger: selectedSection)
    }

    @ViewBuilder
    private func overview(_ detail: V3MatchDetail) -> some View {
        MatchDetailCard(title: "Overview", symbol: "info.circle") {
            MatchMetadataGrid(detail: detail)

            // Only worth adding before the match starts.
            if let startsAt = detail.startsAt,
               detail.status != .live, detail.status != .completed,
               startsAt > .now {
                Button {
                    addToCalendar(detail: detail, startsAt: startsAt)
                } label: {
                    Label("Add to Calendar", systemImage: "calendar.badge.plus")
                        .frame(maxWidth: .infinity, minHeight: 44)
                }
                .buttonStyle(.borderedProminent)
                .buttonBorderShape(.capsule)
                .tint(.orange)
                .accessibilityHint("Adds this match using its exact scheduled time")
            }
        }

        if !detail.streams.isEmpty || !detail.vods.isEmpty {
            MatchDetailCard(title: "Watch", symbol: "play.rectangle") {
                ForEach(StreamProvider.allCases) { provider in
                    let streams = detail.streams.filter { provider.contains($0.platform) }
                    if !streams.isEmpty {
                        streamDisclosure(provider: provider, streams: streams)
                    }
                }

                if !detail.vods.isEmpty {
                    vodDisclosure(detail.vods)
                }
            }
        }

        if let vetos = detail.mapVetos, !vetos.isEmpty {
            MatchDetailCard(title: "Map picks and vetoes", symbol: "checklist") {
                if let steps = MapVetoStep.parse(vetos) {
                    MapVetoView(steps: steps, teams: detail.teams, teamTags: teamTags(in: detail))
                } else {
                    Text(vetos)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .textSelection(.enabled)
                }
            }
        }

        if !detail.notes.isEmpty {
            MatchDetailCard(title: "Notes", symbol: "note.text") {
                ForEach(Array(detail.notes.enumerated()), id: \.offset) { _, note in
                    Text(note)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
            }
        }
    }

    @ViewBuilder
    private func maps(_ detail: V3MatchDetail) -> some View {
        let currentGameID = liveGameID(in: detail)
        let upNextGameID = upNextGameID(in: detail, currentGameID: currentGameID)
        ForEach(detail.games) { game in
            let isLive = game.id == currentGameID
            let isUnplayed = !isLive && isUnplayedGame(game)
            let isUpNext = isUnplayed && game.id == upNextGameID
            MapGameCard(
                game: game,
                subtitle: mapSubtitle(game, in: detail, isUnplayed: isUnplayed),
                isLive: isLive
            ) {
                if isUnplayed {
                    Label(
                        unplayedLabel(isUpNext: isUpNext, matchStatus: detail.status),
                        systemImage: isUpNext ? "play.circle" : "hourglass"
                    )
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity, minHeight: 44)
                } else {
                    MapScoreView(game: game, teams: detail.teams)
                }

                if game.sideScores.team1.attack != nil || game.sideScores.team2.attack != nil {
                    SideScoreGrid(sideScores: game.sideScores, teams: detail.teams)
                }

                if game.status == .completed || game.status == .inProgress || isLive {
                    roundReplayLink(game, detail: detail, isLive: isLive)
                }
            }
            .accessibilityElement(children: .contain)
            .accessibilityLabel(
                mapAccessibilityLabel(
                    game,
                    teams: detail.teams,
                    isLive: isLive,
                    unplayedLabel: isUnplayed ? unplayedLabel(isUpNext: isUpNext, matchStatus: detail.status) : nil
                )
            )
        }
    }

    /// While the series is live but no map shows rounds or a score yet (a 0–0 opening,
    /// or the break between maps), the first unfinished map is the one being set up or
    /// just started. The data can't tell warm-up from play, so it says "Up next"
    /// instead of claiming LIVE or "Not played yet".
    private func upNextGameID(in detail: V3MatchDetail, currentGameID: Int?) -> Int? {
        guard detail.status == .live, currentGameID == nil else { return nil }
        return detail.games.first { $0.status != .completed }?.id
    }

    private func unplayedLabel(isUpNext: Bool, matchStatus: V3MatchStatus) -> String {
        if isUpNext { return "Up next" }
        return matchStatus == .completed ? "Not played" : "Not played yet"
    }

    /// The map being played right now: the one the API marks in progress, or, while
    /// the match is live, the first unfinished map that already has rounds or a score.
    private func liveGameID(in detail: V3MatchDetail) -> Int? {
        guard detail.status == .live else { return nil }
        if let game = detail.games.first(where: { $0.status == .inProgress }) {
            return game.id
        }
        return detail.games.first { game in
            game.status != .completed && (!game.rounds.isEmpty || (game.score.team1 ?? 0) + (game.score.team2 ?? 0) > 0)
        }?.id
    }

    private func isUnplayedGame(_ game: V3Game) -> Bool {
        game.status != .completed && game.status != .inProgress
            && game.rounds.isEmpty
            && (game.score.team1 ?? 0) == 0 && (game.score.team2 ?? 0) == 0
    }

    private func mapSubtitle(_ game: V3Game, in detail: V3MatchDetail, isUnplayed: Bool) -> String? {
        if let team = game.pick?.team {
            return "Picked by \(team.name)"
        }
        if isDecider(game, in: detail) {
            return "Decider"
        }
        return isUnplayed ? nil : game.status.displayName
    }

    /// The map left over after the veto. Only said with evidence: the veto names it
    /// ("Lotus remains"), or, without a veto, it's the last map of a best-of series
    /// (map 3 of a Bo3). A partial map list ending early is not enough.
    private func isDecider(_ game: V3Game, in detail: V3MatchDetail) -> Bool {
        if let vetos = detail.mapVetos,
           let remaining = MapVetoStep.parse(vetos)?.last(where: { $0.action == .remains })?.map {
            guard let mapName = game.mapName else { return false }
            return mapName.compare(remaining, options: [.caseInsensitive, .diacriticInsensitive]) == .orderedSame
        }
        // Only odd series have a decider: a Bo2 is two picks and can end 1–1.
        guard let bestOf = Self.bestOf(detail.format), bestOf > 1, !bestOf.isMultiple(of: 2) else { return false }
        return game.number == bestOf
    }

    /// 3 for "Bo3" or "Best of 3"; nil when the format doesn't say.
    static func bestOf(_ format: String?) -> Int? {
        guard let format = format?.lowercased(),
              format.hasPrefix("bo") || format.hasPrefix("best of") else { return nil }
        return Int(format.filter(\.isNumber))
    }

    /// Short team names the veto line uses ("JL", "MIR"), in team order. The API rarely
    /// sends team tags, so the players' tags fill in.
    private func teamTags(in detail: V3MatchDetail) -> [String?] {
        func tag(_ index: Int) -> String? {
            let team = detail.teams.dropFirst(index).first
            if let tag = team?.tag, !tag.isEmpty { return tag }
            for game in detail.games {
                let players = index == 0 ? game.players.team1 : game.players.team2
                if let tag = players.lazy.compactMap(\.teamTag).first(where: { !$0.isEmpty }) {
                    return tag
                }
            }
            return nil
        }
        return [tag(0), tag(1)]
    }

    /// `isLive` covers a map the detail inferred is being played although the API
    /// didn't mark it in progress; otherwise its partial replay would be saved as final.
    private func roundReplayLink(_ game: V3Game, detail: V3MatchDetail, isLive: Bool) -> some View {
        NavigationLink {
            MatchReplayView(
                matchID: detail.id,
                gameID: game.id,
                mapName: game.mapName,
                teams: detail.teams,
                isMapInProgress: game.status == .inProgress || isLive
            )
        } label: {
            HStack {
                Image(systemName: "play.circle")
                    .frame(width: 28)
                Text("Round replay")
                    .font(.body.weight(.semibold))
                Spacer()
                Image(systemName: "chevron.right")
                    .font(.caption.bold())
                    .foregroundStyle(.tertiary)
            }
            .frame(minHeight: 44)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityHint("Shows kills, spike plays and buys for each round of this map")
    }

    @ViewBuilder
    private func stats(_ detail: V3MatchDetail) -> some View {
        ForEach(detail.games.filter { !$0.players.team1.isEmpty || !$0.players.team2.isEmpty }) { game in
            MatchDetailCard(
                title: game.mapName ?? "Map \(game.number)",
                symbol: "chart.bar.xaxis"
            ) {
                playerTeamStats(game.players.team1, team: detail.teams.first)
                playerTeamStats(game.players.team2, team: detail.teams.dropFirst().first)
            }
        }

        if !detail.performance.advancedStats.isEmpty {
            MatchDetailCard(title: "Performance", symbol: "bolt.fill") {
                ForEach(detail.performance.advancedStats, id: \.player.identityKey) { player in
                    AdvancedPerformanceRow(player: player)
                }
            }
        }

        if !detail.performance.killMatrix.isEmpty {
            MatchDetailCard(title: "Head-to-head performance", symbol: "person.2.fill") {
                ForEach(detail.performance.killMatrix, id: \.player.identityKey) { row in
                    DisclosureGroup(row.player.name) {
                        ForEach(row.matchups, id: \.opponent.identityKey) { matchup in
                            HStack {
                                Text(matchup.opponent.name)
                                Spacer()
                                Text(matchupLine(matchup))
                                    .font(.subheadline.monospacedDigit())
                                    .foregroundStyle(.secondary)
                            }
                            .padding(.vertical, 4)
                        }
                    }
                }
            }
        }
    }

    private func playerTeamStats(_ players: [V3MapPlayerStats], team: V3TeamRef?) -> some View {
        Group {
            if !players.isEmpty {
                Text(team?.name ?? players.first?.teamTag ?? "Team")
                    .font(.headline)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.top, 4)
                ForEach(players, id: \.player.identityKey) { player in
                    PlayerStatsRow(player: player)
                }
            }
        }
    }

    @ViewBuilder
    private func rounds(_ detail: V3MatchDetail) -> some View {
        ForEach(detail.games.filter { !$0.rounds.isEmpty }) { game in
            MatchDetailCard(
                title: game.mapName ?? "Map \(game.number)",
                symbol: "circle.grid.3x3.fill"
            ) {
                RoundTimelineView(rounds: game.rounds, teams: detail.teams)
            }
        }
    }

    @ViewBuilder
    private func economy(_ detail: V3MatchDetail) -> some View {
        if !detail.economy.isEmpty {
            MatchDetailCard(title: "Match economy", symbol: "creditcard.fill") {
                ForEach(Array(detail.economy.enumerated()), id: \.offset) { _, row in
                    EconomyRowView(row: row, teams: detail.teams)
                }
            }
        }

        ForEach(detail.games.filter { !$0.economy.isEmpty }) { game in
            MatchDetailCard(
                title: "\(game.mapName ?? "Map \(game.number)") economy",
                symbol: "banknote"
            ) {
                ForEach(Array(game.economy.enumerated()), id: \.offset) { _, row in
                    EconomyRowView(row: row, teams: detail.teams)
                }
            }
        }
    }

    private func history(_ detail: V3MatchDetail) -> some View {
        MatchDetailCard(title: "Previous meetings", symbol: "clock.arrow.circlepath") {
            ForEach(detail.headToHead) { match in
                NavigationLink {
                    MatchDetailView(matchID: match.id, fallbackURL: match.url, source: "match_history")
                } label: {
                    HistoryRow(match: match)
                }
                .buttonStyle(.plain)
            }
        }
    }

    private func externalRow(
        name: String,
        detail: String,
        url: String,
        symbol: String,
        source: String
    ) -> some View {
        Group {
            if let destination = VLRAPI.pageURL(from: url) {
                Link(destination: destination) {
                    HStack {
                        Image(systemName: symbol)
                            .frame(width: 28)
                        VStack(alignment: .leading) {
                            Text(name)
                                .font(.body.weight(.semibold))
                            if !detail.isEmpty {
                                Text(detail)
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                        }
                        Spacer()
                        Image(systemName: "arrow.up.right")
                            .foregroundStyle(.secondary)
                    }
                    .frame(minHeight: 44)
                    .contentShape(.rect)
                }
                .buttonStyle(.plain)
                .simultaneousGesture(TapGesture().onEnded {
                    Analytics.track(
                        .externalLinkOpened(
                            destination: "media",
                            type: .match,
                            id: String(viewModel.matchID),
                            source: source
                        )
                    )
                })
                .accessibilityHint("Opens externally")
            }
        }
    }

    private func streamDisclosure(
        provider: StreamProvider,
        streams: [V3Stream]
    ) -> some View {
        DisclosureGroup {
            VStack(spacing: 0) {
                ForEach(Array(streams.enumerated()), id: \.offset) { index, stream in
                    externalRow(
                        name: stream.name,
                        detail: stream.countryCode?.uppercased() ?? "",
                        url: stream.url,
                        symbol: "dot.radiowaves.left.and.right",
                        source: "stream"
                    )

                    if index < streams.count - 1 {
                        Divider()
                            .padding(.leading, 40)
                    }
                }
            }
            .padding(.top, 6)
        } label: {
            HStack(spacing: 12) {
                streamProviderIcon(provider)

                Text(provider.title)
                    .font(.body.weight(.semibold))

                Spacer()

                Text(streams.count, format: .number)
                    .font(.caption.weight(.bold))
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 4)
                    .background(.insetFill, in: Capsule())
                    .accessibilityLabel("\(streams.count) streams")
            }
            .frame(minHeight: 44)
        }
        .accessibilityHint("Expands to show \(provider.title) live streams")
    }

    @ViewBuilder
    private func streamProviderIcon(_ provider: StreamProvider) -> some View {
        if let assetName = provider.assetName {
            Image(assetName)
                .resizable()
                .scaledToFit()
                .frame(width: 28, height: 28)
                .accessibilityHidden(true)
        } else {
            Image(systemName: "tv")
                .frame(width: 28, height: 28)
                .foregroundStyle(.secondary)
                .accessibilityHidden(true)
        }
    }

    private func vodDisclosure(_ vods: [V3Vod]) -> some View {
        DisclosureGroup {
            VStack(spacing: 0) {
                ForEach(Array(vods.enumerated()), id: \.offset) { index, vod in
                    externalRow(
                        name: vod.name,
                        detail: [vod.platform, vod.mapNumber.map { "Map \($0)" }]
                            .compactMap { $0 }
                            .joined(separator: " · "),
                        url: vod.url,
                        symbol: "play.square.stack",
                        source: "vod"
                    )

                    if index < vods.count - 1 {
                        Divider()
                            .padding(.leading, 40)
                    }
                }
            }
            .padding(.top, 6)
        } label: {
            HStack(spacing: 12) {
                Image(systemName: "play.square.stack")
                    .frame(width: 28, height: 28)
                    .foregroundStyle(.secondary)
                    .accessibilityHidden(true)

                Text("VODs")
                    .font(.body.weight(.semibold))

                Spacer()

                Text(vods.count, format: .number)
                    .font(.caption.weight(.bold))
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 4)
                    .background(.insetFill, in: Capsule())
                    .accessibilityLabel("\(vods.count) videos")
            }
            .frame(minHeight: 44)
        }
        .accessibilityHint("Expands to show match videos")
    }

    private var currentVLRURL: String? {
        if case .loaded(let detail, _) = viewModel.state {
            return detail.url
        }
        return summary?.url ?? fallbackURL
    }

    private func mapAccessibilityLabel(
        _ game: V3Game,
        teams: [V3TeamRef],
        isLive: Bool,
        unplayedLabel: String?
    ) -> String {
        let name = game.mapName ?? "Map \(game.number)"
        // Same words the card shows: "Up next", "Not played yet" or "Not played".
        if let unplayedLabel {
            return "\(name), \(unplayedLabel)"
        }
        let first = teams.first?.name ?? "Team one"
        let second = teams.dropFirst().first?.name ?? "Team two"
        let score = "\(first) \(game.score.team1.map(String.init) ?? "score unavailable"), \(second) \(game.score.team2.map(String.init) ?? "score unavailable")"
        return "\(name), \(isLive ? "Live" : game.status.displayName), \(score)"
    }

    private func matchupLine(_ matchup: V3Matchup) -> String {
        let kills = matchup.kills.map(String.init) ?? "–"
        let deaths = matchup.deaths.map(String.init) ?? "–"
        let differential = matchup.differential.map { $0 >= 0 ? "+\($0)" : String($0) } ?? "–"
        return "\(kills)–\(deaths) (\(differential))"
    }

    private func addToCalendar(detail: V3MatchDetail, startsAt: Date) {
        Task { await saveToCalendar(detail: detail, startsAt: startsAt) }
    }

    private func saveToCalendar(detail: V3MatchDetail, startsAt: Date) async {
        switch EKEventStore.authorizationStatus(for: .event) {
        case .fullAccess, .writeOnly:
            break
        case .notDetermined:
            do {
                // Asks on a throwaway store; access is per app, so the store below can save.
                guard try await EKEventStore().requestWriteOnlyAccessToEvents() else {
                    showCalendarAlert("Calendar access was denied.")
                    return
                }
            } catch {
                showCalendarAlert(error.localizedDescription)
                return
            }
        case .restricted, .denied:
            showCalendarAlert("Calendar access is restricted or denied. Please check Settings.")
            return
        @unknown default:
            showCalendarAlert("Calendar access is unavailable.")
            return
        }

        let eventStore = EKEventStore()
        let event = EKEvent(eventStore: eventStore)
        let teamNames = detail.teams.map(\.name)
        event.title = teamNames.count == 2
            ? "\(teamNames[0]) vs \(teamNames[1])"
            : detail.event.name
        event.startDate = startsAt
        event.endDate = startsAt.addingTimeInterval(2 * 60 * 60)
        event.calendar = eventStore.defaultCalendarForNewEvents
        event.url = VLRAPI.pageURL(from: detail.url)

        do {
            try eventStore.save(event, span: .thisEvent)
            showCalendarAlert("Event added to calendar successfully!")
        } catch {
            showCalendarAlert("Failed to save event: \(error.localizedDescription)")
        }
    }

    private func showCalendarAlert(_ message: String) {
        calendarAlertMessage = message
        showingCalendarAlert = true
    }
}

private struct MatchDetailCard<Content: View>: View {
    let title: String
    let symbol: String
    @ViewBuilder let content: Content

    init(title: String, symbol: String, @ViewBuilder content: () -> Content) {
        self.title = title
        self.symbol = symbol
        self.content = content()
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            Label {
                Text(title)
            } icon: {
                Image(systemName: symbol)
                    .foregroundStyle(.secondary)
                    .accessibilityHidden(true)
            }
            .font(.headline)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(title)
            .accessibilityAddTraits(.isHeader)
            content
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(18)
        .background(
            Color(uiColor: .secondarySystemGroupedBackground),
            in: .rect(cornerRadius: MatchCardMetrics.cornerRadius, style: .continuous)
        )
    }
}

private struct MatchHeroView: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    let status: V3MatchStatus
    let startsAt: Date?
    let teams: [V3TeamRef]
    let event: V3EventRef
    let games: [V3Game]
    let format: String?

    private static let leadingFallback = Color(red: 0.32, green: 0.16, blue: 0.42)
    private static let trailingFallback = Color(red: 0.55, green: 0.24, blue: 0.08)

    @State private var leadingColor: Color
    @State private var trailingColor: Color
    @ScaledMetric(relativeTo: .largeTitle) private var scoreSize: CGFloat = 46

    init(
        status: V3MatchStatus,
        startsAt: Date?,
        teams: [V3TeamRef],
        event: V3EventRef,
        games: [V3Game],
        format: String?
    ) {
        self.status = status
        self.startsAt = startsAt
        self.teams = teams
        self.event = event
        self.games = games
        self.format = format
        // The loading and loaded states each build a hero; starting from already-sampled
        // colours keeps the second one from flashing the fallback.
        _leadingColor = State(initialValue: HeroColorSampler.color(
            LogoColorSampler.cachedColors(for: teams.first?.image.preferred(for: .dark)),
            fallback: Self.leadingFallback
        ))
        _trailingColor = State(initialValue: HeroColorSampler.color(
            LogoColorSampler.cachedColors(for: teams.dropFirst().first?.image.preferred(for: .dark)),
            fallback: Self.trailingFallback
        ))
    }

    private var firstTeamLogo: String? {
        teams.first?.image.preferred(for: .dark)
    }

    private var secondTeamLogo: String? {
        teams.dropFirst().first?.image.preferred(for: .dark)
    }

    var body: some View {
        VStack(spacing: 22) {
            header

            ViewThatFits(in: .horizontal) {
                HStack(alignment: .center, spacing: 10) {
                    team(teams.first, position: 0)
                    scoreSummary
                    team(teams.dropFirst().first, position: 1)
                }

                VStack(spacing: 18) {
                    scoreSummary
                    HStack(alignment: .top, spacing: 16) {
                        team(teams.first, position: 0)
                        team(teams.dropFirst().first, position: 1)
                    }
                }

                VStack(spacing: 18) {
                    scoreSummary
                    team(teams.first, position: 0)
                    team(teams.dropFirst().first, position: 1)
                }
            }
        }
        .frame(maxWidth: .infinity)
        .padding(.horizontal, 18)
        .padding(.top, 18)
        .padding(.bottom, 24)
        .background { surface }
        .clipShape(.rect(cornerRadius: Self.cornerRadius, style: .continuous))
        .overlay {
            RoundedRectangle(cornerRadius: Self.cornerRadius, style: .continuous)
                .strokeBorder(.white.opacity(0.1), lineWidth: 1)
        }
        // Always dark, like the live card, so the team colours read the same in both appearances.
        .environment(\.colorScheme, .dark)
        .padding(.horizontal, 16)
        .padding(.top, 8)
        .accessibilityElement(children: .contain)
        .accessibilityLabel("Match summary")
        .task(id: "\(firstTeamLogo ?? "")|\(secondTeamLogo ?? "")") {
            async let first = LogoColorSampler.colors(for: firstTeamLogo)
            async let second = LogoColorSampler.colors(for: secondTeamLogo)
            let sampled = await (first, second)
            guard !Task.isCancelled else { return }
            let colors = (
                HeroColorSampler.color(sampled.0, fallback: Self.leadingFallback),
                HeroColorSampler.color(sampled.1, fallback: Self.trailingFallback)
            )
            guard colors.0 != leadingColor || colors.1 != trailingColor else { return }

            if reduceMotion {
                leadingColor = colors.0
                trailingColor = colors.1
            } else {
                withAnimation(.easeInOut(duration: 0.45)) {
                    leadingColor = colors.0
                    trailingColor = colors.1
                }
            }
        }
    }

    private static let cornerRadius: CGFloat = 28

    private var surface: some View {
        ZStack {
            Color(red: 0.055, green: 0.055, blue: 0.065)

            FluidGradient(
                blobs: [leadingColor, trailingColor],
                highlights: [leadingColor, trailingColor, trailingColor, leadingColor],
                speed: reduceMotion ? 0 : 0.22,
                blur: 0.82
            )
            .opacity(0.68)

            LinearGradient(
                colors: [.black.opacity(0), .black.opacity(0.38)],
                startPoint: .top,
                endPoint: .bottom
            )
        }
    }

    private var header: some View {
        HStack(spacing: 10) {
            AsyncImage(url: VLRAPI.imageURL(from: event.image.preferred(for: .dark))) { image in
                image.resizable().scaledToFit()
            } placeholder: {
                Image(systemName: "trophy.fill")
                    .font(.footnote)
                    .foregroundStyle(.tertiary)
            }
            .frame(width: 28, height: 28)
            .accessibilityHidden(true)

            VStack(alignment: .leading, spacing: 1) {
                Text(event.name)
                    .font(.subheadline.weight(.semibold))
                    .lineLimit(2)
                if !eventDetail.isEmpty {
                    Text(eventDetail)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(2)
                }
            }

            Spacer(minLength: 8)
            statusBadge
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    @ViewBuilder
    private var statusBadge: some View {
        if status == .live {
            LiveBadge()
                .accessibilityElement(children: .ignore)
                .accessibilityLabel("Live")
        } else {
            Text(status == .completed ? "Final" : status.displayName)
                .font(.caption.weight(.semibold))
                .textCase(.uppercase)
                .kerning(0.6)
                .foregroundStyle(.secondary)
                .padding(.horizontal, 9)
                .padding(.vertical, 5)
                .background(.white.opacity(0.1), in: Capsule())
        }
    }

    @ViewBuilder
    private func team(_ team: V3TeamRef?, position: Int) -> some View {
        if let team, let teamID = team.id {
            NavigationLink {
                TeamProfileView(
                    teamID: teamID,
                    name: team.name,
                    logo: team.image.preferred(for: .dark),
                    source: "match_detail"
                )
            } label: {
                teamContent(team, position: position)
            }
            .buttonStyle(MatchCardButtonStyle())
            .accessibilityHint("Opens team profile")
        } else {
            teamContent(team, position: position)
        }
    }

    private func teamContent(_ team: V3TeamRef?, position: Int) -> some View {
        VStack(spacing: 10) {
            AsyncImage(url: VLRAPI.imageURL(from: team?.image.preferred(for: .dark))) { image in
                image
                    .resizable()
                    .scaledToFit()
            } placeholder: {
                Image(systemName: "shield.lefthalf.filled")
                    .resizable()
                    .scaledToFit()
                    .foregroundStyle(.tertiary)
                    .padding(12)
            }
            .frame(width: 64, height: 64)
            .accessibilityHidden(true)

            VStack(spacing: 3) {
                Text(team?.name ?? "TBD")
                    .font(.headline)
                    .multilineTextAlignment(.center)
                    .lineLimit(2)
                    .minimumScaleFactor(0.8)

                if let teamLabel = teamLabel(team) {
                    Text(teamLabel)
                        .font(.caption.weight(.medium))
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }
        }
        .frame(maxWidth: .infinity)
        .opacity(loserPosition == position ? 0.5 : 1)
        .contentShape(.rect)
    }

    private var scoreSummary: some View {
        VStack(spacing: 6) {
            if teams.first?.score == nil && teams.dropFirst().first?.score == nil {
                Text("VS")
                    .font(.system(.title2, design: .rounded, weight: .bold))
                    .foregroundStyle(.secondary)
            } else {
                HStack(spacing: 10) {
                    scoreText(teams.first?.score, position: 0)
                    Text("–")
                        .foregroundStyle(.tertiary)
                    scoreText(teams.dropFirst().first?.score, position: 1)
                }
                .font(.system(size: scoreSize, weight: .bold, design: .rounded))
                .monospacedDigit()
                .contentTransition(.numericText())
            }

            Text(matchContext)
                .font(.caption.weight(.medium))
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
                .lineLimit(2)
        }
        .fixedSize()
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(heroAccessibilityLabel)
    }

    private func scoreText(_ value: Int?, position: Int) -> some View {
        Text(value.map(String.init) ?? "–")
            .foregroundStyle(loserPosition == position ? .secondary : .primary)
    }

    /// The non-winning slot of a completed match, faded back rather than badging the winner.
    private var loserPosition: Int? {
        guard status == .completed else { return nil }
        switch (teams.first?.isWinner == true, teams.dropFirst().first?.isWinner == true) {
        case (true, false): return 1
        case (false, true): return 0
        default: return nil
        }
    }

    private func teamLabel(_ team: V3TeamRef?) -> String? {
        guard let team else { return nil }
        let values = [team.tag, team.region]
            .compactMap { $0?.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
        return values.isEmpty ? nil : values.joined(separator: " · ")
    }

    private var matchContext: String {
        if status == .scheduled, let startsAt {
            return startsAt.formatted(
                .dateTime.weekday(.abbreviated).day().month(.abbreviated).hour().minute()
            )
        }

        let activeGame = games.first(where: { $0.status == .inProgress })
            ?? games.last(where: { $0.status == .completed })

        if let activeGame {
            return ["Map \(activeGame.number)", activeGame.mapName]
                .compactMap { $0 }
                .joined(separator: " · ")
        }

        if let format, !format.isEmpty {
            return format
        }

        return status.displayName
    }

    private var eventDetail: String {
        [event.stage, event.series]
            .compactMap { $0?.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
            .joined(separator: " · ")
    }

    private var heroAccessibilityLabel: String {
        let first = teams.first
        let second = teams.dropFirst().first
        let matchup = "\(first?.name ?? "Team one") versus \(second?.name ?? "Team two")"
        let score = if let firstScore = first?.score, let secondScore = second?.score {
            ", score \(firstScore) to \(secondScore)"
        } else {
            ""
        }
        let date = startsAt.map { ", starts \($0.formatted(date: .abbreviated, time: .shortened))" } ?? ""
        let winner = teams.first(where: \.isWinner).map { ", winner \($0.name)" } ?? ""
        return "\(status.displayName), \(matchup)\(score)\(winner)\(date), \(event.name)"
    }
}

private enum HeroColorSampler {
    /// The first reasonably saturated logo colour, clamped so white hero text stays readable.
    static func color(_ colors: LogoColors?, fallback: Color) -> Color {
        let candidates = [colors?.background, colors?.primary, colors?.secondary, colors?.detail]
            .compactMap { $0 }

        for candidate in candidates {
            var hue: CGFloat = 0
            var saturation: CGFloat = 0
            var brightness: CGFloat = 0
            var alpha: CGFloat = 0
            guard candidate.getHue(
                &hue,
                saturation: &saturation,
                brightness: &brightness,
                alpha: &alpha
            ), saturation >= 0.12 else {
                continue
            }

            return Color(
                uiColor: UIColor(
                    hue: hue,
                    saturation: min(max(saturation, 0.38), 0.72),
                    brightness: min(max(brightness, 0.34), 0.62),
                    alpha: 1
                )
            )
        }

        return fallback
    }
}

private struct MatchMetadataGrid: View {
    let detail: V3MatchDetail

    var body: some View {
        Grid(alignment: .leading, horizontalSpacing: 16, verticalSpacing: 10) {
            metadata("Event", detail.event.name)
            if let stage = detail.event.stage { metadata("Stage", stage) }
            if let series = detail.event.series { metadata("Series", series) }
            if let format = detail.format { metadata("Format", format) }
            if let patch = detail.patch { metadata("Patch", patch) }
            metadata("Status", detail.status.displayName)
            if let startsAt = detail.startsAt {
                metadata("Starts", startsAt.formatted(date: .abbreviated, time: .shortened))
            }
        }
    }

    private func metadata(_ label: String, _ value: String) -> some View {
        // Modifiers on a GridRow land on every cell, so the label cell is hidden and the
        // value cell speaks for the row: VoiceOver reads each row once.
        GridRow {
            Text(label)
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .accessibilityHidden(true)
            Text(value)
                .font(.subheadline.weight(.semibold))
                .multilineTextAlignment(.leading)
                .accessibilityLabel("\(label), \(value)")
        }
    }
}

private struct MapScoreView: View {
    let game: V3Game
    let teams: [V3TeamRef]

    var body: some View {
        HStack(spacing: 12) {
            Text(teams.first?.name ?? "Team 1")
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(winner == 2 ? .secondary : .primary)
                .lineLimit(2)
                .frame(maxWidth: .infinity, alignment: .leading)

            HStack(spacing: 8) {
                Text(game.score.team1.map(String.init) ?? "–")
                    .foregroundStyle(winner == 2 ? .secondary : .primary)
                Text("–")
                    .foregroundStyle(.tertiary)
                Text(game.score.team2.map(String.init) ?? "–")
                    .foregroundStyle(winner == 1 ? .secondary : .primary)
            }
            .font(.system(.title, design: .rounded, weight: .bold))
            .monospacedDigit()
            .fixedSize()

            Text(teams.dropFirst().first?.name ?? "Team 2")
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(winner == 1 ? .secondary : .primary)
                .lineLimit(2)
                .multilineTextAlignment(.trailing)
                .frame(maxWidth: .infinity, alignment: .trailing)
        }
        .padding(.vertical, 4)
    }

    /// 1 or 2 once a finished map has a higher score on one side.
    private var winner: Int? {
        guard game.status == .completed,
              let first = game.score.team1, let second = game.score.team2,
              first != second else { return nil }
        return first > second ? 1 : 2
    }
}

private struct SideScoreGrid: View {
    let sideScores: V3MapSideScores
    let teams: [V3TeamRef]

    var body: some View {
        Grid(horizontalSpacing: 14, verticalSpacing: 7) {
            GridRow {
                Text("")
                    .gridColumnAlignment(.leading)
                Text("ATK")
                Text("DEF")
                Text("OT")
            }
            .font(.caption.weight(.bold))
            .foregroundStyle(.secondary)
            sideRow(teams.first?.name ?? "Team 1", sideScores.team1)
            sideRow(teams.dropFirst().first?.name ?? "Team 2", sideScores.team2)
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel("Attack, defense, and overtime score splits")
    }

    private func sideRow(_ name: String, _ score: V3TeamSideScore) -> some View {
        GridRow {
            Text(name)
                .font(.caption.weight(.semibold))
                .lineLimit(2)
            scoreCell(score.attack)
            scoreCell(score.defense)
            scoreCell(score.overtime)
        }
    }

    private func scoreCell(_ value: Int?) -> some View {
        Text(value.map(String.init) ?? "–")
            .font(.subheadline.monospacedDigit())
    }
}

private struct PlayerStatsRow: View {
    let player: V3MapPlayerStats

    var body: some View {
        Group {
            if let playerID = player.player.id {
                NavigationLink {
                    PlayerProfileView(
                        playerID: playerID,
                        name: player.player.name,
                        source: "match_detail"
                    )
                } label: {
                    rowContent
                }
                .buttonStyle(.plain)
                .accessibilityHint("Opens player profile")
            } else {
                rowContent
            }
        }
    }

    private var rowContent: some View {
        VStack(alignment: .leading, spacing: 9) {
            HStack {
                Image(systemName: "person.crop.circle.fill")
                    .foregroundStyle(.secondary)
                VStack(alignment: .leading, spacing: 1) {
                    Text(player.player.name)
                        .font(.body.weight(.bold))
                    if let agent = player.agent {
                        Text(agent)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
                Spacer()
                if let flag = countryFlag(player.countryCode) {
                    Text(flag)
                        .font(.title3)
                } else if let country = player.countryCode {
                    Text(country.uppercased())
                        .font(.caption2.weight(.bold))
                        .foregroundStyle(.secondary)
                }
            }

            // Two rows of four so every column fits without sideways scrolling.
            Grid(alignment: .leading, horizontalSpacing: 8, verticalSpacing: 8) {
                GridRow {
                    stat("Rating", rating)
                    stat("ACS", player.averageCombatScore, decimals: 0)
                    stat("K/D/A", kda)
                    stat("+/–", signed(player.killDeathDifferential))
                }
                GridRow {
                    stat("KAST", percent(player.kastPercent))
                    stat("ADR", player.averageDamagePerRound, decimals: 0)
                    stat("HS", percent(player.headshotPercent))
                    stat("FK/FD", firsts)
                }
            }
        }
        .padding(12)
        .background(.insetFill, in: .rect(cornerRadius: 16, style: .continuous))
        .accessibilityElement(children: .combine)
        .accessibilityLabel(accessibilitySummary)
    }

    private var kda: String? {
        guard player.kills != nil || player.deaths != nil || player.assists != nil else { return nil }
        return "\(player.kills.map(String.init) ?? "–")/\(player.deaths.map(String.init) ?? "–")/\(player.assists.map(String.init) ?? "–")"
    }

    private var firsts: String? {
        guard player.firstKills != nil || player.firstDeaths != nil else { return nil }
        return "\(player.firstKills.map(String.init) ?? "–")/\(player.firstDeaths.map(String.init) ?? "–")"
    }

    /// Ratings always show two decimals, so 1 reads "1.00" like the rest of the column.
    private var rating: String? {
        player.rating.map { $0.formatted(.number.precision(.fractionLength(2))) }
    }

    private func signed(_ value: Int?) -> String? {
        value.map { $0 > 0 ? "+\($0)" : String($0) }
    }

    private func percent(_ value: Double?) -> String? {
        value.map { "\($0.formatted(.number.precision(.fractionLength(0...1))))%" }
    }

    private func stat(_ label: String, _ value: Double?, decimals: Int = 2) -> some View {
        stat(
            label,
            value.map { $0.formatted(.number.precision(.fractionLength(0...decimals))) }
        )
    }

    private func stat(_ label: String, _ value: String?) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(label)
                .font(.caption2.weight(.medium))
                .foregroundStyle(.secondary)
            Text(value ?? "–")
                .font(.system(.subheadline, design: .rounded, weight: .semibold).monospacedDigit())
                .lineLimit(1)
                .minimumScaleFactor(0.75)
        }
        .frame(maxWidth: .infinity, minHeight: 36, alignment: .leading)
    }

    private var accessibilitySummary: String {
        [
            player.player.name,
            player.agent.map { "agent \($0)" },
            rating.map { "rating \($0)" },
            player.averageCombatScore.map { "average combat score \($0)" },
            kda.map { "kills deaths assists \($0)" },
            signed(player.killDeathDifferential).map { "kill death difference \($0)" },
            percent(player.kastPercent).map { "KAST \($0)" },
            player.averageDamagePerRound.map { "average damage per round \($0)" },
            percent(player.headshotPercent).map { "headshots \($0)" },
            firsts.map { "first kills and deaths \($0)" }
        ]
        .compactMap { $0 }
        .joined(separator: ", ")
    }
}

private struct AdvancedPerformanceRow: View {
    let player: V3AdvancedPlayerStats

    var body: some View {
        DisclosureGroup {
            Grid(alignment: .leading, horizontalSpacing: 14, verticalSpacing: 8) {
                performanceRow("Multi-kills", multiKills)
                performanceRow("Clutches", clutches)
                if let rating = player.economyRating {
                    performanceRow("Economy rating", String(rating))
                }
                if player.plants != nil || player.defuses != nil {
                    performanceRow(
                        "Plants / defuses",
                        "\(player.plants.map(String.init) ?? "–") / \(player.defuses.map(String.init) ?? "–")"
                    )
                }
            }
            .padding(.top, 8)
        } label: {
            HStack {
                Text(player.player.name)
                    .font(.body.weight(.semibold))
                if let agent = player.agent {
                    Text(agent)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
            .accessibilityElement(children: .combine)
        }
    }

    private var multiKills: String {
        [
            player.multiKills.two.map { "2K \($0)" },
            player.multiKills.three.map { "3K \($0)" },
            player.multiKills.four.map { "4K \($0)" },
            player.multiKills.five.map { "5K \($0)" }
        ]
        .compactMap { $0 }
        .joined(separator: " · ")
    }

    private var clutches: String {
        [
            player.clutches.oneVsOne.map { "1v1 \($0)" },
            player.clutches.oneVsTwo.map { "1v2 \($0)" },
            player.clutches.oneVsThree.map { "1v3 \($0)" },
            player.clutches.oneVsFour.map { "1v4 \($0)" },
            player.clutches.oneVsFive.map { "1v5 \($0)" }
        ]
        .compactMap { $0 }
        .joined(separator: " · ")
    }

    private func performanceRow(_ label: String, _ value: String) -> some View {
        GridRow {
            Text(label)
                .foregroundStyle(.secondary)
            Text(value.isEmpty ? "–" : value)
                .font(.subheadline.monospacedDigit())
        }
    }
}

// MARK: - Rounds

/// Colours for the two teams in round cells and veto chips.
private enum TeamPalette {
    static func color(_ position: Int) -> Color {
        position == 0 ? Color(uiColor: .systemTeal) : Color(uiColor: .systemOrange)
    }
}

/// How a round was won, from the API's `method_code` (or its `method` text).
private enum RoundWinMethod {
    case elimination
    case defuse
    case detonation
    case time
    case other(String)

    init?(round: V3Round) {
        let raw = (round.methodCode ?? round.method)?
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .lowercased()
        guard let raw, !raw.isEmpty else { return nil }
        switch raw {
        case "elim", "elimination", "eliminated":
            self = .elimination
        case "defuse", "spike_defused", "defused":
            self = .defuse
        case "boom", "spike_exploded", "spike_detonated", "detonate", "detonated", "exploded":
            self = .detonation
        case "time", "time_expired", "timeout":
            self = .time
        default:
            self = .other(raw)
        }
    }

    var title: String {
        switch self {
        case .elimination: "Elimination"
        case .defuse: "Spike defused"
        case .detonation: "Spike detonated"
        case .time: "Time expired"
        case .other(let raw):
            raw.replacingOccurrences(of: "_", with: " ").capitalizedSentence
        }
    }

    var symbol: String {
        switch self {
        case .elimination: "scope"
        case .defuse: "wrench.and.screwdriver.fill"
        case .detonation: "flame.fill"
        case .time: "timer"
        case .other: "circle.fill"
        }
    }

    static let legend: [RoundWinMethod] = [.elimination, .detonation, .defuse, .time]
}

private extension String {
    var capitalizedSentence: String {
        prefix(1).uppercased() + dropFirst()
    }
}

/// One map's rounds as a compact grid: a row of cells per half (and overtime), each
/// coloured by the team that won it and marked with how. Tapping a cell shows the
/// round's details underneath.
private struct RoundTimelineView: View {
    let rounds: [V3Round]
    let teams: [V3TeamRef]

    @State private var selectedRound: Int?

    private static let roundsPerRow = 12

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            legend

            ForEach(Array(halves.enumerated()), id: \.offset) { _, half in
                VStack(alignment: .leading, spacing: 6) {
                    HStack {
                        Text(half.title)
                        Spacer()
                        if let score = half.scoreAtEnd {
                            Text(score)
                                .monospacedDigit()
                        }
                    }
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.secondary)
                    .accessibilityElement(children: .combine)

                    HStack(spacing: 4) {
                        ForEach(0..<Self.roundsPerRow, id: \.self) { index in
                            if index < half.rounds.count {
                                cell(half.rounds[index])
                            } else {
                                Color.clear
                                    .aspectRatio(1, contentMode: .fit)
                                    .frame(maxWidth: .infinity)
                                    .accessibilityHidden(true)
                            }
                        }
                    }
                }
            }

            selectedDetail
        }
    }

    private var legend: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 14) {
                ForEach(0..<2, id: \.self) { position in
                    HStack(spacing: 6) {
                        RoundedRectangle(cornerRadius: 3, style: .continuous)
                            .fill(TeamPalette.color(position))
                            .frame(width: 12, height: 12)
                        Text(teamName(position))
                            .lineLimit(1)
                    }
                }
            }
            .font(.caption.weight(.semibold))

            // Wraps whole entries instead of breaking "Spike defused" mid-phrase.
            FlowLayout(spacing: 12) {
                ForEach(Array(RoundWinMethod.legend.enumerated()), id: \.offset) { _, method in
                    Label(method.title, systemImage: method.symbol)
                        .labelStyle(CompactLegendLabelStyle())
                }
            }
            .font(.caption2)
            .foregroundStyle(.secondary)
        }
        .accessibilityHidden(true)
    }

    private func cell(_ round: V3Round) -> some View {
        let position = winnerPosition(round)
        let isSelected = selectedRound == round.number
        let method = RoundWinMethod(round: round)
        return Button {
            withAnimation(.snappy(duration: 0.2)) {
                selectedRound = isSelected ? nil : round.number
            }
        } label: {
            RoundedRectangle(cornerRadius: 5, style: .continuous)
                .fill(position.map(TeamPalette.color) ?? Color(uiColor: .tertiarySystemFill))
                .overlay {
                    if let method {
                        Image(systemName: method.symbol)
                            .font(.system(size: 9, weight: .bold))
                            .foregroundStyle(.white)
                    }
                }
                .overlay {
                    if isSelected {
                        RoundedRectangle(cornerRadius: 5, style: .continuous)
                            .strokeBorder(Color.primary, lineWidth: 2)
                    }
                }
                .aspectRatio(1, contentMode: .fit)
                .frame(maxWidth: .infinity)
                .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(accessibilityLabel(round))
        .accessibilityAddTraits(isSelected ? .isSelected : [])
    }

    @ViewBuilder
    private var selectedDetail: some View {
        if let number = selectedRound, let round = rounds.first(where: { $0.number == number }) {
            HStack(spacing: 12) {
                Text(String(round.number))
                    .font(.caption.bold().monospacedDigit())
                    .frame(width: 28, height: 28)
                    .background(.insetFill, in: Circle())
                VStack(alignment: .leading, spacing: 2) {
                    Text(outcome(round))
                        .font(.subheadline.weight(.semibold))
                    if let method = RoundWinMethod(round: round) {
                        Label(method.title, systemImage: method.symbol)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
                Spacer()
                Text(score(round))
                    .font(.subheadline.bold().monospacedDigit())
            }
            .padding(10)
            .background(.insetFill, in: .rect(cornerRadius: 12, style: .continuous))
            .accessibilityElement(children: .combine)
            .transition(.opacity)
        } else {
            Text("Tap a round for details.")
                .font(.caption)
                .foregroundStyle(.secondary)
                .accessibilityHidden(true)
        }
    }

    private struct Half {
        let title: String
        let rounds: [V3Round]
        let scoreAtEnd: String?
    }

    /// Rounds 1–12, 13–24, then overtime in rows of 12.
    private var halves: [Half] {
        let sorted = rounds.sorted { $0.number < $1.number }
        var result: [Half] = []
        let regulation = Self.roundsPerRow * 2
        let first = sorted.filter { $0.number <= Self.roundsPerRow }
        let second = sorted.filter { $0.number > Self.roundsPerRow && $0.number <= regulation }
        let overtime = sorted.filter { $0.number > regulation }
        if !first.isEmpty {
            result.append(Half(title: "First half", rounds: first, scoreAtEnd: first.last.map(score)))
        }
        if !second.isEmpty {
            result.append(Half(title: "Second half", rounds: second, scoreAtEnd: second.last.map(score)))
        }
        if !overtime.isEmpty {
            var start = 0
            while start < overtime.count {
                let chunk = Array(overtime[start..<min(start + Self.roundsPerRow, overtime.count)])
                result.append(Half(title: "Overtime", rounds: chunk, scoreAtEnd: chunk.last.map(score)))
                start += Self.roundsPerRow
            }
        }
        return result
    }

    private func winnerPosition(_ round: V3Round) -> Int? {
        switch round.winner {
        case .team1: 0
        case .team2: 1
        case .unknown: nil
        }
    }

    private func teamName(_ position: Int) -> String {
        teams.dropFirst(position).first?.name ?? (position == 0 ? "Team one" : "Team two")
    }

    private func score(_ round: V3Round) -> String {
        "\(round.scoreAfter.team1.map(String.init) ?? "–") – \(round.scoreAfter.team2.map(String.init) ?? "–")"
    }

    private func outcome(_ round: V3Round) -> String {
        guard let position = winnerPosition(round) else { return "Winner unavailable" }
        let name = teamName(position)
        guard let side = round.side.displayName else { return "\(name) won" }
        return "\(name) won on \(side.lowercased())"
    }

    private func accessibilityLabel(_ round: V3Round) -> String {
        var label = "Round \(round.number), \(outcome(round))"
        if let method = RoundWinMethod(round: round) {
            label += " by \(method.title.lowercased())"
        }
        return label + ", score \(score(round).replacingOccurrences(of: " – ", with: " to "))"
    }
}

private struct CompactLegendLabelStyle: LabelStyle {
    func makeBody(configuration: Configuration) -> some View {
        HStack(spacing: 3) {
            configuration.icon
            configuration.title
        }
    }
}

// MARK: - Maps

/// Wide map artwork from valorant-api.com's media CDN, keyed by map name.
private enum MapArtwork {
    private static let uuids: [String: String] = [
        "ascent": "7eaecc1b-4337-bbf6-6ab9-04b8f06b3319",
        "split": "d960549e-485c-e861-8d71-aa9d1aed12a2",
        "fracture": "b529448b-4d60-346e-e89e-00a4c527a405",
        "bind": "2c9d57ec-4431-9c5e-2939-8f9ef6dd5cba",
        "breeze": "2fb9a4fd-47b8-4e7d-a969-74b4046ebd53",
        "abyss": "224b0a95-48b9-f703-1bd8-67aca101a61f",
        "lotus": "2fe4ed3a-450a-948b-6d6b-e89a78e680a9",
        "sunset": "92584fbe-486a-b1b2-9faa-39b0f486b498",
        "pearl": "fd267378-4d1d-484f-ff52-77821ed10dc2",
        "summit": "756da597-416b-c0f2-f47b-afbdf28670bc",
        "icebox": "e2ad5c54-4114-a870-9641-8ea21279579a",
        "corrode": "1c18ab1f-420d-0d8b-71d0-77ad3c439115",
        "haven": "2bee0dc9-4ffe-519b-1cbd-7fbe763a6047",
    ]

    static func url(for mapName: String?) -> URL? {
        guard let key = mapName?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased(),
              let uuid = uuids[key] else { return nil }
        return URL(string: "https://media.valorant-api.com/maps/\(uuid)/listviewicon.png")
    }
}

/// A map in the Maps tab: artwork banner with the map's name, who picked it and
/// whether it's live, over the score and side splits.
private struct MapGameCard<Content: View>: View {
    let game: V3Game
    let subtitle: String?
    let isLive: Bool
    @ViewBuilder let content: Content

    init(game: V3Game, subtitle: String?, isLive: Bool, @ViewBuilder content: () -> Content) {
        self.game = game
        self.subtitle = subtitle
        self.isLive = isLive
        self.content = content()
    }

    private var title: String { game.mapName ?? "Map \(game.number)" }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            banner
            VStack(alignment: .leading, spacing: 14) {
                content
            }
            .padding(18)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color(uiColor: .secondarySystemGroupedBackground))
        .clipShape(.rect(cornerRadius: MatchCardMetrics.cornerRadius, style: .continuous))
    }

    @ViewBuilder
    private var banner: some View {
        if let url = MapArtwork.url(for: game.mapName) {
            ZStack(alignment: .bottomLeading) {
                Color(white: 0.18)
                    .frame(height: 104)
                    .overlay {
                        AsyncImage(url: url, transaction: Transaction(animation: .easeOut(duration: 0.2))) { phase in
                            if let image = phase.image {
                                image
                                    .resizable()
                                    .scaledToFill()
                            }
                        }
                    }
                    .clipped()
                    .accessibilityHidden(true)

                // Keeps the white text legible over bright artwork.
                LinearGradient(
                    colors: [.black.opacity(0.05), .black.opacity(0.7)],
                    startPoint: .top,
                    endPoint: .bottom
                )
                .accessibilityHidden(true)

                header(onArtwork: true)
                    .padding(.horizontal, 18)
                    .padding(.vertical, 12)
            }
            .frame(height: 104)
        } else {
            header(onArtwork: false)
                .padding([.horizontal, .top], 18)
        }
    }

    private func header(onArtwork: Bool) -> some View {
        HStack(alignment: .lastTextBaseline, spacing: 10) {
            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 8) {
                    if !onArtwork {
                        Image(systemName: "map")
                            .foregroundStyle(.secondary)
                            .accessibilityHidden(true)
                    }
                    Text(title)
                        .font(onArtwork ? .title3.weight(.bold) : .headline)
                }
                if let subtitle {
                    Text(subtitle)
                        .font(.subheadline)
                        .foregroundStyle(onArtwork ? Color.white.opacity(0.85) : Color.secondary)
                }
            }
            .accessibilityElement(children: .combine)
            .accessibilityAddTraits(.isHeader)

            Spacer(minLength: 8)

            if isLive {
                LiveBadge()
                    .accessibilityElement(children: .ignore)
                    .accessibilityLabel("Live")
            } else if let duration = game.duration {
                Label(duration, systemImage: "clock")
                    .font(.subheadline.monospacedDigit())
                    .foregroundStyle(onArtwork ? Color.white.opacity(0.9) : Color.secondary)
                    .accessibilityLabel("Duration \(duration)")
            }
        }
        .foregroundStyle(onArtwork ? Color.white : Color.primary)
    }
}

// MARK: - Veto

/// One step of the map veto line, e.g. "JL ban Bind" or "Lotus remains".
private struct MapVetoStep: Hashable {
    enum Action: Hashable {
        case ban
        case pick
        case remains
    }

    let action: Action
    let teamTag: String?
    let map: String

    /// Parses "JL ban Bind; MIR ban Summit; JL pick Corrode; …; Lotus remains".
    /// Returns nil when any step isn't in that shape, so the raw text shows instead.
    static func parse(_ text: String) -> [MapVetoStep]? {
        let parts = text
            .split(separator: ";")
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
        guard !parts.isEmpty else { return nil }

        var steps: [MapVetoStep] = []
        for part in parts {
            let words = part.split(separator: " ").map(String.init)
            if words.count >= 2, words.last?.lowercased() == "remains" {
                steps.append(MapVetoStep(action: .remains, teamTag: nil, map: words.dropLast().joined(separator: " ")))
                continue
            }
            guard words.count >= 3,
                  let index = words.firstIndex(where: { ["ban", "pick"].contains($0.lowercased()) }),
                  index > 0, index < words.count - 1 else { return nil }
            let action: Action = words[index].lowercased() == "ban" ? .ban : .pick
            steps.append(
                MapVetoStep(
                    action: action,
                    teamTag: words[..<index].joined(separator: " "),
                    map: words[(index + 1)...].joined(separator: " ")
                )
            )
        }
        return steps
    }
}

/// The veto as a wrapping row of chips: bans struck through, picks in the picking
/// team's colour, and the leftover decider.
private struct MapVetoView: View {
    let steps: [MapVetoStep]
    let teams: [V3TeamRef]
    let teamTags: [String?]

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            FlowLayout(spacing: 8) {
                ForEach(Array(steps.enumerated()), id: \.offset) { _, step in
                    chip(step)
                }
            }

            HStack(spacing: 14) {
                Label("Ban", systemImage: "xmark")
                Label("Pick", systemImage: "checkmark")
                Label("Decider", systemImage: "arrow.triangle.branch")
            }
            .font(.caption2)
            .foregroundStyle(.secondary)
            .accessibilityHidden(true)
        }
    }

    private func chip(_ step: MapVetoStep) -> some View {
        let position = teamPosition(step.teamTag)
        let tint: Color = switch step.action {
        case .ban: .red
        case .pick: position.map(TeamPalette.color) ?? .green
        case .remains: .secondary
        }
        let symbol = switch step.action {
        case .ban: "xmark"
        case .pick: "checkmark"
        case .remains: "arrow.triangle.branch"
        }

        return HStack(spacing: 6) {
            Image(systemName: symbol)
                .font(.caption.weight(.bold))
                .foregroundStyle(tint)
            if let tag = step.teamTag {
                Text(tag)
                    .font(.caption2.weight(.heavy))
                    .foregroundStyle(position.map(TeamPalette.color) ?? .secondary)
            }
            Text(step.map)
                .font(.subheadline.weight(.semibold))
                .strikethrough(step.action == .ban, color: .secondary)
                .foregroundStyle(step.action == .ban ? Color.secondary : Color.primary)
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 6)
        .background(
            step.action == .pick ? tint.opacity(0.15) : Color(uiColor: .tertiarySystemFill),
            in: Capsule()
        )
        .overlay {
            if step.action == .remains {
                Capsule().strokeBorder(Color.secondary.opacity(0.5), style: StrokeStyle(lineWidth: 1, dash: [3, 3]))
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(accessibilityLabel(step, position: position))
    }

    private func teamPosition(_ tag: String?) -> Int? {
        guard let tag = tag?.lowercased() else { return nil }
        if let index = teamTags.firstIndex(where: { $0?.lowercased() == tag }) {
            return index
        }
        // Fall back to a team whose name starts with the tag ("MIR" → "MIR Gaming").
        return teams.prefix(2).firstIndex { $0.name.lowercased().hasPrefix(tag) }
    }

    private func accessibilityLabel(_ step: MapVetoStep, position: Int?) -> String {
        let team = position.flatMap { teams.dropFirst($0).first?.name } ?? step.teamTag ?? "A team"
        switch step.action {
        case .ban: return "\(team) banned \(step.map)"
        case .pick: return "\(team) picked \(step.map)"
        case .remains: return "\(step.map) is the decider"
        }
    }
}

/// Lays chips out left to right, wrapping onto new lines.
private struct FlowLayout: Layout {
    var spacing: CGFloat = 8

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = proposal.width ?? .infinity
        let rows = rows(for: subviews, width: width)
        let height = rows.reduce(0) { $0 + $1.height } + spacing * CGFloat(max(rows.count - 1, 0))
        let usedWidth = rows.map(\.width).max() ?? 0
        return CGSize(width: proposal.width ?? usedWidth, height: height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var y = bounds.minY
        for row in rows(for: subviews, width: bounds.width) {
            var x = bounds.minX
            for index in row.indices {
                let size = measure(subviews[index], width: bounds.width)
                subviews[index].place(
                    at: CGPoint(x: x, y: y + (row.height - size.height) / 2),
                    proposal: ProposedViewSize(size)
                )
                x += size.width + spacing
            }
            y += row.height + spacing
        }
    }

    /// A subview's natural size, or, when that's wider than the row (a long chip at
    /// a large text size), its size when offered the row's width so it wraps inside.
    private func measure(_ subview: LayoutSubview, width: CGFloat) -> CGSize {
        let natural = subview.sizeThatFits(.unspecified)
        guard natural.width > width, width.isFinite else { return natural }
        let fitted = subview.sizeThatFits(ProposedViewSize(width: width, height: nil))
        return CGSize(width: min(fitted.width, width), height: fitted.height)
    }

    private struct Row {
        var indices: [Int] = []
        var width: CGFloat = 0
        var height: CGFloat = 0
    }

    private func rows(for subviews: Subviews, width: CGFloat) -> [Row] {
        var rows: [Row] = []
        var current = Row()
        for index in subviews.indices {
            let size = measure(subviews[index], width: width)
            let needed = current.indices.isEmpty ? size.width : current.width + spacing + size.width
            if needed > width, !current.indices.isEmpty {
                rows.append(current)
                current = Row()
            }
            current.width = current.indices.isEmpty ? size.width : current.width + spacing + size.width
            current.height = max(current.height, size.height)
            current.indices.append(index)
        }
        if !current.indices.isEmpty {
            rows.append(current)
        }
        return rows
    }
}

private struct EconomyRowView: View {
    let row: V3EconomyRow
    let teams: [V3TeamRef]

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text(teamName)
                    .font(.headline)
                Spacer()
                if let pistolWins = row.pistolWins {
                    Text("Pistols \(pistolWins)")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.secondary)
                }
            }
            Grid(horizontalSpacing: 14, verticalSpacing: 6) {
                GridRow {
                    Text("")
                    Text("Rounds")
                    Text("Wins")
                }
                .font(.caption2.weight(.bold))
                .foregroundStyle(.secondary)
                bucket("Eco", row.eco)
                bucket("Low", row.low)
                bucket("Medium", row.medium)
                bucket("Full", row.full)
            }
        }
        .padding(12)
        .background(.insetFill, in: .rect(cornerRadius: 16, style: .continuous))
        .accessibilityElement(children: .contain)
        .accessibilityLabel("Economy for \(teamName)")
    }

    private var teamName: String {
        teams.first(where: { $0.id != nil && $0.id == row.teamID })?.name
            ?? row.teamTag
            ?? "Team"
    }

    private func bucket(_ name: String, _ bucket: V3EconomyBucket) -> some View {
        GridRow {
            Text(name)
            Text(bucket.rounds.map(String.init) ?? "–")
                .monospacedDigit()
            Text(bucket.wins.map(String.init) ?? "–")
                .monospacedDigit()
        }
        .font(.subheadline)
    }
}

private struct HistoryRow: View {
    let match: V3HeadToHead

    var body: some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 4) {
                Text(match.teams.map(\.name).joined(separator: " vs "))
                    .font(.body.weight(.semibold))
                    .multilineTextAlignment(.leading)
                Text([match.eventName, match.eventSeries, formattedDate].compactMap { $0 }.joined(separator: " · "))
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.leading)
            }
            Spacer()
            Text("\(match.score.team1.map(String.init) ?? "–") – \(match.score.team2.map(String.init) ?? "–")")
                .font(.headline.monospacedDigit())
            Image(systemName: "chevron.right")
                .font(.caption.bold())
                .foregroundStyle(.tertiary)
        }
        .frame(minHeight: 52)
        .contentShape(.rect)
        .accessibilityElement(children: .combine)
        .accessibilityLabel(
            "\(match.teams.map(\.name).joined(separator: " versus ")), score \(match.score.team1.map(String.init) ?? "unavailable") to \(match.score.team2.map(String.init) ?? "unavailable"), \(match.eventName ?? "event unavailable")\(formattedDate.map { ", \($0)" } ?? "")"
        )
    }

    /// VLR.GG sends "2026/07/01"; shown as "1 Jul 2026" in the user's locale.
    private var formattedDate: String? {
        guard let text = match.dateText?.trimmingCharacters(in: .whitespacesAndNewlines), !text.isEmpty else {
            return nil
        }
        guard let date = Self.parser.date(from: text) else { return text }
        return date.formatted(.dateTime.day().month(.abbreviated).year())
    }

    private static let parser: DateFormatter = {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        // Local time zone, so the formatted day matches the one VLR.GG printed.
        formatter.dateFormat = "yyyy/MM/dd"
        return formatter
    }()
}

private extension ShapeStyle where Self == Color {
    /// Fill for rows nested inside a section card.
    static var insetFill: Color { Color(uiColor: .tertiarySystemGroupedBackground) }
}

private extension V3GameStatus {
    var displayName: String {
        switch self {
        case .scheduled: "Scheduled"
        case .inProgress: "In progress"
        case .completed: "Completed"
        case .unknown: "Status unavailable"
        }
    }
}

private extension V3Side {
    /// Side label for display; `nil` when the API sent a side the app doesn't know.
    var displayName: String? {
        switch self {
        case .attack: "Attack"
        case .defense: "Defense"
        case .unknown: nil
        }
    }
}
