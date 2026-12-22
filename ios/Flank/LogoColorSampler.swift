//
//  LogoColorSampler.swift
//  Flank
//

import ImageIO
import SwiftUI

/// The dominant colours of a logo: the one it uses most, then up to three that stand
/// out against it.
struct LogoColors: Sendable, Equatable {
    let background: UIColor?
    let primary: UIColor?
    let secondary: UIColor?
    let detail: UIColor?
}

/// Extracts colours and tone from team and event logos for card and hero tints.
///
/// Each logo is downloaded and analysed once per launch: results are kept in memory,
/// and concurrent requests for the same logo share one download. The download goes
/// through `URLSession.shared`, so it can reuse the response `AsyncImage` already cached.
@MainActor
enum LogoColorSampler {
    private static var cache: [URL: LogoAnalysis] = [:]
    private static var inFlight: [URL: Task<LogoAnalysis?, Never>] = [:]

    /// Colours already sampled for `logo`, without any network or image work.
    static func cachedColors(for logo: String?) -> LogoColors? {
        cachedAnalysis(for: logo)?.colors
    }

    /// Colours for `logo`, or `nil` when there is no logo or it couldn't be loaded.
    static func colors(for logo: String?) async -> LogoColors? {
        await analysis(for: logo)?.colors
    }

    /// Tone already measured for `logo`, without any network or image work.
    static func cachedTone(for logo: String?) -> LogoTone? {
        cachedAnalysis(for: logo)?.tone
    }

    /// Whether `logo` is a near-black or near-white mark that disappears on a surface
    /// of the same tone. `nil` when there is no logo or it couldn't be loaded.
    static func tone(for logo: String?) async -> LogoTone? {
        await analysis(for: logo)?.tone
    }

    private static func cachedAnalysis(for logo: String?) -> LogoAnalysis? {
        VLRAPI.imageURL(from: logo).flatMap { cache[$0] }
    }

    private static func analysis(for logo: String?) async -> LogoAnalysis? {
        guard let url = VLRAPI.imageURL(from: logo) else { return nil }
        if let cached = cache[url] { return cached }
        if let existing = inFlight[url] { return await existing.value }

        let task = Task { () -> LogoAnalysis? in
            defer { inFlight[url] = nil }
            guard let data = await download(url) else { return nil }
            let analysis = await Task.detached(priority: .utility) { LogoAnalysis(data: data) }.value
            if let analysis {
                cache[url] = analysis
            }
            return analysis
        }
        inFlight[url] = task
        return await task.value
    }

    private static func download(_ url: URL) async -> Data? {
        guard let (data, response) = try? await URLSession.shared.data(from: url),
              let response = response as? HTTPURLResponse,
              (200...299).contains(response.statusCode) else {
            return nil
        }
        return data
    }
}

/// Everything the app reads from a logo's pixels, computed from one small bitmap.
struct LogoAnalysis: Sendable, Equatable {
    /// `nil` when the image has no visible pixels.
    let colors: LogoColors?
    let tone: LogoTone

    /// VLR.GG serves most logos at 200 px, so they are read at their own size and only
    /// larger ones are scaled down.
    private static let maxPixelSize = 200
    /// Tone is judged on a much smaller copy, which averages out fine detail.
    private static let toneSide = 32

    /// Decodes and measures an image file, or returns `nil` when `data` isn't one.
    /// Slow enough to keep off the main actor.
    init?(data: Data) {
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: Self.maxPixelSize
        ]
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              let image = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary),
              let pixels = Self.rgbaPixels(of: image, width: image.width, height: image.height),
              let tonePixels = Self.rgbaPixels(of: image, width: Self.toneSide, height: Self.toneSide) else {
            return nil
        }
        colors = LogoPalette.colors(in: pixels)
        tone = LogoTone.measure(tonePixels)
    }

    /// The image drawn at the given size, as premultiplied RGBA bytes.
    private static func rgbaPixels(of image: CGImage, width: Int, height: Int) -> [UInt8]? {
        guard width > 0, height > 0, let colorSpace = CGColorSpace(name: CGColorSpace.sRGB) else { return nil }
        var pixels = [UInt8](repeating: 0, count: width * height * 4)
        let drawn = pixels.withUnsafeMutableBytes { buffer -> Bool in
            guard let context = CGContext(
                data: buffer.baseAddress,
                width: width,
                height: height,
                bitsPerComponent: 8,
                bytesPerRow: width * 4,
                space: colorSpace,
                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
            ) else { return false }
            context.interpolationQuality = .medium
            context.draw(image, in: CGRect(x: 0, y: 0, width: width, height: height))
            return true
        }
        return drawn ? pixels : nil
    }
}

