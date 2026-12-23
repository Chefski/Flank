//
//  Tokens.swift
//  Flank
//
//  The visual language: colours, corner radii, spacing and motion. Screens and
//  components take every one of these from here instead of picking their own.
//

import SwiftUI
import UIKit

// MARK: - Colour

extension Color {
    /// The page itself: plain white, or true black in dark mode.
    static let canvas = Color(light: 0xFFFFFF, dark: 0x000000)
    /// Quiet fill for controls, tiles and grouped content sitting on the canvas.
    static let surface = Color(light: 0xF5F5F7, dark: 0x19191B)
    /// A step up from `surface`: pressed states, selected pills, tracks.
    static let surfaceStrong = Color(light: 0xE9E9ED, dark: 0x2A2A2D)
    /// What floats above the page: trays and the dock.
    static let raised = Color(light: 0xFFFFFF, dark: 0x1C1C1E)

    /// Titles, names and scores.
    static let ink = Color(light: 0x111113, dark: 0xFFFFFF)
    /// Supporting text. Passes 4.5:1 on `canvas` and `surface`.
    static let inkSoft = Color(light: 0x6B6B74, dark: 0x9C9CA5)
    /// Decoration only (dashes, idle icons): too faint for text anyone has to read.
    static let inkFaint = Color(light: 0xC3C3CB, dark: 0x4A4A50)
    /// Text and icons on an `ink` fill.
    static let onInk = Color(light: 0xFFFFFF, dark: 0x111113)

    /// Flank's orange, from the app icon. Used sparingly: favourites, "starting soon".
    static let brand = Color(light: 0xFF8A1F, dark: 0xFF9A3D)
    /// `brand` for small text, dark enough to read on the light canvas.
    static let brandText = Color(light: 0xB85300, dark: 0xFFA552)
    static let live = Color(light: 0xF5303D, dark: 0xFF4D58)
    static let positive = Color(light: 0x0C8340, dark: 0x3DD47A)
    static let negative = Color(light: 0xD42A36, dark: 0xFF6B74)
    static let sky = Color(light: 0x0A84FF, dark: 0x3D9BFF)

    init(light: UInt32, dark: UInt32) {
        self.init(uiColor: UIColor { traits in
            UIColor(rgb: traits.userInterfaceStyle == .dark ? dark : light)
        })
    }
}

private extension UIColor {
    convenience init(rgb: UInt32) {
        self.init(
            red: CGFloat((rgb >> 16) & 0xFF) / 255,
            green: CGFloat((rgb >> 8) & 0xFF) / 255,
            blue: CGFloat(rgb & 0xFF) / 255,
            alpha: 1
        )
    }
}

// MARK: - Shape and spacing

enum Radius {
    /// Small tiles and thumbnails.
    static let small: CGFloat = 14
    /// Grouped surfaces and stat tiles.
    static let medium: CGFloat = 22
    /// The match card and other heroes.
    static let large: CGFloat = 32
    /// Trays.
    static let tray: CGFloat = 38
}

enum Space {
    /// Distance from the screen edge to content.
    static let gutter: CGFloat = 20
    /// Between unrelated sections.
    static let section: CGFloat = 32
    /// Vertical padding inside a list row.
    static let row: CGFloat = 12
}

// MARK: - Motion

/// The app's springs. Things move because they went somewhere: pick the curve by what
/// is happening, not by how it looks.
enum Motion {
    /// A finger going down or up on something.
    static let press = Animation.spring(duration: 0.24, bounce: 0.2)
    /// Selection moving: tabs, pills, toggles.
    static let select = Animation.spring(duration: 0.34, bounce: 0.2)
    /// Layout changing size or place: trays, expanding rows, switching sections.
    static let move = Animation.spring(duration: 0.46, bounce: 0.14)
    /// Rare moments worth a smile: favouriting, a score changing.
    static let pop = Animation.spring(duration: 0.5, bounce: 0.42)
    /// Content fading in once it has loaded. Fast start, long settle.
    static let settle = Animation.timingCurve(0.22, 1, 0.36, 1, duration: 0.42)
    /// Something fading out of a place that something else is about to take. Shorter than
    /// the rest, so the two are never readable on top of each other.
    static let leave = Animation.easeOut(duration: 0.12)
    /// Stand-in for all of the above when Reduce Motion is on.
    static let reduced = Animation.easeOut(duration: 0.18)

    /// A list showing more or fewer of its rows, which use the `makingWay` transition. When
    /// it closes, the page holds still until the extra rows have gone: what is below can
    /// be a long way down, and would race up through them.
    static func resize(isExpanding: Bool) -> Animation {
        isExpanding ? move : move.delay(0.1)
    }

    /// `animation`, or a plain short fade when Reduce Motion is on.
    static func unless(_ reduceMotion: Bool, _ animation: Animation) -> Animation {
        reduceMotion ? reduced : animation
    }
}
