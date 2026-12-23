//
//  RankingsView.swift
//  Flank
//
//  Created by Patryk Radziszewski on 23/04/2024.
//

import SwiftUI

/// What is typed in the Teams board's search field, and whether the field is out.
struct TeamSearch: Equatable {
    var isActive = false
    var text = ""
}

/// The Teams board of the Rankings tab: a podium for the best three of a region, then
/// everyone else. `RankingsHubView` owns its data and puts it in a scroll view.
struct RankingsView: View {
    @ObservedObject var rankings: ShowRankings
    @Binding var region: String
    @Binding var search: TeamSearch
    /// The podium that has already sprung up; see `RankingsPodium`.
    @Binding var seenPodium: [String]
    let retry: () -> Void

    @State private var isChoosingRegion = false
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            RankingsFilterBar(
                region: RankingsRegion.named(region),
                search: $search,
                chooseRegion: { isChoosingRegion = true }
            )
            content
        }
        .padding(.horizontal, Space.gutter)
        .flankTray(isPresented: $isChoosingRegion, title: "Region") {
            RankingsRegionOptions(selection: $region)
        }
    }

    @ViewBuilder
    private var content: some View {
        if rankings.rankings.isEmpty {
            switch rankings.state {
            case .idle, .loading:
                podium(nil)
                SkeletonRows(count: 6)
            case .failed(let message, let retryable):
                FailureState(title: "Rankings unavailable", message: message, retryable: retryable, retry: retry)
            case .empty, .loaded, .showingSaved:
                EmptyState(
                    .trophy,
                    title: "No rankings for this region",
                    message: "VLR.GG didn’t return any ranked teams."
                )
            }
        } else {
            if case .showingSaved(let message, let isOffline) = rankings.state {
                SavedDataNotice(
                    offlineText: "Offline — showing saved rankings",
                    failedText: "Couldn’t refresh — showing saved rankings",
                    message: message,
                    isOffline: isOffline
                )
                .padding(.vertical, 8)
            }
            if let query {
                let matches = rankings.rankings.filter {
                    $0.team.range(of: query, options: [.caseInsensitive, .diacriticInsensitive]) != nil
                }
                if matches.isEmpty {
                    EmptyState(.magnifier, title: "No team called “\(query)” here", message: "Try another region.")
                } else {
                    rows(matches, list: "search")
                        .padding(.top, 8)
                }
            } else {
                podium(Array(rankings.rankings.prefix(3)))
                rows(hasPodium ? Array(rankings.rankings.dropFirst(3)) : rankings.rankings, list: region)
            }
        }
    }

    /// Three columns of names don't survive the largest text sizes; plain rows do.
    private var hasPodium: Bool { !dynamicTypeSize.isAccessibilitySize }

    @ViewBuilder
    private func podium(_ teams: [Rankings]?) -> some View {
        if hasPodium {
            RankingsPodium(teams: teams, seen: $seenPodium)
                .padding(.top, 20)
                .padding(.bottom, 12)
        }
    }

    private func rows(_ teams: [Rankings], list: String) -> some View {
        LazyVStack(spacing: 0) {
            ForEach(Array(teams.enumerated()), id: \.element.rowID) { index, team in
                RankingsTab(team: team)
                    .appearIn(index: index, list: list)
            }
        }
    }

    private var query: String? {
        search.isActive ? search.text.nilIfBlank : nil
    }
}

#Preview {
    @Previewable @State var region = "na"
    @Previewable @State var search = TeamSearch()
    @Previewable @State var seen: [String] = []
    @Previewable @StateObject var rankings = ShowRankings()
    NavigationStack {
        ScrollView {
            RankingsView(rankings: rankings, region: $region, search: $search, seenPodium: $seen, retry: {})
        }
        .task(id: region) { await rankings.fetch(for: region) }
    }
}
