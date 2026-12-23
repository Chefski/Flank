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
    private static let hasNewLists = Mutex(false)
    /// `V3MatchListStore` saves its lists under this and the query's name.
    private static let keyPrefix = "v3.matches."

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

    /// Called with the setting on every launch and whenever it changes, or another match's
    /// result is asked for.
    @MainActor
    static func saveSpoilerSetting(_ isOn: Bool, revealedMatches: [Int]) {
        guard let defaults = FlankAppGroup.defaults else { return }
        // Also while nothing was saved yet: Live Activities hide the score until they know.
        let isSwitched = defaults.object(forKey: SpoilerSetting.key) as? Bool != isOn
        let isRevealed = defaults.array(forKey: SpoilerSetting.revealedKey) as? [Int] ?? [] != revealedMatches
        guard isSwitched || isRevealed else { return }
        // The matches first, so nobody reads "on" along with those from the time before.
        defaults.set(revealedMatches, forKey: SpoilerSetting.revealedKey)
        defaults.set(isOn, forKey: SpoilerSetting.key)
        // Widgets hide every score or none; only Live Activities go by the match.
        if isSwitched { WidgetCenter.shared.reloadAllTimelines() }
        Task { await MatchActivityController.shared.redraw() }
    }

    /// Copies the upcoming matches saved before the widgets existed, with the time they were
    /// saved. Not live scores: older versions didn't record when the API repeated an old
    /// answer, so those could be hours older than their file.
    static func seedUpcoming(from cache: ListCache, into store: WidgetStore = .shared) {
        guard store.directory != nil, store.snapshot(.upcoming) == nil,
              let saved = cache.savedData(forKey: keyPrefix + WidgetMatchList.upcoming.rawValue),
              let matches = try? WidgetMatchDecoder.savedList(saved.data) else { return }
        store.save(WidgetSnapshot(fetchedAt: saved.savedAt, matches: matches), as: .upcoming)
    }

    /// Called with every list `ListCache` saves; keeps the match lists widgets show.
    static func saveList(_ data: Data, key: String) {
        guard key.hasPrefix(keyPrefix),
              let list = WidgetMatchList(rawValue: String(key.dropFirst(keyPrefix.count))),
              let matches = try? WidgetMatchDecoder.savedList(data) else { return }
        if WidgetStore.shared.save(WidgetSnapshot(fetchedAt: .now, matches: matches), as: list) {
            hasNewLists.withLock { $0 = true }
        }
    }

    /// Called when the app leaves the foreground, so live scores polled every 30 seconds
    /// cost one reload rather than one each. Unchanged matches count too: the widgets show
    /// when their data was updated.
    static func reloadIfListsChanged() {
        let changed = hasNewLists.withLock { value in
            defer { value = false }
            return value
        }
        if changed { WidgetCenter.shared.reloadAllTimelines() }
    }
}
