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

    /// What the widgets go by.
    static var isOnForWidgets: Bool {
        FlankAppGroup.defaults?.bool(forKey: key) ?? false
    }
}
