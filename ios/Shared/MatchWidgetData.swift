//
//  MatchWidgetData.swift
//  Flank
//
//  Built into both the app and the widget extension. The app saves what it loads for the
//  widgets to start from; the widgets fetch for themselves when the system refreshes them.
//

import Foundation

/// The App Group both targets share.
enum FlankAppGroup {
    static let identifier = "group.com.chefski.Flank"

    /// Nil when the build isn't signed with the App Group (CI builds, for example).
    static let container = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: identifier)

    static var defaults: UserDefaults? {
        container == nil ? nil : UserDefaults(suiteName: identifier)
    }
}

enum FlankAPIHost {
    static let production = "https://flank-vlr-api.vercel.app"
    /// Debug builds only: the user default naming another server, in the app's own
    /// defaults and copied to the App Group for the widgets.
    static let overrideKey = "FLANKAPIHost"

    /// While VLR.GG is down the API repeats its last good answer for up to six hours,
    /// marked with this header. Its age is unknown, so it mustn't count as an update.
    static func isStale(_ response: HTTPURLResponse) -> Bool {
        response.value(forHTTPHeaderField: "X-Data-Stale") == "1"
    }
}

/// The links that open the app: a match from a widget, and the match list from an App Store event.
enum MatchLink {
    private static let scheme = "flank"
    private static let host = "match"

    static func url(matchID: Int) -> URL? {
        URL(string: "\(scheme)://\(host)/\(matchID)")
    }

    static func matchID(from url: URL) -> Int? {
        guard url.scheme?.lowercased() == scheme,
              url.host()?.lowercased() == host,
              url.pathComponents.count == 2,
              let id = Int(url.lastPathComponent),
              id > 0 else { return nil }
        return id
    }

    /// Whether this is `flank://matches`.
    static func isMatchList(_ url: URL) -> Bool {
        url.scheme?.lowercased() == scheme && url.host()?.lowercased() == "matches"
    }
}

// MARK: - Matches

/// The parts of the API's match list a widget shows. Anything but the id may be missing,
/// so an API change costs a detail rather than the whole widget.
struct WidgetMatch: Codable, Hashable, Identifiable, Sendable {
    struct Team: Codable, Hashable, Sendable {
        struct Logo: Codable, Hashable, Sendable {
            var url: String?
            var lightURL: String?
            var darkURL: String?

            enum CodingKeys: String, CodingKey {
                case url
                case lightURL = "light_url"
                case darkURL = "dark_url"
            }
        }

        var id: Int?
        var name: String?
        var tag: String?
        var score: Int?
        var image: Logo?

        var displayName: String {
            let name = name?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            return name.isEmpty ? "TBD" : name
        }

        func logo(dark: Bool) -> URL? {
            let candidates = dark
                ? [image?.darkURL, image?.lightURL, image?.url]
                : [image?.lightURL, image?.url, image?.darkURL]
            return candidates.lazy.compactMap { $0 }.compactMap { value in
                URL(string: value.hasPrefix("//") ? "https:\(value)" : value)
            }.first { $0.scheme == "https" }
        }
    }

    struct Event: Codable, Hashable, Sendable {
        var name: String?
        var stage: String?
        var series: String?
    }

    struct DisplayTime: Codable, Hashable, Sendable {
        var relative: String?
    }

    let id: Int
    var status: String?
    var statusText: String?
    var startsAt: Date?
    var display: DisplayTime?
    var event: Event?
    var teams: [Team]?

    enum CodingKeys: String, CodingKey {
        case id, status, display, event, teams
        case statusText = "status_text"
        case startsAt = "starts_at"
    }

    var firstTeam: Team? { teams?.first }
    var secondTeam: Team? { teams?.dropFirst().first }

    func involvesFavorite(_ favorites: FavoriteTeamMatcher) -> Bool {
        teams?.contains { favorites.matches(id: $0.id, name: $0.name ?? "") } == true
    }
}