/// Picks a logo's dominant colours. Follows the selection rules of the UIImageColors
/// package the app used before, so card tints keep their look.
private enum LogoPalette {
    static func colors(in pixels: [UInt8]) -> LogoColors? {
        var counts: [RGB: Int] = [:]
        // Premultiplied values are used as they are, like UIImageColors did.
        for index in stride(from: 0, to: pixels.count, by: 4) where pixels[index + 3] >= 127 {
            let color = RGB(red: pixels[index], green: pixels[index + 1], blue: pixels[index + 2])
            counts[color, default: 0] += 1
        }

        guard let background = background(from: counts) else { return nil }
        var accents = accents(from: counts, on: background)
        let filler = background.isDark ? RGB(red: 255, green: 255, blue: 255) : RGB(red: 0, green: 0, blue: 0)
        while accents.count < 3 { accents.append(filler) }
        return LogoColors(
            background: background.uiColor,
            primary: accents[0].uiColor,
            secondary: accents[1].uiColor,
            detail: accents[2].uiColor
        )
    }

    /// The most common colour, passing over black and white for a real colour that
    /// covers at least 30% as many pixels.
    private static func background(from counts: [RGB: Int]) -> RGB? {
        let ranked = counts.sorted { ($0.value, $0.key.packed) > ($1.value, $1.key.packed) }
        guard let top = ranked.first else { return nil }
        guard top.key.isBlackOrWhite else { return top.key }
        return ranked
            .prefix { Double($0.value) > Double(top.value) * 0.3 }
            .first { !$0.key.isBlackOrWhite }?.key ?? top.key
    }

    /// Up to three colours that contrast with `background` and differ from each other,
    /// most common first. Greys are tinted slightly and rank after real colours.
    private static func accents(from counts: [RGB: Int], on background: RGB) -> [RGB] {
        let candidates = counts
            .map { color, count in
                let accent = color.withMinimumSaturation(0.15)
                return (color: accent, matches: counts[accent] ?? 0, count: count)
            }
            .filter { $0.color.isDark != background.isDark && $0.color.contrasts(with: background) }
            .sorted { ($0.matches, $0.count, $0.color.packed) > ($1.matches, $1.count, $1.color.packed) }

        var accents: [RGB] = []
        for candidate in candidates where accents.allSatisfy({ $0.isDistinct(from: candidate.color) }) {
            accents.append(candidate.color)
            if accents.count == 3 { break }
        }
        return accents
    }

    struct RGB: Hashable {
        let red: UInt8
        let green: UInt8
        let blue: UInt8

        /// Breaks ties, so a logo gets the same colours on every launch.
        var packed: Int { Int(red) << 16 | Int(green) << 8 | Int(blue) }

        var uiColor: UIColor {
            UIColor(red: CGFloat(red) / 255, green: CGFloat(green) / 255, blue: CGFloat(blue) / 255, alpha: 1)
        }

        private var luminance: Double {
            0.2126 * Double(red) + 0.7152 * Double(green) + 0.0722 * Double(blue)
        }

        var isDark: Bool { luminance < 127.5 }

        var isBlackOrWhite: Bool {
            min(red, green, blue) > 232 || max(red, green, blue) < 23
        }

        private var isGray: Bool {
            abs(Int(red) - Int(green)) < 8 && abs(Int(red) - Int(blue)) < 8
        }

        func contrasts(with other: RGB) -> Bool {
            let first = luminance + 12.75
            let second = other.luminance + 12.75
            return max(first, second) / min(first, second) > 1.6
        }

        func isDistinct(from other: RGB) -> Bool {
            let difference = max(
                abs(Int(red) - Int(other.red)),
                abs(Int(green) - Int(other.green)),
                abs(Int(blue) - Int(other.blue))
            )
            return difference > 63 && !(isGray && other.isGray)
        }

