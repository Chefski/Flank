//
//  SearchView.swift
//  Flank
//

import BetterSafariView
import SwiftUI

/// Global search across VLR.GG teams, players and events, plus matches already
/// loaded by the Matches tab.
///
/// The keyboard stays away when the tab opens, because the suggestions are often all
/// that's needed. Tapping the tab again puts the cursor in the field.
struct SearchView: View {
    @StateObject private var viewModel = SearchViewModel()
    @Binding var query: String
    @Environment(\.scrollToTopTrigger) private var scrollToTopTrigger
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @FocusState private var isFocused: Bool
    @State private var path: [SearchDestination] = []
    @State private var retryToken = 0
    @State private var expandedSections: Set<SearchCategory> = []
    @State private var lastTaskQuery = ""
    /// A series (or other non-event) hit being shown on VLR.GG.
    @State private var safariEntity: SearchEntity?

    private var trimmedQuery: String { SearchQuery.normalized(query) }

    var body: some View {
        NavigationStack(path: $path) {
            ScreenScaffold("Search", resetID: trimmedQuery) {
                LazyVStack(alignment: .leading, spacing: 0) {
                    content
                }
                .padding(.top, 14)
            } pinned: {
                SearchField(text: $query, prompt: "Teams, players, events", isFocused: $isFocused)
                    .onSubmit {
                        viewModel.recordRecentSearch(query)
                    }
                    .padding(.vertical, 6)
            }
            .entranceScope()
            .scrollDismissesKeyboard(.immediately)
            .navigationDestination(for: SearchDestination.self) { destination in
                destinationView(destination)
            }
            // Rows push values, so the query is saved once the push has happened.
            .onChange(of: path.count) { oldCount, newCount in
                if oldCount == 0, newCount > 0 {
                    isFocused = false
                    recordCurrentQuery()
                }
            }
            .onChange(of: scrollToTopTrigger) {
                if path.isEmpty { isFocused = true }
            }
            .task(id: "\(trimmedQuery)|\(retryToken)") {
                // A new query waits out the debounce; a retry of the same query doesn't.
                let isNewQuery = trimmedQuery != lastTaskQuery
                lastTaskQuery = trimmedQuery
                if isNewQuery {
                    expandedSections = []
                }
                await viewModel.search(trimmedQuery, debounce: isNewQuery)
            }
            .onAppear {
                viewModel.reloadLocalMatches()
                viewModel.reloadSuggestions()
            }
            .safariView(item: $safariEntity) { entity in
                SafariView(
                    url: entity.url ?? VLRAPI.websiteURL,
                    configuration: SafariView.Configuration(
                        entersReaderIfAvailable: false,
                        barCollapsingEnabled: true
                    )
                )
                .preferredBarAccentColor(.clear)
                .preferredControlAccentColor(.accentColor)
                .dismissButtonStyle(.done)
            }
        }
    }

    // MARK: - States

    private enum Phase: Hashable {
        case suggestions
        case keepTyping
        case results
        case failed(message: String, retryable: Bool)
        case nothingFound
        case searching
    }

    private var phase: Phase {
        if trimmedQuery.isEmpty { return .suggestions }
        if trimmedQuery.count < SearchQuery.minimumLength { return .keepTyping }
        // Earlier results stay up while the next query waits out the debounce.
        if !viewModel.sections.isEmpty { return .results }
        if viewModel.resultsQuery == trimmedQuery {
            if case .failed(let message, let retryable) = viewModel.state {
                return .failed(message: message, retryable: retryable)
            }
            if viewModel.state == .empty { return .nothingFound }
        }
        return .searching
    }

    private var content: some View {
        let phase = phase
        return ZStack(alignment: .top) {
            Group {
                switch phase {
                case .suggestions:
                    SearchSuggestionList(viewModel: viewModel) { query = $0 }
                case .keepTyping:
                    EmptyState(
                        .pencil,
                        title: "Keep typing",
                        message: "Enter at least \(SearchQuery.minimumLength) characters to search."
                    )
                    .padding(.horizontal, Space.gutter)
                case .results:
                    SearchResultList(
                        sections: viewModel.sections,
                        state: viewModel.state,
                        isStale: viewModel.resultsQuery != trimmedQuery,
                        expandedSections: $expandedSections,
                        openSeries: { entity in
                            recordCurrentQuery()
                            safariEntity = entity
                        },
                        retry: retry
                    )
                case .failed(let message, let retryable):
                    FailureState(title: "Search unavailable", message: message, retryable: retryable, retry: retry)
                        .padding(.horizontal, Space.gutter)
                case .nothingFound:
                    EmptyState(
                        .magnifier,
                        title: "Nothing found for “\(trimmedQuery)”",
                        message: "Check the spelling, or try a shorter name."
                    )
                    .padding(.horizontal, Space.gutter)
                case .searching:
                    SkeletonRows(count: 6, showsTrailing: false)
                        .padding(.horizontal, Space.gutter)
                }
            }
            .frame(maxWidth: .infinity, alignment: .top)
            .transition(.asymmetric(
                // "Keep typing" waits, so it never flashes by between two quick letters.
                insertion: .opacity.animation(
                    Motion.unless(reduceMotion, Motion.settle).delay(phase == .keepTyping ? 0.4 : 0.05)
                ),
                removal: .opacity.animation(Motion.unless(reduceMotion, Motion.press))
            ))
        }
        .animation(Motion.unless(reduceMotion, Motion.settle), value: phase)
    }

    @ViewBuilder
    private func destinationView(_ destination: SearchDestination) -> some View {
        switch destination {
        case .team(let id, let name, let logo):
            TeamProfileView(teamID: id, name: name, logo: logo)
        case .player(let id, let name):
            PlayerProfileView(playerID: id, name: name)
        case .event(let id, let name, let logo):
            EventDetailView(eventID: id, name: name, logo: logo)
        case .match(let match):
            MatchDetailView(match: match)
        case .rankedTeam(let team):
            RankedTeamProfileView(team: team)
        }
    }

    private func recordCurrentQuery() {
        viewModel.recordRecentSearch(trimmedQuery)
    }

    private func retry() {
        retryToken += 1
    }
}

#Preview {
    @Previewable @State var query = ""
    SearchView(query: $query)
}
