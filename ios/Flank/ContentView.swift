//
//  ContentView.swift
//  Flank
//
//  Created by Patryk Radziszewski on 22/04/2024.
//

import StoreKit
import SwiftUI

struct ContentView: View {
    @State private var selectedTab: FlankTab = .matches
    @State private var scrollToTopTriggers: [FlankTab: Int] = [:]
    @State private var searchQuery = ""
    @State private var matchesPath: [MatchRoute] = []
    @State private var matchListRequests = 0
    @Environment(\.requestReview) private var requestReview
    @Environment(\.scenePhase) private var scenePhase

    private var router: MatchRouter { .shared }

    var body: some View {
        DockTabView(selection: tabSelection, scrollToTopTriggers: scrollToTopTriggers) { tab in
            switch tab {
            case .matches: HomeView(path: $matchesPath).id(matchListRequests)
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
        .onOpenURL { url in
            guard MatchLink.isMatchList(url) else { return }
            MatchRouter.dismissPresentedScreens()
            selectedTab = .matches
            matchesPath = []
            // Rows push their match without the path, so only a new view closes it.
            matchListRequests += 1
        }
        .task(id: ReviewPrompt.shared.isDue && scenePhase == .active) {
            guard ReviewPrompt.shared.isDue, scenePhase == .active else { return }
            // Lets the screen settle after leaving the match. Leaving the app meanwhile
            // cancels this, so it asks on the way back instead of where no one sees it.
            do { try await Task.sleep(for: .seconds(1)) } catch { return }
            ReviewPrompt.shared.didAsk()
            requestReview()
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
