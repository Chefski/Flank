//
//  ReviewPrompt.swift
//  Flank
//

import Foundation
import Observation

/// Decides when to ask for an App Store rating: once per version, and only from people who
/// keep coming back to read matches. iOS has the last word on whether the prompt appears.
@MainActor
@Observable
final class ReviewPrompt {
    static let shared = ReviewPrompt()

    /// Matches read, and the different days they were read on, before asking.
    static let matchesNeeded = 5
    static let daysNeeded = 3

    private enum Key {
        static let matches = "reviewPrompt.matches"
        static let days = "reviewPrompt.days"
        static let lastDay = "reviewPrompt.lastDay"
        static let askedVersion = "reviewPrompt.askedVersion"
    }

    /// Whether to ask now. Call `didAsk()` when doing so.
    private(set) var isDue = false

    @ObservationIgnored private let defaults: UserDefaults
    @ObservationIgnored private let version: String
    @ObservationIgnored private let calendar: Calendar
    @ObservationIgnored private let now: () -> Date

    init(
        defaults: UserDefaults = .standard,
        version: String = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "",
        calendar: Calendar = .current,
        now: @escaping () -> Date = { .now }
    ) {
        self.defaults = defaults
        self.version = version
        self.calendar = calendar
        self.now = now
    }

    /// Call when someone leaves a match that had loaded.
    func matchRead() {
        guard defaults.string(forKey: Key.askedVersion) != version else { return }

        let matches = defaults.integer(forKey: Key.matches) + 1
        defaults.set(matches, forKey: Key.matches)

        let today = calendar.startOfDay(for: now())
        var days = defaults.integer(forKey: Key.days)
        if defaults.object(forKey: Key.lastDay) as? Date != today {
            days += 1
            defaults.set(days, forKey: Key.days)
            defaults.set(today, forKey: Key.lastDay)
        }

        if matches >= Self.matchesNeeded, days >= Self.daysNeeded { isDue = true }
    }

    /// Starts counting again for the next version.
    func didAsk() {
        isDue = false
        defaults.set(version, forKey: Key.askedVersion)
        defaults.removeObject(forKey: Key.matches)
        defaults.removeObject(forKey: Key.days)
        defaults.removeObject(forKey: Key.lastDay)
    }
}