/// When a match starts, as well as the API could say.
enum WidgetMatchStart: Equatable, Sendable {
    case exact(Date)
    /// Worked out from "1h 31m" and when that was fetched, so good to a few minutes.
    case about(Date)
    /// Worked out from "5d 2h" or "2w 5d", so the time of day isn't known.
    case roughly(Date)
    case unknown

    var date: Date? {
        switch self {
        case .exact(let date), .about(let date), .roughly(let date): date
        case .unknown: nil
        }
    }

    init(_ match: WidgetMatch, fetchedAt: Date) {
        if let startsAt = match.startsAt {
            self = .exact(startsAt)
            return
        }
        guard let text = match.display?.relative?.trimmingCharacters(in: .whitespacesAndNewlines),
              let (interval, hasMinutes) = Self.parse(text) else {
            self = .unknown
            return
        }
        let date = fetchedAt.addingTimeInterval(interval)
        self = hasMinutes ? .about(date) : .roughly(date)
    }

    /// The start in words, as of `now`: an entry's date, not when the system draws it.
    func text(at now: Date, calendar: Calendar = .current) -> String {
        if let date, date <= now { return String(localized: "Starting now") }
        switch self {
        case .exact(let date):
            return String(localized: "\(Self.day(date, now, calendar)), \(Self.time(date, calendar))")
        case .about(let date):
            // The countdown is minutes old by the time it arrives; 15:02 means 15:00.
            let rounded = Date(timeIntervalSince1970: (date.timeIntervalSince1970 / 300).rounded() * 300)
            return String(localized: "\(Self.day(rounded, now, calendar)), about \(Self.time(rounded, calendar))")
        case .roughly(let date):
            if date.timeIntervalSince(now) < 24 * 60 * 60 { return Self.day(date, now, calendar) }
            let formatter = RelativeDateTimeFormatter()
            formatter.calendar = calendar
            return String(localized: "Starts \(formatter.localizedString(for: date, relativeTo: now))")
        case .unknown:
            return String(localized: "Time to be confirmed")
        }
    }

    private static func time(_ date: Date, _ calendar: Calendar) -> String {
        date.formatted(Date.FormatStyle(date: .omitted, time: .shortened, calendar: calendar, timeZone: calendar.timeZone))
    }

    private static func day(_ date: Date, _ now: Date, _ calendar: Calendar) -> String {
        let days = calendar.dateComponents(
            [.day],
            from: calendar.startOfDay(for: now),
            to: calendar.startOfDay(for: date)
        ).day
        switch days {
        case 0: return String(localized: "Today")
        case 1: return String(localized: "Tomorrow")
        default:
            let style = Date.FormatStyle(calendar: calendar, timeZone: calendar.timeZone)
            return date.formatted(style.weekday(.abbreviated).day().month(.abbreviated))
        }
    }

    /// Reads VLR.GG's countdowns: "31m", "1h 31m", "5d 2h", "2w 5d", "1mo".
    private static func parse(_ text: String) -> (interval: TimeInterval, hasMinutes: Bool)? {
        let units: [String: TimeInterval] = [
            "m": 60, "h": 3600, "d": 86_400, "w": 604_800, "mo": 2_592_000, "y": 31_536_000,
        ]
        var interval: TimeInterval = 0
        var hasMinutes = false
        let parts = text.lowercased().split(separator: " ")
        for part in parts {
            let digits = part.prefix { $0.isASCII && $0.isNumber }
            let unit = String(part.dropFirst(digits.count))
            guard let count = Double(digits), let length = units[unit] else { return nil }
            interval += count * length
            if unit == "m" { hasMinutes = true }
        }
        return parts.isEmpty ? nil : (interval, hasMinutes)
    }
}

/// A match list and when it was current.
struct WidgetSnapshot: Codable, Equatable, Sendable {
    let fetchedAt: Date
    let matches: [WidgetMatch]
}

