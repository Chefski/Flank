//
//  MatchActivityArt.swift
//  Flank
//
//  Built into both the app and the widget extension.
//

import UIKit

/// Pictures for Live Activities, which can't download any themselves: the app saves them in
/// the App Group when a match is followed.
enum MatchActivityArt {
    /// Drawn at a third of their pixels. The system may refuse an activity with a picture
    /// that is bigger than the activity itself.
    private static let scale: CGFloat = 3

    private static let directory = FlankAppGroup.container?.appending(path: "Widgets/Activity")

    /// One for each appearance: the Lock Screen's follows the system, the Dynamic Island is
    /// always dark.
    static func logoFile(teamID: Int, isDark: Bool) -> URL? {
        directory?.appending(path: "team-\(teamID)-\(isDark ? "dark" : "light").png")
    }

    /// Nil for a name without letters, so nothing in an update can point outside the folder.
    static func mapFile(_ name: String) -> URL? {
        let key = name.lowercased().filter { $0.isASCII && $0.isLetter }
        return key.isEmpty ? nil : directory?.appending(path: "map-\(key).png")
    }

    static func image(_ file: URL?) -> UIImage? {
        file.flatMap { try? Data(contentsOf: $0) }.flatMap { UIImage(data: $0, scale: scale) }
    }

    /// Without its colours. An activity ignores `saturation` and `grayscale` on a view.
    static func grey(_ image: UIImage) -> UIImage {
        guard let source = image.cgImage,
              let context = CGContext(
                  data: nil, width: source.width, height: source.height, bitsPerComponent: 8, bytesPerRow: 0,
                  space: CGColorSpaceCreateDeviceGray(), bitmapInfo: CGImageAlphaInfo.none.rawValue
              ) else { return image }
        context.draw(source, in: CGRect(x: 0, y: 0, width: source.width, height: source.height))
        return context.makeImage().map { UIImage(cgImage: $0, scale: image.scale, orientation: .up) } ?? image
    }

    static func save(_ data: Data, to file: URL) {
        try? FileManager.default.createDirectory(
            at: file.deletingLastPathComponent(), withIntermediateDirectories: true
        )
        try? data.write(to: file, options: .atomic)
    }
}
