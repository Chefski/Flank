//
//  TeamSectionsViews.swift
//  Flank
//
//  The Schedule, Maps, Roster and Transfers sections of the team profile. Each one
//  loads the first time it is shown, since every request scrapes a vlr.gg page.
//

import Foundation
import SwiftUI

// MARK: - Models

struct V2TeamFixtureTeam: Decodable, Sendable {
    let name: String?
    let tag: String?
    let logo: String?
}

/// A card from the team page's match list (`/v2/team/{id}/schedule`).
struct V2TeamFixture: Decodable, Sendable {
    let matchID: String
    let url: String?
    /// Only the series line of the card, e.g. "UBQF"; the event name is not sent.
    let event: String?
    /// `yyyy/MM/dd` as vlr.gg renders it, in the zone vlr.gg chose for the scraper.
    let date: String?
    let time: String?
    let eta: String?
    let team1: V2TeamFixtureTeam
    let team2: V2TeamFixtureTeam

    enum CodingKeys: String, CodingKey {
        case url, event, date, time, eta, team1, team2
        case matchID = "match_id"
    }

    var numericID: Int? { Int(matchID) }
}

/// One row of `/v2/team/{id}/stats`.
struct V2TeamMapStat: Decodable, Sendable {
    let map: String
    let games: Int?
    let winPercent: String?
    let wins: Int?
    let losses: Int?
    let attackFirst: Int?
    let defenseFirst: Int?
    let attackRoundWinPercent: String?
    let attackRoundsWon: Int?
    let attackRoundsLost: Int?
    let defenseRoundWinPercent: String?
    let defenseRoundsWon: Int?
    let defenseRoundsLost: Int?

    enum CodingKeys: String, CodingKey {
        case map, games, wins, losses
        case winPercent = "win_pct"
        case attackFirst = "atk_first"
        case defenseFirst = "def_first"
        case attackRoundWinPercent = "atk_rwin_pct"
        case attackRoundsWon = "atk_rw"
        case attackRoundsLost = "atk_rl"
        case defenseRoundWinPercent = "def_rwin_pct"
        case defenseRoundsWon = "def_rw"
        case defenseRoundsLost = "def_rl"
    }
}

/// The single segment of `/v2/team/{id}/roster`. Its raw `transactions` list is ignored;
/// the Transfers section loads those itself.
struct V2TeamGroupedRoster: Decodable, Sendable {
    let active: [V2TeamRosterMember]?
    let staff: [V2TeamRosterMember]?
    let former: [V2TeamRosterMember]?
    let benched: [V2TeamRosterMember]?
}

struct V2TeamTransactionPlayer: Decodable, Sendable {
    let name: String?
    let id: String?
    let url: String?
    let avatar: String?
    let country: String?
}

/// One row of `/v2/team/{id}/transactions`.
struct V2TeamTransaction: Decodable, Sendable {
    let date: String?
    let action: String?
    let player: V2TeamTransactionPlayer?
    let role: String?
}

extension VLRAPIClient {
    func fetchTeamSchedule(id: Int) async throws -> [V2TeamFixture] {
        try await fetchV2(V2ProfileCollection<V2TeamFixture>.self, path: "team/\(id)/schedule").segments
    }

    func fetchTeamMapStats(id: Int, dateStart: String? = nil) async throws -> [V2TeamMapStat] {
        let queryItems = dateStart.map { [URLQueryItem(name: "date_start", value: $0)] } ?? []
        return try await fetchV2(
            V2ProfileCollection<V2TeamMapStat>.self,
            path: "team/\(id)/stats",
            queryItems: queryItems
        ).segments
    }

    func fetchTeamRoster(id: Int) async throws -> V2TeamGroupedRoster? {
        try await fetchV2(V2ProfileCollection<V2TeamGroupedRoster>.self, path: "team/\(id)/roster").segments.first
    }

    func fetchTeamTransactions(id: Int) async throws -> [V2TeamTransaction] {
        try await fetchV2(V2ProfileCollection<V2TeamTransaction>.self, path: "team/\(id)/transactions").segments
    }
}

// MARK: - State

enum TeamProfileSection: String, CaseIterable, Identifiable {
    case overview = "Overview"
    case schedule = "Schedule"
    case maps = "Maps"
    case roster = "Roster"
    case transfers = "Transfers"

    var id: Self { self }

    var title: LocalizedStringKey {
        switch self {
        case .overview: "Overview"
        case .schedule: "Schedule"
        case .maps: "Maps"
        case .roster: "Roster"
        case .transfers: "Transfers"
        }
    }
}

