//
//  MatchWidgetProvider.swift
//  FlankWidgets
//

import ImageIO
import UIKit
import WidgetKit

struct MatchWidgetEntry: TimelineEntry {
    let date: Date
    /// Live matches, favourites first. Always empty for the next match widget.
    var live: [WidgetMatch] = []
    /// A recent answer said no match is live, as opposed to not knowing.
    var isNothingLive = false
    var next: WidgetMatch?
    /// False when no upcoming list could be loaded, so a missing `next` means nothing.
    var hasUpcomingList = true
    var nextStart: WidgetMatchStart = .unknown
    /// When the matches shown were fetched, or nil when nothing could be loaded.
    var updatedAt: Date?
    var logos: [URL: UIImage] = [:]
    /// Spoiler-free mode is on in the app.
    var hidesScores = false
}

struct MatchWidgetProvider: TimelineProvider {
    /// Whether this is the live scores widget, rather than the next match one.
    let showsLive: Bool

    func placeholder(in context: Context) -> MatchWidgetEntry {
        .sample(showsLive: showsLive, liveLimit: Self.liveLimit(context.family))
    }

    func getSnapshot(in context: Context, completion: @escaping @Sendable (MatchWidgetEntry) -> Void) {
        let limit = Self.liveLimit(context.family)
        if context.isPreview {
            completion(.sample(showsLive: showsLive, liveLimit: limit))
            return
        }
        Task {
            let timeline = await makeTimeline(liveLimit: limit)
            completion(timeline.entries.first ?? .sample(showsLive: showsLive))
        }
    }

    func getTimeline(in context: Context, completion: @escaping @Sendable (Timeline<MatchWidgetEntry>) -> Void) {
        let limit = Self.liveLimit(context.family)
        Task { completion(await makeTimeline(liveLimit: limit)) }
    }

    /// How many live matches fit.
    static func liveLimit(_ family: WidgetFamily) -> Int {
        switch family {
        case .systemSmall: 1
        case .systemLarge: 5
        default: 2
        }
    }

    private func makeTimeline(liveLimit: Int) async -> Timeline<MatchWidgetEntry> {
        let now = Date()
        let favorites = FavoriteTeamRecord.favorites(
            from: FlankAppGroup.defaults?.data(forKey: WidgetStore.favoritesKey)
        )
        let loader = MatchListLoader.shared

        async let liveResult = showsLive ? loader.load(.live) : nil
        let upcomingResult = await loader.loadUpcoming(favorites: favorites, now: now)
        let live = await liveResult

        let dates = [now] + MatchWidgetPicker.changeDates(
            live: live?.snapshot,
            upcoming: upcomingResult.snapshot,
            after: now
        )
        var entries = dates.map { date in
            entry(
                at: date,
                live: live?.snapshot,
                upcoming: upcomingResult.snapshot,
                favorites: favorites,
                liveLimit: liveLimit
            )
        }
        let logos = await LogoLoader.load(for: entries)
        let hidesScores = SpoilerSetting.isOnForWidgets
        for index in entries.indices {
            entries[index].logos = logos
            entries[index].hidesScores = hidesScores
        }

        let refresh = MatchWidgetPicker.refreshDate(
            showsLive: showsLive,
            live: live?.snapshot,
            upcoming: upcomingResult.snapshot,
            failed: upcomingResult.failed || live?.failed == true,
            now: now
        )
        return Timeline(entries: entries, policy: .after(refresh))
    }

    private func entry(
        at date: Date,
        live: WidgetSnapshot?,
        upcoming: WidgetSnapshot?,
        favorites: [FavoriteTeam],
        liveLimit: Int
    ) -> MatchWidgetEntry {
        let liveMatches = MatchWidgetPicker.live(in: live, favorites: favorites, at: date)
        if !liveMatches.isEmpty {
            return MatchWidgetEntry(
                date: date,
                live: Array(liveMatches.prefix(liveLimit)),
                updatedAt: live?.fetchedAt
            )
        }
        let next = MatchWidgetPicker.next(in: upcoming, favorites: favorites, at: date)
        let isNothingLive = MatchWidgetPicker.isCurrent(live, at: date)
        return MatchWidgetEntry(
            date: date,
            isNothingLive: isNothingLive,
            next: next,
            hasUpcomingList: upcoming != nil,
            nextStart: next.flatMap { match in
                upcoming.map { WidgetMatchStart(match, fetchedAt: $0.fetchedAt) }
            } ?? .unknown,
            // "Nothing live" is only as recent as the older of the two lists.
            updatedAt: [isNothingLive ? live?.fetchedAt : nil, upcoming?.fetchedAt].compactMap { $0 }.min()
        )
    }
}

