//
//  FavoriteTeams.swift
//  Flank
//

import Foundation
import Observation
import UserNotifications

/// A team the user has favourited.
struct FavoriteTeam: Hashable, Identifiable, Sendable {
    let id: Int
    let name: String
    let logo: String?
}

/// The one rule for whether a team in a match is a favourite: its id decides, and a team
/// the API sent without an id falls back to its name.
struct FavoriteTeamMatcher {
    private let ids: Set<Int>
    private let names: Set<String>

    init(_ favorites: [FavoriteTeam]) {
        ids = Set(favorites.map(\.id))
        names = Set(favorites.map { Self.normalizedName($0.name) }).subtracting([""])
    }

    func matches(id: Int?, name: String) -> Bool {
        if let id { return ids.contains(id) }
        return names.contains(Self.normalizedName(name))
    }

    private static func normalizedName(_ name: String) -> String {
        name.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
    }
}

/// One team's favourite state as stored on disk and in iCloud.
///
/// Removing a favourite keeps the record with `isFavorite == false` (a tombstone), so a
/// device that syncs later can tell "removed on another device" apart from "never synced".
struct FavoriteTeamRecord: Codable, Hashable, Sendable {
    let id: Int
    var name: String
    var logo: String?
    var isFavorite: Bool
    var updatedAt: Date

    /// Merges two copies of the favourites list, keeping the newest record for each team
    /// and dropping tombstones older than `tombstoneLifetime`.
    static func merge(
        _ lhs: [FavoriteTeamRecord],
        _ rhs: [FavoriteTeamRecord],
        now: Date = .now,
        tombstoneLifetime: TimeInterval = 60 * 60 * 24 * 180
    ) -> [FavoriteTeamRecord] {
        var newest: [Int: FavoriteTeamRecord] = [:]
        for record in lhs + rhs {
            if let existing = newest[record.id], existing.updatedAt >= record.updatedAt { continue }
            newest[record.id] = record
        }
        return newest.values
            .filter { $0.isFavorite || now.timeIntervalSince($0.updatedAt) < tombstoneLifetime }
            .sorted { $0.id < $1.id }
    }
}

/// Favourite teams, synced through iCloud with no sign-in.
///
/// Anyone signed into iCloud on the device gets their favourites on all their devices;
/// without iCloud they stay on this device. A copy is always kept in `UserDefaults` so
/// favourites work offline and before the first iCloud sync finishes.
@MainActor
@Observable
final class FavoriteTeamsStore {
    static let shared = FavoriteTeamsStore(
        defaults: .standard,
        cloud: .default,
        cloudIdentity: { FileManager.default.ubiquityIdentityToken != nil }
    )

    static let storageKey = "favoriteTeams.v1"

    /// Favourite teams, sorted by name.
    private(set) var teams: [FavoriteTeam] = []
    private(set) var ids: Set<Int> = []
    /// Whether the device is signed into iCloud, so favourites sync.
    private(set) var isSyncingWithiCloud = false

    @ObservationIgnored private var records: [FavoriteTeamRecord] = []
    @ObservationIgnored private let defaults: UserDefaults
    @ObservationIgnored private let cloud: NSUbiquitousKeyValueStore?
    @ObservationIgnored private let cloudIdentity: () -> Bool
    @ObservationIgnored private let now: () -> Date
    @ObservationIgnored private var observers: [NSObjectProtocol] = []

    init(
        defaults: UserDefaults,
        cloud: NSUbiquitousKeyValueStore?,
        cloudIdentity: @escaping () -> Bool = { false },
        now: @escaping () -> Date = { .now }
    ) {
        self.defaults = defaults
        self.cloud = cloud
        self.cloudIdentity = cloudIdentity
        self.now = now
        isSyncingWithiCloud = cloud != nil && cloudIdentity()

        let local = Self.decode(defaults.data(forKey: Self.storageKey))
        let remote = Self.decode(cloud?.data(forKey: Self.storageKey))
        apply(FavoriteTeamRecord.merge(local, remote, now: now()))
        persist()

        guard let cloud else { return }
        observers.append(NotificationCenter.default.addObserver(
            forName: NSUbiquitousKeyValueStore.didChangeExternallyNotification,
            object: cloud,
            queue: .main
        ) { [weak self] notification in
            let reason = notification.userInfo?[NSUbiquitousKeyValueStoreChangeReasonKey] as? Int
            MainActor.assumeIsolated { self?.cloudDidChange(reason: reason) }
        })
        observers.append(NotificationCenter.default.addObserver(
            forName: .NSUbiquityIdentityDidChange,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            MainActor.assumeIsolated {
                guard let self else { return }
                self.isSyncingWithiCloud = self.cloudIdentity()
            }
        })
        cloud.synchronize()
    }

