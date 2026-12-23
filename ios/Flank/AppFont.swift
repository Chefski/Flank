//
//  AppFont.swift
//  Flank
//

import SwiftUI
import UIKit

/// Allo Friendly, the app's typeface. See `Fonts/build_allo_friendly.py`.
///
/// The text styles below shadow SwiftUI's own, so `.font(.headline)` anywhere in the
/// app is Allo. Sizes match the system's defaults and still follow Dynamic Type.
/// `.system(size:)` stays available for emoji and symbols.
extension Font {
    static var largeTitle: Font { allo(34, relativeTo: .largeTitle) }
    static var title: Font { allo(28, relativeTo: .title) }
    static var title2: Font { allo(22, relativeTo: .title2) }
    static var title3: Font { allo(20, relativeTo: .title3) }
    static var headline: Font { allo(17, relativeTo: .headline).weight(.semibold) }
    static var body: Font { allo(17, relativeTo: .body) }
    static var callout: Font { allo(16, relativeTo: .callout) }
    static var subheadline: Font { allo(15, relativeTo: .subheadline) }
    static var footnote: Font { allo(13, relativeTo: .footnote) }
    static var caption: Font { allo(12, relativeTo: .caption) }
    static var caption2: Font { allo(11, relativeTo: .caption2) }

    /// For sizes that must not scale, or that a `@ScaledMetric` already scales.
    static func allo(fixedSize: CGFloat) -> Font {
        .custom(AppFont.regular, fixedSize: fixedSize)
    }

    private static func allo(_ size: CGFloat, relativeTo style: TextStyle) -> Font {
        .custom(AppFont.regular, size: size, relativeTo: style)
    }
}

enum AppFont {
    static let regular = "AlloFriendly-Regular"
    static let medium = "AlloFriendly-Medium"
    static let semibold = "AlloFriendly-SemiBold"
    static let bold = "AlloFriendly-Bold"

    /// Navigation titles, tab labels and segmented pickers are drawn by UIKit,
    /// which ignores SwiftUI's font environment. So are menus, but their font can't be
    /// set; offer choices in a tray (`Design/Tray.swift`) instead.
    @MainActor
    static func configureUIKitAppearance() {
        let navigationBar = UINavigationBar.appearance()
        navigationBar.largeTitleTextAttributes = scaledAttributes(bold, 34, .largeTitle)
        navigationBar.titleTextAttributes = scaledAttributes(semibold, 17, .headline)

        // Tab labels and segments don't scale with Dynamic Type in the system either.
        // Scaled segments would also keep their launch size when the setting changes.
        // Set on every layout: `UITabBarItem.appearance()` has no effect on the iOS 27 tab bar.
        let tabBar = UITabBarAppearance()
        for item in [tabBar.stackedLayoutAppearance, tabBar.inlineLayoutAppearance, tabBar.compactInlineLayoutAppearance] {
            item.normal.titleTextAttributes = fixedAttributes(medium, 10)
            item.selected.titleTextAttributes = fixedAttributes(semibold, 10)
        }
        UITabBar.appearance().standardAppearance = tabBar
        UITabBar.appearance().scrollEdgeAppearance = tabBar

        let segmentedControl = UISegmentedControl.appearance()
        segmentedControl.setTitleTextAttributes(fixedAttributes(medium, 13), for: .normal)
        segmentedControl.setTitleTextAttributes(fixedAttributes(semibold, 13), for: .selected)
    }

    private static func fixedAttributes(_ name: String, _ size: CGFloat) -> [NSAttributedString.Key: Any] {
        guard let font = UIFont(name: name, size: size) else { return [:] }
        return [.font: font]
    }

    private static func scaledAttributes(
        _ name: String,
        _ size: CGFloat,
        _ style: UIFont.TextStyle
    ) -> [NSAttributedString.Key: Any] {
        guard let font = UIFont(name: name, size: size) else { return [:] }
        return [.font: UIFontMetrics(forTextStyle: style).scaledFont(for: font)]
    }
}
