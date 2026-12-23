//
//  SpoilerSetting.swift
//  Flank
//
//  Built into both the app and the widget extension.
//

import Foundation

/// Whether results are hidden until someone asks for them. The app keeps the setting in its
/// own defaults and copies it to the App Group, where the widgets read it.
enum SpoilerSetting {
    static let key = "spoilerFree.enabled"
    /// The matches whose result was asked for.
    static let revealedKey = "spoilerFree.revealedMatches"

    /// What the widgets go by.
    static var isOnForWidgets: Bool {
        FlankAppGroup.defaults?.bool(forKey: key) ?? false
    }

    /// Whether a followed match keeps its score to itself. Someone who asked for its result
    /// in the app sees it here too. Hidden when the setting can't be read, as a score that
    /// is missing can be looked up but one that was seen can't be forgotten.
    static func hidesScore(ofMatch matchID: Int, in defaults: UserDefaults? = FlankAppGroup.defaults) -> Bool {
        guard let isOn = defaults?.object(forKey: key) as? Bool else { return true }
        guard isOn, let defaults else { return false }
        return (defaults.array(forKey: revealedKey) as? [Int])?.contains(matchID) != true
    }
}