    func isFavorite(_ teamID: Int) -> Bool {
        ids.contains(teamID)
    }

    func toggle(teamID: Int, name: String, logo: String?) {
        setFavorite(!isFavorite(teamID), teamID: teamID, name: name, logo: logo)
    }

    func setFavorite(_ isFavorite: Bool, teamID: Int, name: String, logo: String?) {
        let existing = records.first { $0.id == teamID }
        let record = FavoriteTeamRecord(
            id: teamID,
            name: name.isEmpty ? existing?.name ?? name : name,
            logo: logo ?? existing?.logo,
            isFavorite: isFavorite,
            updatedAt: now()
        )
        apply(FavoriteTeamRecord.merge(records.filter { $0.id != teamID }, [record], now: now()))
        persist()
    }

    /// Refreshes a favourite's saved name and logo when a fresher copy is on screen, so the
    /// favourites list doesn't keep showing a team's old branding.
    func refreshDetails(teamID: Int, name: String, logo: String?) {
        guard let index = records.firstIndex(where: { $0.id == teamID && $0.isFavorite }) else { return }
        let current = records[index]
        let newLogo = logo ?? current.logo
        guard !name.isEmpty, current.name != name || current.logo != newLogo else { return }
        records[index].name = name
        records[index].logo = newLogo
        records[index].updatedAt = now()
        apply(records)
        persist()
    }

    private func cloudDidChange(reason: Int?) {
        let remote = Self.decode(cloud?.data(forKey: Self.storageKey))
        if reason == NSUbiquitousKeyValueStoreAccountChange {
            // A different iCloud account: show its favourites rather than mixing in
            // the previous account's.
            apply(FavoriteTeamRecord.merge(remote, [], now: now()))
        } else {
            apply(FavoriteTeamRecord.merge(records, remote, now: now()))
        }
        persist()
    }

    private func apply(_ merged: [FavoriteTeamRecord]) {
        records = merged
        let favorites = merged
            .filter(\.isFavorite)
            .map { FavoriteTeam(id: $0.id, name: $0.name, logo: $0.logo) }
            .sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
        if favorites != teams { teams = favorites }
        let favoriteIDs = Set(favorites.map(\.id))
        if favoriteIDs != ids { ids = favoriteIDs }
    }

    private func persist() {
        guard let data = try? JSONEncoder.favorites.encode(records) else { return }
        if defaults.data(forKey: Self.storageKey) != data {
            defaults.set(data, forKey: Self.storageKey)
        }
        if let cloud, cloud.data(forKey: Self.storageKey) != data {
            cloud.set(data, forKey: Self.storageKey)
        }
    }

    private static func decode(_ data: Data?) -> [FavoriteTeamRecord] {
        guard let data else { return [] }
        return (try? JSONDecoder.favorites.decode([FavoriteTeamRecord].self, from: data)) ?? []
    }
}

private extension JSONEncoder {
    static var favorites: JSONEncoder {
        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .secondsSince1970
        encoder.outputFormatting = .sortedKeys
        return encoder
    }
}

private extension JSONDecoder {
    static var favorites: JSONDecoder {
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .secondsSince1970
        return decoder
    }
}

// MARK: - Match reminders

/// How long before a favourite team's match its reminder fires.
enum MatchReminderLeadTime: Int, CaseIterable, Identifiable, Sendable {
    case atStart = 0
    case fifteenMinutes = 15
    case oneHour = 60

    static let `default` = MatchReminderLeadTime.fifteenMinutes

    var id: Int { rawValue }

    var interval: TimeInterval { TimeInterval(rawValue * 60) }

    /// Picker label in Settings.
    var title: String {
        switch self {
        case .atStart: "At start"
        case .fifteenMinutes: "15 min before"
        case .oneHour: "1 hour before"
        }
    }

    /// Ends the notification title, e.g. "Sentinels vs NRG starts in 15 min".
    var startsPhrase: String {
        switch self {
        case .atStart: "starts now"
        case .fifteenMinutes: "starts in 15 min"
        case .oneHour: "starts in 1 hour"
        }
    }
}

/// The parts of an upcoming match a reminder needs, kept apart from `V3Match` so the
/// planning logic can be tested without decoding API payloads.
struct MatchReminderCandidate: Hashable, Sendable {
    struct Team: Hashable, Sendable {
        let id: Int?
        let name: String
    }

