//
//  RemoteImage.swift
//  Flank
//
//  Pictures from the network. `AsyncImage` keeps nothing in memory: every row that
//  scrolls back in downloads, decodes and fades its logo again. These stay decoded.
//

import ImageIO
import SwiftUI

/// A picture from the network, shown at once when it has been on screen before.
struct RemoteImage<Content: View>: View {
    private let url: URL?
    private let size: ImageStore.Size
    private let animation: Animation?
    private let content: (RemoteImagePhase) -> Content

    @State private var result: Result?
    /// Keeps a picture found in the cache while it is on screen. Not observed: `body` puts
    /// it there itself, and `ImageStore` may drop its own copy at any time.
    @State private var held = Held()

    private struct Request: Hashable {
        let url: URL?
        let size: ImageStore.Size
    }

    private struct Result {
        let request: Request
        /// `nil` when it couldn't be loaded.
        let image: UIImage?
    }

    private final class Held {
        var result: Result?
    }

    /// - Parameter animation: For a picture that had to be fetched. One already in memory
    ///   is simply there.
    init(
        _ url: URL?,
        size: ImageStore.Size = .logo,
        animation: Animation? = nil,
        @ViewBuilder content: @escaping (RemoteImagePhase) -> Content
    ) {
        self.url = url
        self.size = size
        self.animation = animation
        self.content = content
    }

    var body: some View {
        // The stack is there even while `content` draws nothing for a missing picture. A task
        // on nothing would never start, and the picture never come.
        ZStack { content(phase) }
            .task(id: request) {
                guard let url, !isShown else { return }
                let request = request
                let image = await ImageStore.shared.image(for: url, size: size)
                guard !Task.isCancelled else { return }
                withAnimation(animation) {
                    result = Result(request: request, image: image)
                }
            }
    }

    private var request: Request { Request(url: url, size: size) }

    private var phase: RemoteImagePhase {
        if let image = available { return .success(Image(uiImage: image)) }
        return result?.request == request ? .failure : .empty
    }

    /// Whether this view has been drawn with its picture. Not the same as the picture being
    /// in the cache by now: another view may have put it there a moment after.
    private var isShown: Bool {
        held.result?.request == request || (result?.request == request && result?.image != nil)
    }

    private var available: UIImage? {
        if result?.request == request, let image = result?.image { return image }
        if held.result?.request == request, let image = held.result?.image { return image }
        guard let url, let image = ImageStore.shared.cached(url, size: size) else { return nil }
        held.result = Result(request: request, image: image)
        return image
    }
}

enum RemoteImagePhase {
    case empty
    case success(Image)
    case failure

    var image: Image? {
        if case .success(let image) = self { image } else { nil }
    }
}

/// Decoded pictures in memory, and one download per picture however many views ask.
@MainActor
final class ImageStore {
    static let shared = ImageStore()

    /// The longest side pictures are decoded to, so a photo doesn't take megabytes to fill
    /// a small circle. Few sizes, so screens can share them.
    enum Size: Int {
        /// VLR.GG's logos are 200 px.
        case logo = 200
        case portrait = 300
        /// As wide as the screen.
        case wide = 1320
    }

    private struct Key: Hashable {
        let url: URL
        let size: Size
    }

    private final class CacheKey: NSObject {
        let key: Key
        init(_ key: Key) { self.key = key }
        override var hash: Int { key.hashValue }
        override func isEqual(_ object: Any?) -> Bool { (object as? CacheKey)?.key == key }
    }

    /// Empties itself when memory runs low.
    private let images: NSCache<CacheKey, UIImage> = {
        let cache = NSCache<CacheKey, UIImage>()
        cache.totalCostLimit = 40 * 1024 * 1024
        return cache
    }()
    private var decoding: [Key: Task<UIImage?, Never>] = [:]
    private var downloads: [URL: Task<Data?, Never>] = [:]

    /// A picture that is ready to draw, or `nil` without doing any work.
    func cached(_ url: URL, size: Size) -> UIImage? {
        images.object(forKey: CacheKey(Key(url: url, size: size)))
    }

    func image(for url: URL, size: Size) async -> UIImage? {
        if let image = cached(url, size: size) { return image }
        let key = Key(url: url, size: size)
        if let running = decoding[key] { return await running.value }

        let task = Task { () -> UIImage? in
            defer { decoding[key] = nil }
            guard let data = await data(for: url),
                  let image = await Self.decode(data, size: size) else { return nil }
            images.setObject(image, forKey: CacheKey(key), cost: image.byteCount)
            return image
        }
        decoding[key] = task
        return await task.value
    }

    /// The file itself, for `LogoColorSampler`: a logo and its colours are usually wanted
    /// at the same moment.
    func data(for url: URL) async -> Data? {
        if let running = downloads[url] { return await running.value }
        let task = Task { () -> Data? in
            defer { downloads[url] = nil }
            guard let (data, response) = try? await Self.session.data(from: url),
                  let response = response as? HTTPURLResponse,
                  (200...299).contains(response.statusCode) else { return nil }
            return data
        }
        downloads[url] = task
        return await task.value
    }

    /// Has a disk cache of its own, big enough that logos last between launches.
    private static let session: URLSession = {
        let configuration = URLSessionConfiguration.default
        configuration.urlCache = URLCache(
            memoryCapacity: 4 * 1024 * 1024,
            diskCapacity: 80 * 1024 * 1024,
            directory: FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first?
                .appending(path: "Images", directoryHint: .isDirectory)
        )
        return URLSession(configuration: configuration)
    }()

    @concurrent
    private nonisolated static func decode(_ data: Data, size: Size) async -> UIImage? {
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceShouldCacheImmediately: true,
            kCGImageSourceThumbnailMaxPixelSize: size.rawValue
        ]
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              let image = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else { return nil }
        return UIImage(cgImage: image)
    }
}

private extension UIImage {
    var byteCount: Int { cgImage.map { $0.bytesPerRow * $0.height } ?? 0 }
}
