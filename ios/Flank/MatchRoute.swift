//
//  MatchRoute.swift
//  Flank
//

import Observation
import UIKit

/// A match to open from outside the app's own lists, such as a tapped reminder.
struct MatchRoute: Hashable, Sendable {
    let matchID: Int
    /// Tells repeat requests for one match apart, so each brings it back on screen.
    private let requestID = UUID()

    init(matchID: Int) {
        self.matchID = matchID
    }
}

/// Opens matches on the Matches tab from anywhere, including before the UI exists.
///
/// Call `open(matchID:)`; `ContentView` takes the route and shows it.
@MainActor
@Observable
final class MatchRouter {
    static let shared = MatchRouter()

    /// Kept until `ContentView` takes it, so a tap that launches the app isn't lost.
    private(set) var pending: MatchRoute?

    func open(matchID: Int) {
        pending = MatchRoute(matchID: matchID)
    }

    func take() -> MatchRoute? {
        defer { pending = nil }
        return pending
    }

    /// Closes any open sheet, which would otherwise cover the match.
    static func dismissPresentedScreens() {
        for case let scene as UIWindowScene in UIApplication.shared.connectedScenes {
            for window in scene.windows where window.rootViewController?.presentedViewController != nil {
                window.rootViewController?.dismiss(animated: false)
            }
        }
    }
}