    let matchID: Int
    let status: V3MatchStatus
    let startsAt: Date?
    let eventName: String
    let teams: [Team]

    init(matchID: Int, status: V3MatchStatus, startsAt: Date?, eventName: String, teams: [Team]) {
        self.matchID = matchID
        self.status = status
        self.startsAt = startsAt
        self.eventName = eventName
        self.teams = teams
    }

    init(_ match: V3Match) {
        self.init(
            matchID: match.id,
            status: match.status,
            startsAt: match.startsAt,
            eventName: match.event.name,
            teams: match.teams.map { Team(id: $0.id, name: $0.name) }
        )
    }
}

/// A local notification to schedule for one match.
struct MatchReminder: Hashable, Sendable {
    let identifier: String
    let matchID: Int
    let fireDate: Date
    let title: String
    let body: String
    /// The match's teams, saved with the request so a reminder can be checked
    /// against favourites without the upcoming list.
    var teams: [MatchReminderCandidate.Team] = []
}

/// Decides which match reminders should be pending. Pure, so it's unit tested.
enum MatchReminderPlanner {
    static let identifierPrefix = "match-"
    /// iOS keeps at most 64 pending local notifications per app; stay under it.
    static let pendingLimit = 60

    static func identifier(matchID: Int) -> String {
        "\(identifierPrefix)\(matchID)"
    }

    /// Reminders for scheduled matches involving a favourite team whose reminder time is
    /// still ahead, nearest first, capped at `limit`.
    static func plan(
        candidates: [MatchReminderCandidate],
        favorites: [FavoriteTeam],
        leadTime: MatchReminderLeadTime,
        now: Date,
        limit: Int = pendingLimit
    ) -> [MatchReminder] {
        guard !favorites.isEmpty, limit > 0 else { return [] }
        var seen = Set<Int>()
        let reminders = candidates.compactMap { candidate -> MatchReminder? in
            guard candidate.status == .scheduled,
                  let startsAt = candidate.startsAt,
                  involvesFavorite(candidate, favorites: favorites),
                  seen.insert(candidate.matchID).inserted else { return nil }
            let fireDate = startsAt.addingTimeInterval(-leadTime.interval)
            guard fireDate > now else { return nil }
            return MatchReminder(
                identifier: identifier(matchID: candidate.matchID),
                matchID: candidate.matchID,
                fireDate: fireDate,
                title: title(for: candidate, leadTime: leadTime),
                body: candidate.eventName,
                teams: candidate.teams
            )
        }
        return Array(
            reminders
                .sorted { ($0.fireDate, $0.matchID) < ($1.fireDate, $1.matchID) }
                .prefix(limit)
        )
    }

    /// Teams saved in a pending request's `userInfo` (see `MatchReminderScheduler`).
    /// Nil for requests saved without them.
    static func teams(fromUserInfo userInfo: [AnyHashable: Any]) -> [MatchReminderCandidate.Team]? {
        guard let ids = userInfo["teamIDs"] as? [Int],
              let names = userInfo["teamNames"] as? [String],
              ids.count == names.count else { return nil }
        return zip(ids, names).map { MatchReminderCandidate.Team(id: $0 >= 0 ? $0 : nil, name: $1) }
    }

    static let matchIDKey = "matchID"

    /// The match a reminder is about, read back from its `userInfo`.
    static func matchID(fromUserInfo userInfo: [AnyHashable: Any]) -> Int? {
        userInfo[matchIDKey] as? Int
    }

    static func userInfo(for teams: [MatchReminderCandidate.Team]) -> [String: Any] {
        ["teamIDs": teams.map { $0.id ?? -1 }, "teamNames": teams.map(\.name)]
    }

    static func involvesFavorite(_ candidate: MatchReminderCandidate, favorites: [FavoriteTeam]) -> Bool {
        let matcher = FavoriteTeamMatcher(favorites)
        return candidate.teams.contains { matcher.matches(id: $0.id, name: $0.name) }
    }

    static func title(for candidate: MatchReminderCandidate, leadTime: MatchReminderLeadTime) -> String {
        let first = displayName(candidate.teams.first)
        let second = displayName(candidate.teams.dropFirst().first)
        return "\(first) vs \(second) \(leadTime.startsPhrase)"
    }

    private static func displayName(_ team: MatchReminderCandidate.Team?) -> String {
        let name = team?.name.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        return name.isEmpty ? "TBD" : name
    }
}

