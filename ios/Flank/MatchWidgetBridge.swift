//
//  MatchWidgetBridge.swift
//  Flank
//

import Foundation
import Synchronization
import WidgetKit

/// Copies what the widgets need into the App Group: favourite teams and the match lists the
/// app loads. Copies only, so the app's own data stays where it was.
enum MatchWidgetBridge {
    private static let hasNewMatches = Mutex(false)

    /// Called with the encoded favourites on every launch and whenever they change.
    static func saveFavorites(_ data: Data) {
        guard let defaults = FlankAppGroup.defaults else { return }
        #if DEBUG
        // Lets the widgets use the same local server as the app.
        defaults.set(UserDefaults.standard.string(forKey: FlankAPIHost.overrideKey), forKey: FlankAPIHost.overrideKey)
        #endif
        guard defaults.data(forKey: WidgetStore.favoritesKey) != data else { return }
        defaults.set(data, forKey: WidgetStore.favoritesKey)
        WidgetCenter.shared.reloadAllTimelines()
    }

    /// Called with every list `ListCache` saves; keeps the match lists widgets show.
    static func saveList(_ data: Data, key: String) {
        let prefix = "v3.matches."
        guard key.hasPrefix(prefix),
              let list = WidgetMatchList(rawValue: String(key.dropFirst(prefix.count))),
              let matches = try? WidgetMatchDecoder.savedList(data) else { return }
        if WidgetStore.shared.save(WidgetSnapshot(fetchedAt: .now, matches: matches), as: list) {
            hasNewMatches.withLock { $0 = true }
        }
    }

    /// Called when the app leaves the foreground, so live scores polled every 30 seconds
    /// cost one reload rather than one each.
    static func reloadIfMatchesChanged() {
        let changed = hasNewMatches.withLock { value in
            defer { value = false }
            return value
        }
        if changed { WidgetCenter.shared.reloadAllTimelines() }
    }
}
