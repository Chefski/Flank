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
    @State private var hasTrackedInitialTab = false
    @State private var searchQuery = ""
    @State private var isSearchPresented = false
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
                SearchView(query: $searchQuery)
            }
        }
        // Search lives on the TabView, and selecting the search-role tab activates it,
        // so iOS 26 shows Search as its own button beside the tab bar that expands
        // into the bottom search field. Without `.searchTabSelection` it renders as
        // an ordinary fifth tab.
        .searchable(text: $searchQuery, isPresented: $isSearchPresented, prompt: "Teams, players, events")
        .textInputAutocapitalization(.never)
        .autocorrectionDisabled()
        .tabViewSearchActivation(.searchTabSelection)
        .tint(.primary)
        .onAppear {
            guard !hasTrackedInitialTab else { return }
            hasTrackedInitialTab = true
            Analytics.track(.primaryTabViewed(tab: selectedTab.analyticsName))
        }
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
                // The search field belongs to the whole TabView; without this an
                // active search (and its keyboard) follows the user to other tabs.
                if selectedTab == .search {
                    isSearchPresented = false
                }
                selectedTab = newTab
                Analytics.track(.primaryTabViewed(tab: newTab.analyticsName))
            }
        )
    }
}

private extension ContentView.PrimaryTab {
    var analyticsName: String {
        switch self {
        case .matches: "matches"
        case .events: "events"
        case .rankings: "rankings"
        case .news: "news"
        case .search: "search"
        }
    }
}

#Preview {
    ContentView()
}
