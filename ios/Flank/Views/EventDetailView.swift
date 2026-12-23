//
//  EventDetailView.swift
//  Flank
//

import SwiftUI

/// An event's page: what it is, then its overview, stages, matches and player stats.
struct EventDetailView: View {
    private enum Section: String, CaseIterable, Identifiable {
        case overview
        case stages
        case matches
        case stats

        var id: Self { self }

        var title: LocalizedStringKey {
            switch self {
            case .overview: "Overview"
            case .stages: "Stages"
            case .matches: "Matches"
            case .stats: "Stats"
            }
        }
    }

    @StateObject private var viewModel: EventDetailViewModel
    @State private var selectedSection: Section = .overview
    /// A stage picked by the user; `nil` shows the stage the overview came with.
    @State private var selectedStage: String?
    @State private var reloadToken = 0

    @State private var matchFilter: EventMatchesTab.Filter = .upcoming
    @State private var statSort: EventStatSort = .rating
    @State private var tray: EventTray?
    /// Placements, standings and brackets were asked for. Only for this visit: next time
    /// there may be new results in them.
    @State private var showsResults = false
    /// Where a tray's button leads, once the tray is out of the way.
    @State private var route: EventRoute?

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var position = ScrollPosition(edge: .top)
    @State private var scroll = EventScroll()

    private let eventID: Int
    private let fallbackName: String
    private let fallbackLogo: String?

    init(eventID: Int, name: String, logo: String?) {
        self.eventID = eventID
        fallbackName = name
        fallbackLogo = logo
        _viewModel = StateObject(wrappedValue: EventDetailViewModel(eventID: eventID))
    }

    var body: some View {
        ScrollView {
            VStack(spacing: 0) {
                EventHeader(
                    detail: viewModel.detail,
                    isLoading: viewModel.detailState == .loading,
                    fallbackName: fallbackName,
                    fallbackLogo: fallbackLogo
                )
                .onGeometryChange(for: CGFloat.self, of: \.size.height) { scroll.headerHeight = $0 }

                tabs
                    .sticksToTop()

                DirectionalSwitcher(selection: selectedSection, order: Section.allCases) { section in
                    sectionContent(section)
                        .padding(.top, 12)
                }
            }
        }
        .scrollIndicators(.hidden)
        .scrollPosition($position)
        .contentMargins(.bottom, 24, for: .scrollContent)
        .onScrollGeometryChange(for: CGFloat.self) { geometry in
            geometry.contentOffset.y + geometry.contentInsets.top
        } action: { _, offset in
            scroll.offset = offset
        }
        .refreshable { await refresh() }
        .detailScreen(title: viewModel.detail?.name ?? fallbackName) {
            if let url = VLRAPI.pageURL(from: viewModel.detail?.url ?? "/event/\(eventID)") {
                CircleIconLink(systemImage: "arrow.up.right", label: "View on VLR.GG", destination: url)
            }
        } picture: {
            RoundThumb(.event, image: viewModel.detail?.image ?? .emptyValue, fallbackURL: fallbackLogo, size: 28)
        }
        .flankTray(item: $tray, title: \.title) { tray in
            trayContent(tray)
        }
        .navigationDestination(item: $route) { route in
            switch route {
            case .team(let id, let name, let logo): TeamProfileView(teamID: id, name: name, logo: logo)
            case .player(let id, let name): PlayerProfileView(playerID: id, name: name)
            }
        }
        // Match rows take missing logos from the event's own team lists before asking
        // the API for each match.
        .environment(\.teamLogoDirectory, viewModel.teamLogoDirectory)
        .environment(\.matchCardHidesEventName, true)
        .entranceScope()
        .onChange(of: selectedSection) {
            // A new section starts at its own top, with the tabs still where they were.
            if scroll.offset > scroll.headerHeight {
                position.scrollTo(y: scroll.headerHeight)
            }
        }
        .task(id: reloadToken) {
            await viewModel.fetchDetail()
        }
        .task(id: "\(selectedSection.rawValue)-\(reloadToken)") {
            switch selectedSection {
            // The overview leads with the event's live and next matches.
            case .overview, .matches: await viewModel.fetchMatches()
            case .stats: await viewModel.fetchStats()
            case .stages: break
            }
        }
        .task(id: "\(selectedStage ?? "")-\(reloadToken)") {
            guard let selectedStage else { return }
            await viewModel.fetchStage(selectedStage)
        }
    }