        /// The colour with its HSV saturation raised to `minimum`; greys turn faintly red.
        func withMinimumSaturation(_ minimum: Double) -> RGB {
            let highest = Double(max(red, green, blue))
            let lowest = Double(min(red, green, blue))
            guard highest > 0, (highest - lowest) / highest < minimum else { return self }
            let floor = highest * (1 - minimum)
            guard highest > lowest else {
                return RGB(red: red, green: UInt8(floor), blue: UInt8(floor))
            }
            // Keeps the hue: stretches the channels so the lowest one lands on `floor`.
            func stretched(_ channel: UInt8) -> UInt8 {
                UInt8(floor + (Double(channel) - lowest) / (highest - lowest) * (highest - floor))
            }
            return RGB(red: stretched(red), green: stretched(green), blue: stretched(blue))
        }
    }
}

/// How a logo's visible pixels read against a plain surface.
enum LogoTone: Sendable, Equatable {
    /// Black or dark grey with no real colour, like the EMEA "X": inverted on dark surfaces.
    case darkMonochrome
    /// Mostly dark but with some colour: set on a light plate on dark surfaces.
    case darkColored
    /// White or light grey with no real colour: inverted on light surfaces.
    case lightMonochrome
    /// Reads fine on either surface.
    case balanced

    /// Measures the opaque pixels among a logo's premultiplied RGBA bytes.
    fileprivate static func measure(_ pixels: [UInt8]) -> LogoTone {
        var opaque = 0
        var dark = 0
        var light = 0
        var saturationSum: Double = 0
        for index in stride(from: 0, to: pixels.count, by: 4) {
            let alpha = Double(pixels[index + 3]) / 255
            guard alpha > 0.5 else { continue }
            // Un-premultiply so anti-aliased edges don't read as dark.
            let red = Double(pixels[index]) / 255 / alpha
            let green = Double(pixels[index + 1]) / 255 / alpha
            let blue = Double(pixels[index + 2]) / 255 / alpha
            let maxComponent = max(red, green, blue)
            let minComponent = min(red, green, blue)
            let luminance = 0.2126 * red + 0.7152 * green + 0.0722 * blue
            opaque += 1
            saturationSum += maxComponent > 0 ? (maxComponent - minComponent) / maxComponent : 0
            if luminance < 0.28 { dark += 1 }
            if luminance > 0.85 { light += 1 }
        }

        // A logo on an opaque square (most JPEGs) already carries its own contrast.
        guard opaque > 0, Double(opaque) < Double(pixels.count / 4) * 0.92 else { return .balanced }
        let darkShare = Double(dark) / Double(opaque)
        let lightShare = Double(light) / Double(opaque)
        let meanSaturation = saturationSum / Double(opaque)

        if darkShare > 0.6 {
            return meanSaturation < 0.12 ? .darkMonochrome : .darkColored
        }
        if lightShare > 0.75, meanSaturation < 0.1 {
            return .lightMonochrome
        }
        return .balanced
    }
}

extension View {
    /// Keeps a logo legible on the current surface: a near-black mark is inverted (or
    /// set on a light plate when it has colour) in dark appearance, and a near-white
    /// mark is inverted in light appearance. Measured once per logo URL and cached.
    func logoContrast(for logo: String?) -> some View {
        modifier(LogoContrastModifier(logo: logo))
    }
}

private struct LogoContrastModifier: ViewModifier {
    let logo: String?

    @Environment(\.colorScheme) private var colorScheme
    /// The last measurement and the logo it belongs to. SwiftUI keeps `@State` when
    /// `logo` changes (a light/dark variant swap, a hydrated logo), so a tone is only
    /// used for the logo it was measured on, never carried over to the next one.
    @State private var measured: Measured?

    private struct Measured: Equatable {
        let logo: String?
        let tone: LogoTone?
    }

    private var tone: LogoTone? {
        LogoColorSampler.cachedTone(for: logo) ?? (measured?.logo == logo ? measured?.tone : nil)
    }

    func body(content: Content) -> some View {
        treated(content)
            .task(id: logo) {
                let logo = logo
                let tone = await LogoColorSampler.tone(for: logo)
                guard !Task.isCancelled else { return }
                measured = Measured(logo: logo, tone: tone)
            }
    }

    @ViewBuilder
    private func treated(_ content: Content) -> some View {
        switch (colorScheme, tone) {
        case (.dark, .darkMonochrome), (.light, .lightMonochrome):
            content.colorInvert()
        case (.dark, .darkColored):
            content
                .padding(2)
                .background(.white.opacity(0.92), in: .rect(cornerRadius: 6, style: .continuous))
        default:
            content
        }
    }
}
