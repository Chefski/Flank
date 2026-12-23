//
//  ContentView.swift
//  Flank
//
//  Created by Patryk Radziszewski on 22/04/2024.
//

import SwiftUI

struct ContentView: View {
    @State private var selectedTab: FlankTab = .matches
    @State private var scrollToTopTriggers: [FlankTab: Int] = [:]
    @State private var searchQuery = ""
    @State private var matchesPath: [MatchRoute] = []

    private var router: MatchRouter { .shared }

    var body: some View {
        DockTabView(selection: tabSelection, scrollToTopTriggers: scrollToTopTriggers) { tab in
            switch tab {
            case .matches: HomeView(path: $matchesPath)
            case .events: EventsView()
            case .rankings: RankingsHubView(scrollToTopTrigger: scrollToTopTriggers[.rankings, default: 0])
            case .news: NewsView()
            case .search: SearchView(query: $searchQuery)
            }
        }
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

    private var tabSelection: Binding<FlankTab> {
        Binding(
            get: { selectedTab },
            set: { newTab in
                // Tapping the current tab scrolls it to the top. Rankings also starts
                // from the top whenever it is opened.
                if newTab == selectedTab || newTab == .rankings {
                    scrollToTopTriggers[newTab, default: 0] += 1
                }
                selectedTab = newTab
            }
        )
    }
}

#Preview {
    ContentView()
}
