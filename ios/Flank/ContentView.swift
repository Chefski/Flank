//
//  ContentView.swift
//  Flank
//
//  Created by Patryk Radziszewski on 22/04/2024.
//

import SwiftUI

struct ContentView: View {
    @State private var selectedTab: PrimaryTab = .matches
    @State private var rankingsScrollToTopTrigger = 0
    @State private var matchesPath: [MatchRoute] = []

    private var router: MatchRouter { .shared }

    // Not named `Tab`, which would shadow SwiftUI's `Tab` used below.
    enum PrimaryTab: Hashable {
        case matches
        case events
        /// Team rankings and player stats, switched inside the tab.
        case rankings
        case news
        case search
    }

    var body: some View {
        TabView(selection: tabSelection) {
            Tab("Matches", systemImage: "gamecontroller.fill", value: PrimaryTab.matches) {
                HomeView(path: $matchesPath)
            }
            Tab("Events", systemImage: "trophy.fill", value: PrimaryTab.events) {
                EventsView()
            }
            Tab("Rankings", systemImage: "medal.fill", value: PrimaryTab.rankings) {
                RankingsHubView(scrollToTopTrigger: rankingsScrollToTopTrigger)
            }
            Tab("News", systemImage: "newspaper.fill", value: PrimaryTab.news) {
                NewsView()
            }
            Tab(value: PrimaryTab.search, role: .search) {
                SearchView()
            }
        }
        // Selecting the search-role tab activates the field in `SearchView`, so iOS 26
        // shows Search as its own button beside the tab bar that expands into the
        // bottom search field.
        .tabViewSearchActivation(.searchTabSelection)
        .tint(.primary)
        // `initial` covers a route requested before this view existed (a cold launch).
        .onChange(of: router.pending, initial: true) {
            guard let route = router.take() else { return }
            MatchRouter.dismissPresentedScreens()
            if selectedTab != .matches {
                tabSelection.wrappedValue = .matches
            }
            matchesPath = [route]
        }
    }

    private var tabSelection: Binding<PrimaryTab> {
        Binding(
            get: { selectedTab },
            set: { newTab in
                guard newTab != selectedTab else {
                    if newTab == .rankings {
                        rankingsScrollToTopTrigger += 1
                    }
                    return
                }
                if newTab == .rankings {
                    rankingsScrollToTopTrigger += 1
                }
                selectedTab = newTab
            }
        )
    }
}

#Preview {
    ContentView()
}
