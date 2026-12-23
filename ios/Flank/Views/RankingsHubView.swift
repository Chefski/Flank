//
//  RankingsHubView.swift
//  Flank
//
//  The Rankings tab: team rankings and player stats on one screen, switched with big
//  Teams / Players words at the top.
//

import SwiftUI

enum RankingsBoard: String, CaseIterable, Identifiable {
    case teams
    case players

    var id: Self { self }

    var title: LocalizedStringKey {
        switch self {
        case .teams: "Teams"
        case .players: "Players"
        }
    }
}

/// Holds everything the two boards must not lose when they are switched: the stores, the
/// filters and the search. The boards themselves are rebuilt on every switch.
struct RankingsHubView: View {
    @State private var board: RankingsBoard = .teams

    @StateObject private var rankings = ShowRankings()
    @AppStorage("defaultRegion") private var defaultRegion = "na"
    @State private var region: String?
    @State private var teamsRetry = 0
    @State private var teamSearch = TeamSearch()
    @State private var seenPodium: [String] = []

    @StateObject private var stats = ShowStats()
    @State private var statsRegion = StatsRegion.all
    @State private var statsPeriod = StatsPeriod.month
    @State private var playersRetry = 0
    /// Player stats load the first time their board is picked (each load scrapes VLR.GG).
    @State private var hasShownPlayers = false
    @State private var openedPlayer: PlayerProfileLink?

    /// - Parameter scrollToTopTrigger: Unused: `ScreenScaffold` reads the same trigger
    ///   from the environment.
    init(scrollToTopTrigger: Int = 0) {}

    private var shownRegion: String { region ?? defaultRegion }

    var body: some View {
        TabNavigation(.rankings) {
            ScreenScaffold("Rankings", resetID: board) {
                DirectionalSwitcher(selection: board, order: RankingsBoard.allCases) { board in
                    switch board {
                    case .teams:
                        RankingsView(
                            rankings: rankings,
                            region: Binding(get: { shownRegion }, set: { region = $0 }),
                            search: $teamSearch,
                            seenPodium: $seenPodium,
                            retry: { teamsRetry += 1 }
                        )
                    case .players:
                        StatsView(
                            store: stats,
                            region: $statsRegion,
                            period: $statsPeriod,
                            retry: { playersRetry += 1 },
                            openProfile: { openedPlayer = $0 }
                        )
                    }
                }
            } pinned: {
                TextTabs(selection: $board, items: RankingsBoard.allCases.map { TabItem($0.title, value: $0) })
            }
            .scrollDismissesKeyboard(.immediately)
            .entranceScope()
            .refreshable {
                switch board {
                case .teams: await rankings.fetch(for: shownRegion)
                case .players: await fetchStats()
                }
            }
            .task(id: "\(shownRegion)-\(teamsRetry)") {
                await rankings.fetch(for: shownRegion)
            }
            .task(id: hasShownPlayers ? "\(statsRegion)|\(statsPeriod)|\(playersRetry)" : nil) {
                guard hasShownPlayers else { return }
                await fetchStats()
            }
            .navigationDestination(item: $openedPlayer) { player in
                PlayerProfileView(playerID: player.id, name: player.name)
            }
        }
        .onChange(of: board) { _, newBoard in
            if newBoard == .players { hasShownPlayers = true }
        }
        // Pinned on first use, so changing the default in Settings doesn't swap the list
        // someone is already looking at.
        .onAppear { region = region ?? defaultRegion }
    }

    private func fetchStats() async {
        await stats.fetch(for: statsRegion.rawValue, for: statsPeriod.rawValue)
    }
}

/// A player page to push once the tray that asked for it has closed.
struct PlayerProfileLink: Identifiable, Hashable {
    let id: Int
    let name: String
}

#Preview {
    RankingsHubView()
}