/// Schedules local notifications before favourite teams' matches.
///
/// Reminders are reconciled whenever upcoming matches load, the app comes to the
/// foreground, favourites change or the reminder settings change. Without fresh data it
/// plans from the cached upcoming list.
@MainActor
@Observable
final class MatchReminderScheduler {
    static let shared = MatchReminderScheduler()

    static let enabledKey = "matchReminders.enabled"
    static let leadTimeKey = "matchReminders.leadMinutes"

    private(set) var authorizationStatus: UNAuthorizationStatus = .notDetermined

    @ObservationIgnored private let center: UNUserNotificationCenter
    @ObservationIgnored private let defaults: UserDefaults
    @ObservationIgnored private var latestCandidates: [MatchReminderCandidate]?
    /// The one reconcile pass allowed to run at a time.
    @ObservationIgnored private var reconcileTask: Task<Void, Never>?
    /// Set by every request; a running pass loops until no request arrived meanwhile.
    @ObservationIgnored private var needsReconcile = false

    init(center: UNUserNotificationCenter = .current(), defaults: UserDefaults = .standard) {
        self.center = center
        self.defaults = defaults
    }

    var isEnabled: Bool { defaults.bool(forKey: Self.enabledKey) }

    var leadTime: MatchReminderLeadTime {
        defaults.object(forKey: Self.leadTimeKey) == nil
            ? .default
            : MatchReminderLeadTime(rawValue: defaults.integer(forKey: Self.leadTimeKey)) ?? .default
    }

    /// Whether notifications can be delivered (allowed, or allowed quietly).
    var canDeliver: Bool {
        switch authorizationStatus {
        case .authorized, .provisional, .ephemeral: true
        default: false
        }
    }

    func configure() {
        center.delegate = MatchReminderNotificationDelegate.shared
    }

    func refreshAuthorizationStatus() async {
        authorizationStatus = await center.notificationSettings().authorizationStatus
    }

    /// Asks for permission if it hasn't been asked yet. Returns whether reminders can be
    /// delivered afterwards.
    @discardableResult
    func requestAuthorization() async -> Bool {
        await refreshAuthorizationStatus()
        if authorizationStatus == .notDetermined {
            _ = try? await center.requestAuthorization(options: [.alert, .sound, .badge])
            await refreshAuthorizationStatus()
        }
        return canDeliver
    }

    /// Plans from a fresh upcoming-matches list.
    func update(upcoming matches: [V3Match]) {
        latestCandidates = matches.map(MatchReminderCandidate.init)
        Task { await reconcile() }
    }

    /// Brings pending reminders in line with the current settings, favourites and
    /// upcoming matches.
    ///
    /// Passes run one at a time, and a request that arrives during a pass triggers
    /// another pass that reads the latest state. So a pass planned from stale settings
    /// (say, before reminders were turned off) can't add requests after a newer one.
    func reconcile() async {
        needsReconcile = true
        if reconcileTask == nil {
            reconcileTask = Task {
                while needsReconcile {
                    needsReconcile = false
                    await reconcilePass(now: .now)
                }
                reconcileTask = nil
            }
        }
        await reconcileTask?.value
    }

    private func reconcilePass(now: Date) async {
        await refreshAuthorizationStatus()
        let pending = await center.pendingNotificationRequests()
            .filter { $0.identifier.hasPrefix(MatchReminderPlanner.identifierPrefix) }

        guard isEnabled, canDeliver else {
            if !isEnabled {
                center.removePendingNotificationRequests(withIdentifiers: pending.map(\.identifier))
            }
            return
        }

        let favorites = FavoriteTeamsStore.shared.teams
        if latestCandidates == nil, !favorites.isEmpty {
            await fetchUpcomingMatches()
        }

        guard let candidates = latestCandidates
            ?? ListCache.shared.load([V3Match].self, forKey: Self.upcomingCacheKey)?
                .map(MatchReminderCandidate.init)
        else {
            // No upcoming list at all (a cold launch after iOS purged the cache, and
            // offline): "no data" isn't "no matches", so keep what's scheduled, minus
            // reminders for teams that are no longer favourites.
            let unfollowed = favorites.isEmpty ? pending : pending.filter { request in
                guard let teams = MatchReminderPlanner.teams(fromUserInfo: request.content.userInfo) else {
                    return false
                }
                let candidate = MatchReminderCandidate(
                    matchID: 0, status: .scheduled, startsAt: nil, eventName: "", teams: teams
                )
                return !MatchReminderPlanner.involvesFavorite(candidate, favorites: favorites)
            }
            center.removePendingNotificationRequests(withIdentifiers: unfollowed.map(\.identifier))
            return
        }
        let desired = MatchReminderPlanner.plan(
            candidates: candidates,
            favorites: favorites,
            leadTime: leadTime,
            now: now
        )
        let desiredByID = Dictionary(desired.map { ($0.identifier, $0) }, uniquingKeysWith: { first, _ in first })

        var upToDate = Set<String>()
        var stale: [String] = []
        for request in pending {
            if let wanted = desiredByID[request.identifier], Self.request(request, matches: wanted) {
                upToDate.insert(request.identifier)
            } else {
                stale.append(request.identifier)
            }
        }
        center.removePendingNotificationRequests(withIdentifiers: stale)

        for reminder in desired where !upToDate.contains(reminder.identifier) {
            try? await center.add(Self.request(for: reminder))
        }
    }

