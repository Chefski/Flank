//
//  MatchCardColor.swift
//  Flank
//

import SwiftUI
import UIKit

/// Turns a logo's colours into a single one: recognisably the team's, vivid, and always dark
/// enough for white text. The match card has a hint of it, the glow and the podium more.
///
/// Works in OKLCH, where lightness, strength and hue can be changed one at a time without
/// a blue turning purple or a red turning brown.
enum MatchCardColor {
    /// For logos without a real colour. Lifted in dark mode, where the canvas is black.
    static let neutral = Color(light: 0x1C1C1F, dark: 0x29292D)

    /// White text on the card has at least this contrast; a little over the 4.5 asked for.
    static let minimumContrast = 4.6

    /// `nil` when the logo is black, white or grey.
    static func fill(from colors: LogoColors?) -> Color? {
        uiFill(from: colors).map(Color.init(uiColor:))
    }

    static func uiFill(from colors: LogoColors?) -> UIColor? {
        // Most used first, so a small accent only wins when nothing bigger has a colour.
        let candidates = [colors?.background, colors?.primary, colors?.secondary, colors?.detail]
        guard let source = candidates.lazy.compactMap({ $0 }).map(OKLCH.init).first(where: { $0.chroma > 0.045 }) else {
            return nil
        }
        var color = source
        color.hue = unmuddied(source.hue)
        color.chroma = max(source.chroma, 0.125)
        // Navy and maroon would pass as black on a big card.
        color.lightness = max(source.lightness, 0.42)
        while color.inGamut.contrastWithWhite < minimumContrast, color.lightness > 0.2 {
            color.lightness -= 0.005
        }
        return color.inGamut.uiColor
    }

    /// Yellow dark enough for white text is olive. Gold turns to copper instead, and
    /// yellow-green to a clean green.
    private static func unmuddied(_ hue: Double) -> Double {
        switch hue {
        case 62..<112: 52 + (hue - 62) * 0.2
        case 112..<142: 136 + (hue - 112) * 0.2
        default: hue
        }
    }

    private struct OKLCH {
        var lightness: Double
        var chroma: Double
        /// Degrees.
        var hue: Double

        init(_ color: UIColor) {
            var red: CGFloat = 0, green: CGFloat = 0, blue: CGFloat = 0, alpha: CGFloat = 0
            color.getRed(&red, green: &green, blue: &blue, alpha: &alpha)
            let r = Self.linear(red), g = Self.linear(green), b = Self.linear(blue)
            let l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
            let m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
            let s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
            let a = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s
            let bAxis = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s
            lightness = 0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s
            chroma = hypot(a, bAxis)
            let degrees = atan2(bAxis, a) * 180 / .pi
            hue = degrees < 0 ? degrees + 360 : degrees
        }

        /// The colour with just enough strength taken off to exist in sRGB.
        var inGamut: OKLCH {
            var color = self
            while color.chroma > 0, color.linearRGB.contains(where: { $0 < -0.0005 || $0 > 1.0005 }) {
                color.chroma = max(0, color.chroma - 0.004)
            }
            return color
        }

        var contrastWithWhite: Double {
            let rgb = linearRGB
            return 1.05 / (0.2126 * rgb[0] + 0.7152 * rgb[1] + 0.0722 * rgb[2] + 0.05)
        }

        var uiColor: UIColor {
            let rgb = linearRGB.map { value -> CGFloat in
                let value = min(max(value, 0), 1)
                return value <= 0.0031308 ? value * 12.92 : 1.055 * pow(value, 1 / 2.4) - 0.055
            }
            return UIColor(red: rgb[0], green: rgb[1], blue: rgb[2], alpha: 1)
        }

        private var linearRGB: [Double] {
            let a = chroma * cos(hue * .pi / 180)
            let b = chroma * sin(hue * .pi / 180)
            let l = pow(lightness + 0.3963377774 * a + 0.2158037573 * b, 3)
            let m = pow(lightness - 0.1055613458 * a - 0.0638541728 * b, 3)
            let s = pow(lightness - 0.0894841775 * a - 1.2914855480 * b, 3)
            return [
                4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
                -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
                -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s
            ]
        }

        private static func linear(_ value: CGFloat) -> Double {
            value <= 0.04045 ? value / 12.92 : pow((value + 0.055) / 1.055, 2.4)
        }
    }
}