/// The match lists widgets use, named as the API's `q` parameter.
enum WidgetMatchList: String, Sendable {
    case live = "live_score"
    case upcoming
    /// A longer upcoming list, asked for only when no favourite is in the short one.
    case upcomingExtended = "upcoming_extended"
}

enum WidgetMatchDecoder {
    private struct Response: Decodable {
        let data: [Lossy]
    }

    /// Skips a match that can't be read instead of failing the list.
    private struct Lossy: Decodable {
        let match: WidgetMatch?

        init(from decoder: Decoder) {
            match = try? WidgetMatch(from: decoder)
        }
    }

    /// Reads an API response.
    static func response(_ data: Data) throws -> [WidgetMatch] {
        try decoder.decode(Response.self, from: data).data.compactMap(\.match)
    }

    /// Reads a list saved by the app's `ListCache`, which keeps the API's field names.
    static func savedList(_ data: Data) throws -> [WidgetMatch] {
        try decoder.decode([Lossy].self, from: data).compactMap(\.match)
    }

    private static var decoder: JSONDecoder {
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .custom { decoder in
            let value = try decoder.singleValueContainer().decode(String.self)
            if let date = (try? Date(value, strategy: .iso8601))
                ?? (try? Date(value, strategy: Date.ISO8601FormatStyle(includingFractionalSeconds: true))) {
                return date
            }
            throw DecodingError.dataCorrupted(.init(
                codingPath: decoder.codingPath,
                debugDescription: "Expected an ISO-8601 timestamp."
            ))
        }
        return decoder
    }
}

// MARK: - Shared storage

/// What the app and widgets leave for each other in the App Group. These are copies: the
/// app's own favourites and saved lists stay where they were.
struct WidgetStore: Sendable {
    static let shared = WidgetStore(directory: FlankAppGroup.container?.appending(path: "Widgets"))
    static let favoritesKey = "favoriteTeams.v1"

    /// Nil without an App Group; then nothing is saved and widgets rely on the network.
    let directory: URL?

    func snapshot(_ list: WidgetMatchList) -> WidgetSnapshot? {
        guard let url = url(list), let data = try? Data(contentsOf: url) else { return nil }
        return try? JSONDecoder().decode(WidgetSnapshot.self, from: data)
    }

    /// Returns whether it was saved. Never replaces a newer list.
    @discardableResult
    func save(_ snapshot: WidgetSnapshot, as list: WidgetMatchList) -> Bool {
        guard let directory, let url = url(list) else { return false }
        if let previous = self.snapshot(list), previous.fetchedAt > snapshot.fetchedAt { return false }
        guard let data = try? JSONEncoder().encode(snapshot) else { return false }
        do {
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            try data.write(to: url, options: .atomic)
        } catch {
            return false
        }
        return true
    }

    private func url(_ list: WidgetMatchList) -> URL? {
        directory?.appending(path: "\(list.rawValue).json")
    }
}

// MARK: - Choosing matches

/// Decides what a widget shows and when it should refresh. Pure, so it's unit tested.
enum MatchWidgetPicker {
    /// How long a match stays "next" after its start before the one after it takes over.
    static let startGrace: TimeInterval = 15 * 60
    /// Older scores than this aren't shown as live: the match has probably ended.
    static let liveLifetime: TimeInterval = 2 * 60 * 60
    /// How long to believe a list about a match without any start time.
    static let unknownStartLifetime: TimeInterval = 24 * 60 * 60

    /// The next match to start: the first with a favourite team, otherwise the first of all.
    static func next(in snapshot: WidgetSnapshot?, favorites: [FavoriteTeam], at date: Date) -> WidgetMatch? {
        guard let snapshot else { return nil }
        let ahead = snapshot.matches.filter { isAhead($0, in: snapshot, at: date) }
        let matcher = FavoriteTeamMatcher(favorites)
        return ahead.first { $0.involvesFavorite(matcher) } ?? ahead.first
    }

    static func hasFavorite(in snapshot: WidgetSnapshot, favorites: [FavoriteTeam], at date: Date) -> Bool {
        let matcher = FavoriteTeamMatcher(favorites)
        return snapshot.matches.contains { isAhead($0, in: snapshot, at: date) && $0.involvesFavorite(matcher) }
    }