/// Loads match lists, sharing one request between widgets that refresh together.
private actor MatchListLoader {
    struct Result: Sendable {
        /// The fetched list, or the last saved one when the request failed.
        let snapshot: WidgetSnapshot?
        let failed: Bool
    }

    static let shared = MatchListLoader()

    /// A list this recent, from the app or another widget, isn't asked for again.
    private static let freshness: TimeInterval = 2 * 60

    private var inFlight: [WidgetMatchList: Task<Result, Never>] = [:]

    /// The upcoming matches, from the longer list when that is what it takes to find a
    /// favourite team's.
    func loadUpcoming(favorites: [FavoriteTeam], now: Date) async -> Result {
        let short = await load(.upcoming)
        guard !favorites.isEmpty,
              let snapshot = short.snapshot,
              !MatchWidgetPicker.hasFavorite(in: snapshot, favorites: favorites, at: now) else { return short }
        // After a failure only look at the saved copy: a second timeout could use up the
        // time the system gives a widget to refresh.
        let long = short.failed
            ? Result(snapshot: WidgetStore.shared.snapshot(.upcomingExtended), failed: true)
            : await load(.upcomingExtended)
        guard let extended = long.snapshot,
              MatchWidgetPicker.hasFavorite(in: extended, favorites: favorites, at: now) else { return short }
        return long
    }

    func load(_ list: WidgetMatchList) async -> Result {
        if let running = inFlight[list] { return await running.value }
        let task = Task { await Self.fetch(list) }
        inFlight[list] = task
        let result = await task.value
        inFlight[list] = nil
        return result
    }

    private static func fetch(_ list: WidgetMatchList) async -> Result {
        let store = WidgetStore.shared
        let saved = store.snapshot(list)
        if let saved, (0..<freshness).contains(Date().timeIntervalSince(saved.fetchedAt)) {
            return Result(snapshot: saved, failed: false)
        }
        do {
            var components = URLComponents(string: host)
            components?.path = "/v3/matches"
            components?.queryItems = [URLQueryItem(name: "q", value: list.rawValue)]
            guard let url = components?.url else { throw URLError(.badURL) }
            var request = URLRequest(url: url)
            request.timeoutInterval = 8
            request.cachePolicy = .reloadIgnoringLocalCacheData

            let (data, response) = try await URLSession.shared.data(for: request)
            guard let response = response as? HTTPURLResponse,
                  (200...299).contains(response.statusCode),
                  !FlankAPIHost.isStale(response) else {
                throw URLError(.badServerResponse)
            }
            let snapshot = WidgetSnapshot(fetchedAt: Date(), matches: try WidgetMatchDecoder.response(data))
            store.save(snapshot, as: list)
            return Result(snapshot: snapshot, failed: false)
        } catch {
            return Result(snapshot: saved, failed: true)
        }
    }

    private static var host: String {
        #if DEBUG
        if let host = FlankAppGroup.defaults?.string(forKey: FlankAPIHost.overrideKey), !host.isEmpty {
            return host
        }
        #endif
        return FlankAPIHost.production
    }
}

/// Downloads team logos, since a widget can't load images while it is on screen.
private enum LogoLoader {
    /// Widgets get about 30 MB of memory, so logos are decoded at the size they're shown.
    private static let pixelSize = 132

    static func load(for entries: [MatchWidgetEntry]) async -> [URL: UIImage] {
        let teams = entries.flatMap { $0.live + [$0.next].compactMap { $0 } }.flatMap { $0.teams ?? [] }
        let urls = Set(teams.flatMap { [$0.logo(dark: false), $0.logo(dark: true)] }.compactMap { $0 })

        return await withTaskGroup(of: (URL, UIImage?).self) { group in
            for url in urls {
                group.addTask { (url, await image(url)) }
            }
            var images: [URL: UIImage] = [:]
            for await (url, image) in group { images[url] = image }
            return images
        }
    }

    private static func image(_ url: URL) async -> UIImage? {
        var request = URLRequest(url: url)
        request.timeoutInterval = 4
        request.cachePolicy = .returnCacheDataElseLoad
        guard let (data, response) = try? await URLSession.shared.data(for: request),
              (response as? HTTPURLResponse)?.statusCode == 200,
              let source = CGImageSourceCreateWithData(data as CFData, nil),
              let thumbnail = CGImageSourceCreateThumbnailAtIndex(source, 0, [
                  kCGImageSourceCreateThumbnailFromImageAlways: true,
                  kCGImageSourceCreateThumbnailWithTransform: true,
                  kCGImageSourceThumbnailMaxPixelSize: pixelSize,
              ] as CFDictionary) else { return nil }
        return UIImage(cgImage: thumbnail)
    }
}

extension MatchWidgetEntry {
    /// Stand-in content for the widget gallery and while a widget loads.
    static func sample(showsLive: Bool, liveLimit: Int = 2) -> MatchWidgetEntry {
        func match(_ id: Int, _ names: (String, String), scores: (Int, Int)?) -> WidgetMatch {
            WidgetMatch(
                id: id,
                status: scores == nil ? "scheduled" : "live",
                event: .init(name: "Champions Tour", stage: "Playoffs"),
                teams: [
                    .init(name: names.0, score: scores?.0),
                    .init(name: names.1, score: scores?.1),
                ]
            )
        }
        let now = Date()
        if showsLive {
            return MatchWidgetEntry(
                date: now,
                live: Array([
                    match(1, ("Team One", "Team Two"), scores: (1, 0)),
                    match(2, ("Team Three", "Team Four"), scores: (1, 1)),
                    match(3, ("Team Five", "Team Six"), scores: (0, 1)),
                    match(4, ("Team Seven", "Team Eight"), scores: (0, 0)),
                ].prefix(liveLimit)),
                updatedAt: now
            )
        }
        return MatchWidgetEntry(
            date: now,
            next: match(1, ("Team One", "Team Two"), scores: nil),
            nextStart: .exact(now.addingTimeInterval(2 * 60 * 60)),
            updatedAt: now
        )
    }
}