enum TeamMapStatsRange: String, CaseIterable, Identifiable, Sendable {
    case allTime = "All time"
    case pastYear = "Past year"
    case past90Days = "90 days"

    var id: Self { self }

    var title: LocalizedStringKey {
        switch self {
        case .allTime: "All time"
        case .pastYear: "Past year"
        case .past90Days: "Last 90 days"
        }
    }

    /// The `date_start` query value (`yyyy-MM-dd`), or nil for the whole history.
    ///
    /// Always Gregorian: `calendar` (the user's, which may be Buddhist or Japanese) only
    /// supplies the time zone.
    func dateStart(now: Date = .now, calendar userCalendar: Calendar = .current) -> String? {
        let calendar = Calendar.apiGregorian(timeZone: userCalendar.timeZone)
        let start: Date?
        switch self {
        case .allTime: return nil
        case .pastYear: start = calendar.date(byAdding: .year, value: -1, to: now)
        case .past90Days: start = calendar.date(byAdding: .day, value: -90, to: now)
        }
        guard let start else { return nil }
        let parts = calendar.dateComponents([.year, .month, .day], from: start)
        guard let year = parts.year, let month = parts.month, let day = parts.day else { return nil }
        return String(format: "%04d-%02d-%02d", year, month, day)
    }
}

enum TeamSectionState<Value: Sendable> {
    case idle
    case loading
    case loaded(Value)
    case failed(message: String, retryable: Bool)

    var isLoaded: Bool {
        if case .loaded = self { return true }
        return false
    }
}

@MainActor
final class TeamSectionsViewModel: ObservableObject {
    @Published private(set) var schedule: TeamSectionState<[V2TeamFixture]> = .idle
    @Published private(set) var roster: TeamSectionState<V2TeamGroupedRoster?> = .idle
    @Published private(set) var transactions: TeamSectionState<[V2TeamTransaction]> = .idle
    @Published private(set) var mapStats: [TeamMapStatsRange: TeamSectionState<[V2TeamMapStat]>] = [:]
    @Published var mapStatsRange: TeamMapStatsRange = .allTime
    /// Why the last pull-to-refresh of a section failed while its content stayed on
    /// screen, keyed like `sectionKey(_:)`. Cleared by the next successful load.
    @Published private(set) var refreshFailures: [String: RefreshFailure] = [:]

    private let teamID: Int
    private let client: VLRAPIClient
    private var inFlight: Set<String> = []

    init(teamID: Int, client: VLRAPIClient = .init()) {
        self.teamID = teamID
        self.client = client
    }

    func mapStatsState(for range: TeamMapStatsRange) -> TeamSectionState<[V2TeamMapStat]> {
        mapStats[range] ?? .idle
    }

    /// Loads a section the first time it is shown; later calls keep what is on screen.
    func load(_ section: TeamProfileSection) async {
        await load(section, forceRefresh: false)
    }

    /// Reloads a section in place, keeping loaded content if the refresh fails.
    func refresh(_ section: TeamProfileSection) async {
        await load(section, forceRefresh: true)
    }

    /// The key of the section's content on screen; Maps has one per period.
    func sectionKey(_ section: TeamProfileSection) -> String {
        section == .maps ? "maps.\(mapStatsRange.rawValue)" : section.rawValue
    }

    func refreshFailure(for section: TeamProfileSection) -> RefreshFailure? {
        refreshFailures[sectionKey(section)]
    }

    private func load(_ section: TeamProfileSection, forceRefresh: Bool) async {
        let client = client
        let teamID = teamID
        switch section {
        case .overview:
            return
        case .schedule:
            await run(
                key: sectionKey(.schedule),
                state: schedule,
                update: { self.schedule = $0 },
                forceRefresh: forceRefresh
            ) { try await client.fetchTeamSchedule(id: teamID) }
        case .maps:
            let range = mapStatsRange
            let dateStart = range.dateStart()
            await run(
                key: sectionKey(.maps),
                state: mapStatsState(for: range),
                update: { self.mapStats[range] = $0 },
                forceRefresh: forceRefresh
            ) { try await client.fetchTeamMapStats(id: teamID, dateStart: dateStart) }
        case .roster:
            await run(
                key: sectionKey(.roster),
                state: roster,
                update: { self.roster = $0 },
                forceRefresh: forceRefresh
            ) { try await client.fetchTeamRoster(id: teamID) }
        case .transfers:
            await run(
                key: sectionKey(.transfers),
                state: transactions,
                update: { self.transactions = $0 },
                forceRefresh: forceRefresh
            ) { try await client.fetchTeamTransactions(id: teamID) }
        }
    }

