//
//  LogoColorSampler.swift
//  Flank
//

import SwiftUI
import UIImageColors

/// The colours UIImageColors finds in a logo, as a `Sendable` value.
struct LogoColors: Sendable, Equatable {
    let background: UIColor?
    let primary: UIColor?
    let secondary: UIColor?
    let detail: UIColor?

    fileprivate init(_ colors: UIImageColors) {
        background = colors.background
        primary = colors.primary
        secondary = colors.secondary
        detail = colors.detail
    }
}

/// Extracts colours from team and event logos for card and hero tints.
///
/// Each logo is downloaded and analysed once per launch: results are kept in memory,
/// and concurrent requests for the same logo share one download. The download goes
/// through `URLSession.shared`, so it can reuse the response `AsyncImage` already cached.
@MainActor
enum LogoColorSampler {
    private static var cache: [URL: LogoColors] = [:]
    private static var inFlight: [URL: Task<LogoColors?, Never>] = [:]

    /// Colours already sampled for `logo`, without any network or image work.
    static func cachedColors(for logo: String?) -> LogoColors? {
        VLRAPI.imageURL(from: logo).flatMap { cache[$0] }
    }

    /// Colours for `logo`, or `nil` when there is no logo or it couldn't be loaded.
    static func colors(for logo: String?) async -> LogoColors? {
        guard let url = VLRAPI.imageURL(from: logo) else { return nil }
        if let cached = cache[url] { return cached }

        let task: Task<LogoColors?, Never>
        if let existing = inFlight[url] {
            task = existing
        } else {
            task = Task { await sample(url) }
            inFlight[url] = task
        }

        let colors = await task.value
        inFlight[url] = nil
        if let colors {
            cache[url] = colors
        }
        return colors
    }

    private static func sample(_ url: URL) async -> LogoColors? {
        guard let image = await downloadImage(url) else { return nil }
        return await withCheckedContinuation { continuation in
            image.getColors { continuation.resume(returning: $0.map(LogoColors.init)) }
        }
    }

    // MARK: - Tone

    private static var toneCache: [URL: LogoTone] = [:]
    private static var toneInFlight: [URL: Task<LogoTone?, Never>] = [:]

    /// Tone already measured for `logo`, without any network or image work.
    static func cachedTone(for logo: String?) -> LogoTone? {
        VLRAPI.imageURL(from: logo).flatMap { toneCache[$0] }
    }

    /// Whether `logo` is a near-black or near-white mark that disappears on a surface
    /// of the same tone. `nil` when there is no logo or it couldn't be loaded.
    static func tone(for logo: String?) async -> LogoTone? {
        guard let url = VLRAPI.imageURL(from: logo) else { return nil }
        if let cached = toneCache[url] { return cached }

        let task: Task<LogoTone?, Never>
        if let existing = toneInFlight[url] {
            task = existing
        } else {
            task = Task {
                guard let image = await downloadImage(url) else { return nil }
                return await Task.detached(priority: .utility) { LogoTone.measure(image) }.value
            }
            toneInFlight[url] = task
        }

        let tone = await task.value
        toneInFlight[url] = nil
        if let tone {
            toneCache[url] = tone
        }
        return tone
    }

    private static func downloadImage(_ url: URL) async -> UIImage? {
        guard let (data, response) = try? await URLSession.shared.data(from: url),
              let response = response as? HTTPURLResponse,
              (200...299).contains(response.statusCode) else {
            return nil
        }
        return UIImage(data: data)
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

    /// Measures the opaque pixels of a downscaled copy of `image`.
    nonisolated static func measure(_ image: UIImage) -> LogoTone {
        guard let cgImage = image.cgImage else { return .balanced }
        let side = 32
        var pixels = [UInt8](repeating: 0, count: side * side * 4)
        let drawn = pixels.withUnsafeMutableBytes { buffer -> Bool in
            guard let context = CGContext(
                data: buffer.baseAddress,
                width: side,
                height: side,
                bitsPerComponent: 8,
                bytesPerRow: side * 4,
                space: CGColorSpaceCreateDeviceRGB(),
                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
            ) else { return false }
            context.interpolationQuality = .medium
            context.draw(cgImage, in: CGRect(x: 0, y: 0, width: side, height: side))
            return true
        }
        guard drawn else { return .balanced }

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
        guard opaque > 0, Double(opaque) < Double(side * side) * 0.92 else { return .balanced }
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
