//
//  MatchActivityArtSaver.swift
//  Flank
//

import ImageIO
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
        var wanted: [(url: URL, file: URL, pixels: Int)] = []
        for team in detail.teams {
            // The dark variant, as the logos sit on a dark circle.
            guard let id = team.id, let file = MatchActivityArt.logoFile(teamID: id) else { continue }
            if let url = VLRAPI.imageURL(from: team.image.preferred(for: .dark)) {
                wanted.append((url, file, logoPixels))
            } else {
                // The team has no logo any more; its initial is better than an old one.
                try? FileManager.default.removeItem(at: file)
            }
        }
        for name in MapArtwork.names {
            if let url = MapArtwork.url(for: name), let file = MatchActivityArt.mapFile(name),
               !FileManager.default.fileExists(atPath: file.path) {
                wanted.append((url, file, mapPixels))
            }
        }
        return await withTaskGroup(of: Bool.self) { group in
            for item in wanted {
                group.addTask {
                    guard let data = await ImageStore.shared.data(for: item.url),
                          let picture = await resized(data, to: item.pixels) else { return false }
                    MatchActivityArt.save(picture, to: item.file)
                    return true
                }
            }
            var hasNew = false
            for await isSaved in group where isSaved { hasNew = true }
            return hasNew
        }
    }

    @concurrent
    private nonisolated static func resized(_ data: Data, to pixels: Int) async -> Data? {
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceThumbnailMaxPixelSize: pixels
        ]
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              let image = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else { return nil }
        return UIImage(cgImage: image).pngData()
    }
}
