//
//  FlankApp.swift
//  Flank
//
//  Created by Patryk Radziszewski on 22/04/2024.
//

import SwiftUI

@main
struct FlankApp: App {
    @Environment(\.scenePhase) private var scenePhase

    init() {
        AppFont.configureUIKitAppearance()
        MatchReminderScheduler.shared.configure()
        MatchActivityController.shared.configure()
    }

    var body: some Scene {
        WindowGroup {
            root
                .font(.body)
                // Favourites can change here or sync in from iCloud.
                .onChange(of: FavoriteTeamsStore.shared.ids) {
                    Task { await MatchReminderScheduler.shared.reconcile() }
                }
                .onOpenURL { url in
                    guard let matchID = MatchLink.matchID(from: url) else { return }
                    MatchRouter.shared.open(matchID: matchID)
                }
        }
        .onChange(of: scenePhase, initial: true) { _, phase in
            guard phase == .active else {
                MatchWidgetBridge.reloadIfListsChanged()
                return
            }
            Task { await MatchReminderScheduler.shared.reconcile() }
            Task { await MatchActivityController.shared.refresh() }
        }
    }

    @ViewBuilder
    private var root: some View {
        #if DEBUG
        if let page = DesignGallery.requestedPage {
            DesignGallery(page: page)
        } else {
            ContentView()
        }
        #else
        ContentView()
        #endif
    }
}