    private static let upcomingCacheKey = "v3.matches.\(V3MatchQuery.upcoming.rawValue)"

    /// Loads the upcoming list when nothing this session has. The Matches tab only
    /// loads it while showing Upcoming, so someone whose default list is Results would
    /// otherwise get no reminders (or ones planned from a days-old saved list).
    private func fetchUpcomingMatches() async {
        guard let matches = try? await VLRAPIClient().fetchMatches(query: .upcoming) else { return }
        ListCache.shared.save(matches, forKey: Self.upcomingCacheKey)
        latestCandidates = matches.map(MatchReminderCandidate.init)
    }

    private static func request(_ request: UNNotificationRequest, matches reminder: MatchReminder) -> Bool {
        let fireDate = request.content.userInfo["fireDate"] as? Double
        let triggerZone = (request.trigger as? UNCalendarNotificationTrigger)?.dateComponents.timeZone
        return request.content.title == reminder.title
            && request.content.body == reminder.body
            && fireDate == reminder.fireDate.timeIntervalSince1970
            // Older requests used wall-clock components, which shift when the device
            // changes time zone; rebuild those.
            && triggerZone == triggerCalendar.timeZone
            // Requests saved before teams were stored are rebuilt so they carry them.
            && MatchReminderPlanner.teams(fromUserInfo: request.content.userInfo) != nil
    }

    /// Triggers pin an absolute instant: GMT components with the zone attached, so a
    /// reminder still fires at the match's start after the user changes time zone.
    private static let triggerCalendar: Calendar = {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = .gmt
        return calendar
    }()

    static func triggerComponents(for date: Date) -> DateComponents {
        var components = triggerCalendar.dateComponents(
            [.year, .month, .day, .hour, .minute, .second],
            from: date
        )
        components.calendar = triggerCalendar
        components.timeZone = triggerCalendar.timeZone
        return components
    }

    private static func request(for reminder: MatchReminder) -> UNNotificationRequest {
        let content = UNMutableNotificationContent()
        content.title = reminder.title
        content.body = reminder.body
        content.sound = .default
        content.threadIdentifier = "match-reminders"
        content.userInfo = MatchReminderPlanner.userInfo(for: reminder.teams).merging([
            MatchReminderPlanner.matchIDKey: reminder.matchID,
            "fireDate": reminder.fireDate.timeIntervalSince1970,
        ]) { _, new in new }
        let trigger = UNCalendarNotificationTrigger(
            dateMatching: triggerComponents(for: reminder.fireDate),
            repeats: false
        )
        return UNNotificationRequest(identifier: reminder.identifier, content: content, trigger: trigger)
    }
}

/// Shows match reminders as banners while the app is open too, and opens the match when one
/// is tapped.
final class MatchReminderNotificationDelegate: NSObject, UNUserNotificationCenterDelegate, Sendable {
    static let shared = MatchReminderNotificationDelegate()

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification
    ) async -> UNNotificationPresentationOptions {
        [.banner, .list, .sound]
    }

    // Not the `async` variant: that one calls UIKit's completion handler off the main
    // thread, which UIKit asserts against.
    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse,
        withCompletionHandler completionHandler: @escaping () -> Void
    ) {
        if response.actionIdentifier == UNNotificationDefaultActionIdentifier,
           let matchID = MatchReminderPlanner.matchID(
               fromUserInfo: response.notification.request.content.userInfo
           ) {
            Task { @MainActor in
                MatchRouter.shared.open(matchID: matchID, source: "match_reminder")
            }
        }
        completionHandler()
    }
}
