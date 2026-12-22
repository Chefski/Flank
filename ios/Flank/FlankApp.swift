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
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
                .font(.body)
                // Favourites can change here or sync in from iCloud.
                .onChange(of: FavoriteTeamsStore.shared.ids) {
                    Task { await MatchReminderScheduler.shared.reconcile() }
                }
                .onOpenURL { url in
                    guard let matchID = MatchLink.matchID(from: url) else { return }
                    MatchRouter.shared.open(matchID: matchID, source: "widget")
                }
        }
        .onChange(of: scenePhase, initial: true) { _, phase in
            guard phase == .active else {
                MatchWidgetBridge.reloadIfMatchesChanged()
                return
            }
            Task { await MatchReminderScheduler.shared.reconcile() }
        }
    }
}
