//
//  MatchReplayView.swift
//  Flank
//
//  Round-by-round replay of one map: the score, a 2D plot of positions with a timeline to
//  scrub, and what happened in order. Buys and the legend are a tap away. The pieces live
//  in Design/Screens/Match.
//

import SwiftUI

struct MatchReplayView: View {
    @StateObject private var viewModel: MatchReplayViewModel
    @State private var selectedRoundNumber: Int?
    @State private var eventIndex = 0
    @State private var reloadToken = 0
    @State private var isShowingBuys = false
    @State private var isShowingLegend = false
    /// Nil until the screen has been laid out.
    @State private var pageHeight: CGFloat?
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private let mapName: String?
    private let teams: [V3TeamRef]

    /// - Parameters:
    ///   - matchID: vlr.gg match ID.
    ///   - gameID: vlr.gg game (map) ID, `V3Game.id`.
    ///   - mapName: Shown in the title; the payload's map slug is used when `nil`.
    ///   - teams: The match's teams in API order, for names and logos.
    ///   - isMapInProgress: Whether the map is still being played, so a saved replay
    ///     is refreshed on every open instead of reused.
    ///   - initialRound: The round to open at; the first one when `nil`.
    init(
        matchID: Int,
        gameID: Int,
        mapName: String?,
        teams: [V3TeamRef],
        isMapInProgress: Bool = false,
        initialRound: Int? = nil
    ) {
        self.mapName = mapName
        self.teams = teams
        _selectedRoundNumber = State(initialValue: initialRound)
        _viewModel = StateObject(wrappedValue: MatchReplayViewModel(
            matchID: matchID,
            gameID: gameID,
            isMapInProgress: isMapInProgress
        ))
    }

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView {
                content(proxy)
                    .padding(.top, 4)
                    .padding(.bottom, 32)
            }
            .scrollIndicators(.hidden)
            .onGeometryChange(for: CGFloat.self, of: \.size.height) { pageHeight = $0 }
            .refreshable { await viewModel.load(force: true) }
        }
        .detailScreen(title: title, glow: .none)
        .task(id: reloadToken) {
            // The first load may reuse a saved copy; "Try again" and "Check again" don't.
            await viewModel.load(force: reloadToken > 0)
        }
    }

    private var title: String {
        if let mapName = mapName.nilIfBlank {
            return String(localized: "\(mapName) replay")
        }
        if case .loaded(let replay, _) = viewModel.state, let slug = replay.map.nilIfBlank {
            return String(localized: "\(slug.capitalized) replay")
        }
        return String(localized: "Round replay")
    }

    @ViewBuilder
    private func content(_ proxy: ScrollViewProxy) -> some View {
        switch viewModel.state {
        case .loading:
            VStack(spacing: 24) {
                SkeletonCard(height: 72, cornerRadius: Radius.medium)
                SkeletonCard(height: 44, cornerRadius: 22)
                Color.clear
                    .aspectRatio(1, contentMode: .fit)
                    .overlay { GeometryReader { SkeletonCard(height: $0.size.height) } }
            }
            .skeletonGroup()
            .padding(.horizontal, Space.gutter)
        case .empty:
            EmptyState(
                .chart,
                title: "No replay yet",
                message: "VLR.GG hasn’t published a round-by-round replay for this map.",
                actionTitle: "Check again"
            ) { reloadToken += 1 }
                .padding(.horizontal, Space.gutter)
                .padding(.top, 80)
        case .failed(let message, let retryable):
            FailureState(title: "Couldn’t load the replay", message: message, retryable: retryable) {
                reloadToken += 1
            }
            .padding(.horizontal, Space.gutter)
            .padding(.top, 80)
        case .loaded(let replay, let refreshFailure):
            loadedContent(replay, refreshFailure: refreshFailure, proxy: proxy)
        }
    }

    // MARK: - Loaded

    @ViewBuilder
    private func loadedContent(
        _ replay: MatchReplay,
        refreshFailure: RefreshFailure?,
        proxy: ScrollViewProxy
    ) -> some View {
        let teamInfo = ReplayTeamInfo(replay: replay, teams: teams)
        let frame = ReplayFrame(replay)

        VStack(spacing: 20) {
            if let refreshFailure {
                SavedDataNotice(
                    offlineText: "Offline, showing a saved replay",
                    failedText: "Couldn’t refresh, showing a saved replay",
                    message: refreshFailure.message,
                    isOffline: refreshFailure.isOffline
                )
                .padding(.horizontal, Space.gutter)
            }

            if let round = selectedRound(in: replay) {
                ReplayScoreHeader(round: round, teamInfo: teamInfo)
                    .padding(.horizontal, Space.gutter)

                ReplayRoundStrip(
                    rounds: replay.rounds,
                    selection: round.number,
                    teamInfo: teamInfo,
                    onSelect: selectRound
                )

                let plotFrame = round.events.contains(where: \.hasPlotData) ? frame : nil
                if let plotFrame {
                    stage(round, frame: plotFrame, teamInfo: teamInfo)
                        .padding(.horizontal, Space.gutter)
                        .id(Self.stageAnchor)
                }

                extras(round, hasPlot: plotFrame != nil)
                    .padding(.horizontal, Space.gutter)

                ReplayFeed(
                    round: round,
                    teamInfo: teamInfo,
                    current: plotFrame == nil ? nil : currentIndex(in: round)
                ) { index in
                    eventIndex = index
                    // The map this moment shows on may have scrolled away.
                    withAnimation(Motion.unless(reduceMotion, Motion.move)) {
                        proxy.scrollTo(Self.stageAnchor, anchor: .center)
                    }
                }
                .padding(.horizontal, Space.gutter)
                .padding(.top, 8)

                Color.clear.frame(height: 0)
                    .flankTray(isPresented: $isShowingBuys, title: "Round \(round.number) buys") {
                        ReplayBuys(round: round, teamInfo: teamInfo)
                    }
                    .flankTray(isPresented: $isShowingLegend, title: "On the map") {
                        ReplayLegend(teamInfo: teamInfo)
                    }
            }
        }
        .sensoryFeedback(.selection, trigger: selectedRoundNumber)
        .sensoryFeedback(.selection, trigger: eventIndex)
    }

    private static let stageAnchor = "replay-stage"

    private func selectedRound(in replay: MatchReplay) -> ReplayRound? {
        replay.rounds.first { $0.number == selectedRoundNumber } ?? replay.rounds.first
    }

    private func currentIndex(in round: ReplayRound) -> Int {
        min(eventIndex, max(round.events.count - 1, 0))
    }

    private func selectRound(_ number: Int) {
        guard number != selectedRoundNumber else { return }
        withAnimation(Motion.unless(reduceMotion, Motion.select)) {
            selectedRoundNumber = number
            eventIndex = 0
        }
    }

    // MARK: Stage

    /// As wide as the page, unless that would push the timeline off a wide, short display.
    private var plotSide: CGFloat? {
        // The score and rounds above the map, and the moment and timeline below it.
        pageHeight.map { max($0 - 290, 300) }
    }

    /// The map with the moment it shows spelled out under it, and the timeline.
    private func stage(_ round: ReplayRound, frame: ReplayFrame, teamInfo: ReplayTeamInfo) -> some View {
        let current = currentIndex(in: round)
        let event = round.events[current]
        return VStack(spacing: 16) {
            ReplayPlot(round: round, eventIndex: current, frame: frame)
                .frame(maxWidth: plotSide)
                .accessibilityElement(children: .ignore)
                .accessibilityLabel("Map positions at \(event.time ?? String(localized: "unknown time"))")
                .accessibilityValue(ReplayEventText.positions(event, teamInfo: teamInfo))

            HStack(alignment: .firstTextBaseline, spacing: 12) {
                Text(ReplayEventText.summary(event))
                    .font(.headline)
                    .foregroundStyle(Color.ink)
                    .lineLimit(dynamicTypeSize.isAccessibilitySize ? nil : 1)
                    .minimumScaleFactor(0.8)
                    .contentTransition(reduceMotion ? .opacity : .numericText(value: Double(current)))
                    .frame(maxWidth: .infinity, alignment: .leading)
                Text(event.time ?? "–")
                    .font(.subheadline.weight(.medium).monospacedDigit())
                    .foregroundStyle(Color.inkSoft)
                    .contentTransition(reduceMotion ? .opacity : .numericText(value: Double(current)))
            }
            .animation(Motion.unless(reduceMotion, Motion.select), value: current)
            .accessibilityHidden(true)

            ReplayScrubber(round: round, selection: Binding(get: { current }, set: { eventIndex = $0 }))
        }
    }

    private func extras(_ round: ReplayRound, hasPlot: Bool) -> some View {
        HStack(spacing: 8) {
            if !round.economy.isEmpty {
                Button("Buys") { isShowingBuys = true }
                    .accessibilityHint("Shows what each player bought this round")
            }
            if hasPlot {
                Button("Legend") { isShowingLegend = true }
                    .accessibilityHint("Explains the marks on the map")
            }
        }
        .buttonStyle(.pillSmallQuiet)
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}