    private var tabs: some View {
        ChipPicker("Event section", options: Section.allCases, selection: $selectedSection) { Text($0.title) }
            // The bar's soft edge reaches this far down, and shouldn't touch the pills.
            .padding(.top, 16)
            .padding(.bottom, 8)
            .background(Color.canvas)
            // Rows melt away under the tabs while those are stuck to the bar.
            .overlay(alignment: .bottom) {
                LinearGradient(colors: [.canvas, .canvas.opacity(0)], startPoint: .top, endPoint: .bottom)
                    .frame(height: 12)
                    .offset(y: 12)
                    .allowsHitTesting(false)
            }
    }

    private func refresh() async {
        async let detail: Void = viewModel.fetchDetail()
        switch selectedSection {
        case .overview:
            await viewModel.fetchMatches(force: true)
        case .stages:
            if let selectedStage {
                await viewModel.fetchStage(selectedStage, force: true)
            }
        case .matches:
            await viewModel.fetchMatches(force: true)
        case .stats:
            await viewModel.fetchStats(force: true)
        }
        await detail
    }

    // MARK: Sections

    @ViewBuilder
    private func sectionContent(_ section: Section) -> some View {
        switch section {
        case .overview:
            detailGate { detail in
                EventOverviewTab(
                    detail: detail,
                    matches: viewModel.matches,
                    showPlacements: hidesResults ? { showsResults = true } : nil,
                    showAllMatches: { selectedSection = .matches },
                    showQualification: { tray = .qualification }
                )
            }
        case .stages:
            detailGate { detail in
                stages(detail)
            }
        case .matches:
            EventMatchesTab(
                matches: viewModel.matches,
                state: viewModel.matchesState,
                filter: $matchFilter
            ) {
                Task { await viewModel.fetchMatches(force: true) }
            }
        case .stats:
            EventStatsTab(
                players: viewModel.stats,
                state: viewModel.statsState,
                sort: statSort,
                pickSort: { tray = .statSort },
                open: { tray = .player($0) }
            ) {
                Task { await viewModel.fetchStats(force: true) }
            }
        }
    }

    /// Shows the overview's load state until there's a detail to build the section from.
    @ViewBuilder
    private func detailGate<Content: View>(@ViewBuilder content: (V3EventDetail) -> Content) -> some View {
        if let detail = viewModel.detail {
            VStack(alignment: .leading, spacing: 0) {
                if case .showingSaved(let message, let isOffline) = viewModel.detailState {
                    SavedDataNotice(
                        offlineText: "Offline. Showing the saved event.",
                        failedText: "Couldn’t refresh. Showing the saved event.",
                        message: message,
                        isOffline: isOffline
                    )
                    .padding(.horizontal, Space.gutter)
                    .padding(.bottom, 16)
                }
                content(detail)
            }
        } else {
            Group {
                switch viewModel.detailState {
                case .failed(let message, let retryable):
                    FailureState(title: "Event unavailable", message: message, retryable: retryable) {
                        reloadToken += 1
                    }
                default:
                    SkeletonRows(count: 5)
                }
            }
            .padding(.horizontal, Space.gutter)
        }
    }

    private var hidesResults: Bool { SpoilerGuard.shared.isOn && !showsResults }

    private var currentStageSlug: String? {
        selectedStage ?? viewModel.defaultStageSlug
    }