    private func run<Value: Sendable>(
        key: String,
        state: TeamSectionState<Value>,
        update: (TeamSectionState<Value>) -> Void,
        forceRefresh: Bool,
        operation: @escaping @Sendable () async throws -> Value
    ) async {
        let hasContent = state.isLoaded
        guard forceRefresh || !hasContent, !inFlight.contains(key) else { return }
        inFlight.insert(key)
        defer { inFlight.remove(key) }
        if !hasContent {
            update(.loading)
        }
        // Unstructured so switching sections mid-request doesn't throw the scrape away
        // and leave the section stuck loading; the result lands when it arrives.
        let result = await Task { await capturedProfileRequest(operation) }.value
        switch result {
        case .success(let value):
            refreshFailures[key] = nil
            update(.loaded(value))
        case .failure(let error):
            // A failed refresh keeps the section that is already on screen, with a notice.
            if hasContent {
                if error != .transport(.cancelled) {
                    refreshFailures[key] = RefreshFailure(error)
                }
                return
            }
            update(.failed(
                message: error.errorDescription ?? "This section is unavailable.",
                retryable: error.isRetryable
            ))
        }
    }
}

// MARK: - Section host

/// Shows one lazily loaded section and starts its request when it first appears.
struct TeamSectionContent: View {
    let section: TeamProfileSection
    let teamName: String
    let accent: Color
    @ObservedObject var viewModel: TeamSectionsViewModel

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            if let failure = viewModel.refreshFailure(for: section) {
                SavedDataNotice(
                    offlineText: "Offline — couldn’t refresh",
                    failedText: "Couldn’t refresh",
                    message: failure.message,
                    isOffline: failure.isOffline
                )
            }
            sectionBody
        }
        .task(id: viewModel.sectionKey(section)) { await viewModel.load(section) }
    }

    @ViewBuilder
    private var sectionBody: some View {
        switch section {
        case .overview:
            EmptyView()
        case .schedule:
            TeamSectionStateView(state: viewModel.schedule, failureTitle: "Schedule unavailable", retry: retry) {
                TeamScheduleView(fixtures: $0, teamName: teamName)
            } skeleton: {
                SkeletonCard(height: TeamScheduleView.cardHeight)
            }
        case .maps:
            TeamMapsView(
                state: viewModel.mapStatsState(for: viewModel.mapStatsRange),
                range: $viewModel.mapStatsRange,
                accent: accent,
                retry: retry
            )
        case .roster:
            TeamSectionStateView(state: viewModel.roster, failureTitle: "Roster unavailable", retry: retry) {
                TeamRosterView(roster: $0)
            } skeleton: {
                SkeletonRows(showsTrailing: false)
            }
        case .transfers:
            TeamSectionStateView(state: viewModel.transactions, failureTitle: "Transfers unavailable", retry: retry) {
                TeamTransfersView(transactions: $0)
            } skeleton: {
                SkeletonRows()
            }
        }
    }

    private func retry() {
        Task { await viewModel.refresh(section) }
    }
}

struct TeamSectionStateView<Value: Sendable, Content: View, Skeleton: View>: View {
    let state: TeamSectionState<Value>
    let failureTitle: LocalizedStringKey
    let retry: () -> Void
    @ViewBuilder let content: (Value) -> Content
    @ViewBuilder let skeleton: Skeleton

    var body: some View {
        switch state {
        case .idle, .loading:
            skeleton
        case .failed(let message, let retryable):
            FailureState(title: failureTitle, message: message, retryable: retryable, retry: retry)
        case .loaded(let value):
            content(value)
        }
    }
}

// MARK: - Schedule rules

enum TeamFixtureSchedule {
    struct Item {
        let fixture: V2TeamFixture
        let day: Date?
    }

    /// Rows that read the light match detail for an exact start time and status, beyond
    /// the ones dated today or earlier. Capped so a long list doesn't scrape a match
    /// page per row.
    static let hydratedRowLimit = 3

    /// The team page lists recent results alongside upcoming matches, without scores or
    /// a status, so this keeps cards dated from yesterday on (vlr.gg's dates can be a day
    /// behind the viewer's zone), soonest first. Undated cards go last.
    ///
    /// `calendar` is the user's and only supplies the time zone; vlr.gg's dates are
    /// Gregorian whatever calendar the user has.
    static func upcoming(
        _ fixtures: [V2TeamFixture],
        now: Date = .now,
        calendar userCalendar: Calendar = .current
    ) -> [Item] {
        let calendar = Calendar.apiGregorian(timeZone: userCalendar.timeZone)
        let today = calendar.startOfDay(for: now)
        let cutoff = calendar.date(byAdding: .day, value: -1, to: today) ?? today
        var seen = Set<String>()
        return fixtures
            .filter { seen.insert($0.matchID).inserted }
            .map { Item(fixture: $0, day: day(from: $0.date, calendar: calendar)) }
            .filter { item in item.day.map { $0 >= cutoff } ?? true }
            .enumerated()
            .sorted { lhs, rhs in
                switch (lhs.element.day, rhs.element.day) {
                case let (left?, right?) where left != right: left < right
                case (nil, _?): false
                case (_?, nil): true
                default: lhs.offset < rhs.offset
                }
            }
            .map(\.element)
    }