    /// Live matches with favourite teams' first, otherwise in the API's order.
    static func live(in snapshot: WidgetSnapshot?, favorites: [FavoriteTeam], at date: Date) -> [WidgetMatch] {
        guard let snapshot, isCurrent(snapshot, at: date) else { return [] }
        let matcher = FavoriteTeamMatcher(favorites)
        let live = snapshot.matches.filter { $0.status == "live" }
        return live.filter { $0.involvesFavorite(matcher) } + live.filter { !$0.involvesFavorite(matcher) }
    }

    /// Whether `snapshot` is recent enough to say what is, or isn't, live.
    static func isCurrent(_ snapshot: WidgetSnapshot?, at date: Date) -> Bool {
        guard let snapshot else { return false }
        return date.timeIntervalSince(snapshot.fetchedAt) < liveLifetime
    }

    /// When the widget's content changes without new data: a match starts and the next one
    /// takes its place, the live list becomes too old to go by, or "tomorrow" becomes
    /// "today". These have to be planned, as the next refresh can be late or fail.
    static func changeDates(
        live: WidgetSnapshot?,
        upcoming: WidgetSnapshot?,
        after now: Date,
        calendar: Calendar = .current
    ) -> [Date] {
        var starts = (upcoming?.matches ?? []).compactMap { match in
            upcoming.flatMap { WidgetMatchStart(match, fetchedAt: $0.fetchedAt).date }?.addingTimeInterval(startGrace)
        }
        let today = calendar.startOfDay(for: now)
        var always = (1...2).compactMap { calendar.date(byAdding: .day, value: $0, to: today) }
        if let upcoming {
            always.append(upcoming.fetchedAt.addingTimeInterval(unknownStartLifetime))
        }
        if let live {
            let expiry = live.fetchedAt.addingTimeInterval(liveLifetime)
            always.append(expiry)
            // Upcoming matches are hidden until the scores expire.
            if !self.live(in: live, favorites: [], at: now).isEmpty { starts.removeAll { $0 <= expiry } }
        }
        let horizon = now.addingTimeInterval(48 * 60 * 60)
        let nearestStarts = Set(starts.filter { $0 > now && $0 < horizon }).sorted().prefix(10)
        return Set(nearestStarts + always.filter { $0 > now }).sorted()
    }

    /// When to ask the system for a refresh. It allows a widget roughly 40 to 70 a day, so
    /// live scores are asked for every 15 minutes and only while something is live.
    static func refreshDate(
        showsLive: Bool,
        live: WidgetSnapshot?,
        upcoming: WidgetSnapshot?,
        failed: Bool,
        now: Date
    ) -> Date {
        let soonest = now.addingTimeInterval(15 * 60)
        if failed { return soonest.addingTimeInterval(15 * 60) }
        if showsLive, !self.live(in: live, favorites: [], at: now).isEmpty { return soonest }

        let latest = now.addingTimeInterval((showsLive ? 1 : 2) * 60 * 60)
        let nextStart = upcoming.flatMap { upcoming in
            upcoming.matches
                .compactMap { WidgetMatchStart($0, fetchedAt: upcoming.fetchedAt).date }
                .filter { $0 > now }
                .min()
        }
        // A few minutes after the start, when the match should be listed as live.
        guard let nextStart else { return latest }
        return min(latest, max(soonest, nextStart.addingTimeInterval(5 * 60)))
    }

    private static func isAhead(_ match: WidgetMatch, in snapshot: WidgetSnapshot, at date: Date) -> Bool {
        guard match.status == "scheduled" else { return false }
        guard let start = WidgetMatchStart(match, fetchedAt: snapshot.fetchedAt).date else {
            return date.timeIntervalSince(snapshot.fetchedAt) < unknownStartLifetime
        }
        return start.addingTimeInterval(startGrace) > date
    }
}
