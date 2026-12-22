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
        Analytics.configure()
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
        }
        .onChange(of: scenePhase, initial: true) { _, phase in
            guard phase == .active else { return }
            Task { await MatchReminderScheduler.shared.reconcile() }
        }
    }
}