    /// Drops fixtures whose match detail says they're over, so yesterday's results
    /// don't show as upcoming.
    static func hidingCompleted(_ items: [Item], statuses: [String: V3MatchStatus]) -> [Item] {
        items.filter { statuses[$0.fixture.matchID] != .completed }
    }

    /// The first few rows, plus any dated today or earlier, since those may already
    /// be live or finished.
    static func shouldHydrate(
        _ item: Item,
        at index: Int,
        now: Date = .now,
        calendar userCalendar: Calendar = .current
    ) -> Bool {
        if index < hydratedRowLimit { return true }
        guard let day = item.day else { return false }
        let calendar = Calendar.apiGregorian(timeZone: userCalendar.timeZone)
        let today = calendar.startOfDay(for: now)
        return day <= today
    }

    /// Parses vlr.gg's `yyyy/MM/dd` (or `yyyy-MM-dd`) day into local midnight.
    ///
    /// Always Gregorian: `calendar` (the user's) only supplies the time zone.
    static func day(from value: String?, calendar userCalendar: Calendar = .current) -> Date? {
        guard let value = value?.trimmingCharacters(in: .whitespacesAndNewlines) else { return nil }
        let parts = value.split(whereSeparator: { $0 == "/" || $0 == "-" }).compactMap { Int($0) }
        guard parts.count == 3, parts[0] > 1900, (1...12).contains(parts[1]), (1...31).contains(parts[2]) else {
            return nil
        }
        let calendar = Calendar.apiGregorian(timeZone: userCalendar.timeZone)
        return calendar.date(from: DateComponents(year: parts[0], month: parts[1], day: parts[2]))
    }
}

enum TeamFixtureCountdown {
    static func text(to date: Date, now: Date) -> String {
        let seconds = Int(date.timeIntervalSince(now))
        guard seconds > 0 else { return String(localized: "Starting") }
        let days = seconds / 86_400
        let hours = (seconds % 86_400) / 3600
        let minutes = (seconds % 3600) / 60
        if days > 0 { return String(localized: "in \(days)d \(hours)h") }
        if hours > 0 { return String(localized: "in \(hours)h \(minutes)m") }
        return String(localized: "in \(max(minutes, 1))m")
    }

    static func dayText(for day: Date, calendar: Calendar = .current) -> String {
        if calendar.isDateInToday(day) { return String(localized: "Today") }
        if calendar.isDateInTomorrow(day) { return String(localized: "Tomorrow") }
        if calendar.isDateInYesterday(day) { return String(localized: "Yesterday") }
        let days = calendar.dateComponents([.day], from: calendar.startOfDay(for: .now), to: day).day ?? 0
        return days > 0 ? String(localized: "in \(days) days") : day.formatted(.dateTime.day().month(.abbreviated))
    }
}

// MARK: - Map numbers

enum TeamMapPercent {
    static func text(_ value: Double) -> String {
        value.formatted(.percent.precision(.fractionLength(0)))
    }

    /// Parses vlr.gg's "64%"; "-" (no games) gives nil.
    static func parse(_ value: String?) -> Double? {
        guard let value = value?.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: "%", with: ""),
              let number = Double(value) else { return nil }
        return number / 100
    }

    static func rate(won: Int?, lost: Int?, fallback: String?) -> Double? {
        let won = won ?? 0
        let lost = lost ?? 0
        if won + lost > 0 { return Double(won) / Double(won + lost) }
        return parse(fallback)
    }
}

extension V2TeamMapStat {
    var played: Int { max(games ?? 0, (wins ?? 0) + (losses ?? 0)) }
    var winRate: Double? { TeamMapPercent.rate(won: wins, lost: losses, fallback: winPercent) }
    var attackRoundRate: Double? {
        TeamMapPercent.rate(won: attackRoundsWon, lost: attackRoundsLost, fallback: attackRoundWinPercent)
    }
    var defenseRoundRate: Double? {
        TeamMapPercent.rate(won: defenseRoundsWon, lost: defenseRoundsLost, fallback: defenseRoundWinPercent)
    }
}
