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
    /// which ignores SwiftUI's font environment.
    @MainActor
    static func configureUIKitAppearance() {
        let navigationBar = UINavigationBar.appearance()
        navigationBar.largeTitleTextAttributes = attributes(bold, 34, .largeTitle)
        navigationBar.titleTextAttributes = attributes(semibold, 17, .headline)

        // Tab labels don't scale with Dynamic Type in the system either.
        if let tabFont = UIFont(name: medium, size: 10) {
            UITabBarItem.appearance().setTitleTextAttributes([.font: tabFont], for: .normal)
        }

        let segmentedControl = UISegmentedControl.appearance()
        segmentedControl.setTitleTextAttributes(attributes(medium, 13, .footnote), for: .normal)
        segmentedControl.setTitleTextAttributes(attributes(semibold, 13, .footnote), for: .selected)
    }

    private static func attributes(
        _ name: String,
        _ size: CGFloat,
        _ style: UIFont.TextStyle
    ) -> [NSAttributedString.Key: Any] {
        guard let font = UIFont(name: name, size: size) else { return [:] }
        return [.font: UIFontMetrics(forTextStyle: style).scaledFont(for: font)]
    }
}
