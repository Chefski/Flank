//
//  MatchActivityArtSaver.swift
//  Flank
//

import ImageIO
import SwiftUI
import UIKit

/// Gets the pictures ready that a followed match may need while Flank is closed.
enum MatchActivityArtSaver {
    private static let logoPixels = 120
    private static let mapPixels = 456

    /// Saves both logos, and every map not saved before: which ones are played is often only
    /// decided once the app is closed.
    ///
    /// - Returns: Whether there is anything new to draw.
    @MainActor
    static func save(for detail: V3MatchDetail) async -> Bool {
        var wanted: [(url: URL, file: URL, pixels: Int, logoScheme: ColorScheme?)] = []
        for team in detail.teams {
            for scheme in [ColorScheme.dark, .light] {
                guard let id = team.id,
                      let file = MatchActivityArt.logoFile(teamID: id, isDark: scheme == .dark) else { continue }
                if let url = VLRAPI.imageURL(from: team.image.preferred(for: scheme)) {
                    wanted.append((url, file, logoPixels, scheme))
                } else {
                    // The team has no logo any more; its initial is better than an old one.
                    try? FileManager.default.removeItem(at: file)
                }
            }
        }
        for name in MapArtwork.names {
            if let url = MapArtwork.url(for: name), let file = MatchActivityArt.mapFile(name),
               !FileManager.default.fileExists(atPath: file.path) {
                wanted.append((url, file, mapPixels, nil))
            }
        }
        return await withTaskGroup(of: Bool.self) { group in
            for item in wanted {
                group.addTask {
                    guard let data = await ImageStore.shared.data(for: item.url),
                          let picture = await resized(data, to: item.pixels, logoScheme: item.logoScheme) else { return false }
                    MatchActivityArt.save(picture, to: item.file)
                    return true
                }
            }
            var hasNew = false
            for await isSaved in group where isSaved { hasNew = true }
            return hasNew
        }
    }

    /// - Parameter logoScheme: For a logo, the appearance it has to be readable in. An activity
    ///   can't measure a logo as `logoContrast` does, so that is done to the picture itself.
    @concurrent
    private nonisolated static func resized(_ data: Data, to pixels: Int, logoScheme: ColorScheme?) async -> Data? {
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceThumbnailMaxPixelSize: pixels
        ]
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              let image = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else { return nil }
        let picture = UIImage(cgImage: image)
        guard let logoScheme, let tone = LogoAnalysis(data: data)?.tone else { return picture.pngData() }
        return switch (logoScheme, tone) {
        case (.dark, .darkMonochrome), (.light, .lightMonochrome): inverted(picture).pngData()
        case (.dark, .darkColored): onLightTile(picture).pngData()
        default: picture.pngData()
        }
    }

    private nonisolated static func draw(_ size: CGSize, _ actions: (CGContext, CGRect) -> Void) -> UIImage {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        return UIGraphicsImageRenderer(size: size, format: format).image {
            actions($0.cgContext, CGRect(origin: .zero, size: size))
        }
    }

    nonisolated static func inverted(_ picture: UIImage) -> UIImage {
        draw(picture.size) { context, bounds in
            picture.draw(in: bounds)
            context.setBlendMode(.difference)
            context.setFillColor(UIColor.white.cgColor)
            context.fill(bounds)
            // That filled the see-through parts too.
            picture.draw(in: bounds, blendMode: .destinationIn, alpha: 1)
        }
    }

    private nonisolated static func onLightTile(_ picture: UIImage) -> UIImage {
        let side = max(picture.size.width, picture.size.height)
        return draw(CGSize(width: side, height: side)) { context, bounds in
            context.setFillColor(UIColor(white: 1, alpha: 0.92).cgColor)
            context.addPath(CGPath(roundedRect: bounds, cornerWidth: side * 0.18, cornerHeight: side * 0.18, transform: nil))
            context.fillPath()
            let scale = 0.84
            let size = CGSize(width: picture.size.width * scale, height: picture.size.height * scale)
            picture.draw(in: CGRect(x: (side - size.width) / 2, y: (side - size.height) / 2, width: size.width, height: size.height))
        }
    }
}