    @ViewBuilder
    private func stages(_ detail: V3EventDetail) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            if detail.stages.count > 1 {
                let current = detail.stages.first { $0.slug != nil && $0.slug == currentStageSlug }
                ViewThatFits(in: .horizontal) {
                    HStack(spacing: 12) {
                        stageButton(current).fixedSize()
                        Spacer(minLength: 0)
                        stageDates(current).lineLimit(1)
                    }
                    VStack(alignment: .leading, spacing: 4) {
                        stageButton(current)
                        stageDates(current)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
                .padding(.horizontal, Space.gutter)
                .padding(.bottom, 16)
            }

            if let selectedStage, selectedStage != viewModel.defaultStageSlug {
                if let stageDetail = viewModel.stageDetails[selectedStage] {
                    if case .showingSaved(let message, let isOffline) = viewModel.stageStates[selectedStage] {
                        SavedDataNotice(
                            offlineText: "Offline. Showing the saved stage.",
                            failedText: "Couldn’t refresh. Showing the saved stage.",
                            message: message,
                            isOffline: isOffline
                        )
                        .padding(.horizontal, Space.gutter)
                        .padding(.bottom, 16)
                    }
                    stageContent(stageDetail)
                } else if case .failed(let message, let retryable) = viewModel.stageStates[selectedStage] {
                    FailureState(title: "Stage unavailable", message: message, retryable: retryable) {
                        reloadToken += 1
                    }
                    .padding(.horizontal, Space.gutter)
                } else {
                    SkeletonRows(count: 5)
                        .padding(.horizontal, Space.gutter)
                }
            } else {
                stageContent(detail)
            }
        }
    }

    private func stageButton(_ current: V3EventStage?) -> some View {
        SelectButton(title: current?.name ?? String(localized: "Choose a stage"), label: "Stage") {
            tray = .stage
        }
    }

    private func stageDates(_ current: V3EventStage?) -> some View {
        Text(current?.dateText ?? "")
            .font(.subheadline.weight(.medium))
            .foregroundStyle(Color.inkSoft)
    }

    @ViewBuilder
    private func stageContent(_ detail: V3EventDetail) -> some View {
        if hidesResults, detail.hasStageContent {
            HiddenResults(
                title: "No spoilers",
                message: "Standings and brackets show who won and who is out.",
                actionTitle: "Show results"
            ) {
                showsResults = true
            }
        } else {
            EventStageContent(detail: detail) { tray = .standing($0) }
                // Another stage is another set of brackets, each starting on its own round.
                .id(currentStageSlug)
                .transition(.makingWay(reduceMotion: reduceMotion))
        }
    }

    // MARK: Trays

    @ViewBuilder
    private func trayContent(_ tray: EventTray) -> some View {
        switch tray {
        case .stage:
            EventStageOptions(
                stages: viewModel.detail?.stages ?? [],
                current: currentStageSlug
            ) { slug in
                selectedStage = slug == viewModel.defaultStageSlug ? nil : slug
                self.tray = nil
            }
        case .statSort:
            VStack(spacing: 0) {
                ForEach(EventStatSort.allCases) { option in
                    OptionRow(title: option.title, subtitle: option.explanation, isSelected: option == statSort) {
                        withAnimation(Motion.move) { statSort = option }
                        self.tray = nil
                    }
                }
            }
        case .qualification:
            EventQualificationList(teams: viewModel.detail?.teams ?? [])
        case .standing(let standing):
            EventStandingFacts(standing: standing, open: open)
        case .player(let stats):
            EventPlayerFacts(stats: stats, open: open)
        }
    }

    private func open(_ route: EventRoute) {
        tray = nil
        self.route = route
    }
}

/// What the event page can show in a tray.
enum EventTray {
    case stage
    case statSort
    case qualification
    case standing(EventStanding)
    case player(V3EventPlayerStats)

    var title: LocalizedStringKey {
        switch self {
        case .stage: "Stage"
        case .statSort: "Sort by"
        case .qualification: "How they qualified"
        case .standing(let standing): "\(standing.name)"
        case .player(let stats): "\(stats.player.name)"
        }
    }
}

/// Pages a tray on the event page can lead to.
enum EventRoute: Hashable {
    case team(id: Int, name: String, logo: String?)
    case player(id: Int, name: String)
}

/// Where the page is scrolled to. Not observable: it is only read when a tab is tapped.
@MainActor
private final class EventScroll {
    var offset: CGFloat = 0
    var headerHeight: CGFloat = 0
}

#Preview {
    NavigationStack {
        EventDetailView(eventID: 2283, name: "Valorant Champions 2025", logo: nil)
    }
}
