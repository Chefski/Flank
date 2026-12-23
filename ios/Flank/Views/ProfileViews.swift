//
//  ProfileViews.swift
//  Flank
//

import Foundation
import SwiftUI

struct V2ProfileCollection<Value: Decodable & Sendable>: Decodable, Sendable {
    let segments: [Value]
}

struct V2TeamRating: Decodable, Sendable {
    let rank: String?
    let rating: String?
    let peakRating: String?
    let streak: String?

    enum CodingKeys: String, CodingKey {
        case rank, rating, streak
        case peakRating = "peak_rating"
    }

    /// The API's `streak` is the team's win–loss record, as "103W 61L" (or "103W61L" from
    /// older deployments). Shown like the rankings list does: "103–61".
    var record: String? {
        guard let streak = streak.nilIfBlank else { return nil }
        guard let match = streak.wholeMatch(of: /(\d+)\s*W\s*(\d+)\s*L/) else { return streak }
        return "\(match.1)–\(match.2)"
    }
}

struct V2TeamRosterMember: Decodable, Sendable {
    let id: String?
    let url: String?
    let alias: String
    let realName: String?
    let avatar: String?
    let country: String?
    let isCaptain: Bool?
    let role: String?
    let isStaff: Bool?
    /// Only sent by `/v2/team/{id}/roster` for former and benched members.
    let dateJoined: String?
    let dateLeft: String?

    enum CodingKeys: String, CodingKey {
        case id, url, alias, avatar, country, role
        case realName = "real_name"
        case isCaptain = "is_captain"
        case isStaff = "is_staff"
        case dateJoined = "date_joined"
        case dateLeft = "date_left"
    }

    var identityKey: String { id ?? url ?? alias }
}

struct V2EventPlacement: Decodable, Sendable {
    let event: String
    let series: String?
    let placement: String?
    let prize: String?
    let team: String?
    let date: String?
    let url: String?

    var identityKey: String {
        "\(url ?? "")|\(event)|\(series ?? "")|\(placement ?? "")|\(team ?? "")|\(date ?? "")"
    }
}

struct V2TeamProfile: Decodable, Sendable {
    let id: String
    let name: String
    let tag: String?
    let logo: String?
    let logoLight: String?
    let logoDark: String?
    let country: String?
    let countryName: String?
    let rating: V2TeamRating?
    let roster: [V2TeamRosterMember]?
    let eventPlacements: [V2EventPlacement]?
    let totalWinnings: String?

    enum CodingKeys: String, CodingKey {
        case id, name, tag, logo, country, rating, roster
        case logoLight = "logo_light"
        case logoDark = "logo_dark"
        case countryName = "country_name"
        case eventPlacements = "event_placements"
        case totalWinnings = "total_winnings"
    }
}

struct V2PlayerTeam: Decodable, Sendable {
    let name: String?
    let joined: String?
}

struct V2PlayerAgentStat: Decodable, Sendable {
    let agent: String
    let usagePercent: String?
    let rating: String?
    let averageCombatScore: String?
    let killDeathRatio: String?
    let averageDamagePerRound: String?

    enum CodingKeys: String, CodingKey {
        case agent, rating
        case usagePercent = "usage_pct"
        case averageCombatScore = "acs"
        case killDeathRatio = "kd"
        case averageDamagePerRound = "adr"
    }
}

struct V2PlayerProfile: Decodable, Sendable {
    let id: String
    let name: String
    let realName: String?
    let avatar: String?
    let country: String?
    let currentTeam: V2PlayerTeam?
    let agentStats: [V2PlayerAgentStat]?
    let eventPlacements: [V2EventPlacement]?
    let totalWinnings: String?

    enum CodingKeys: String, CodingKey {
        case id, name, avatar, country
        case realName = "real_name"
        case currentTeam = "current_team"
        case agentStats = "agent_stats"
        case eventPlacements = "event_placements"
        case totalWinnings = "total_winnings"
    }
}

struct V2ProfileMatchTeam: Decodable, Sendable {
    let name: String
    let logo: String?
}

/// The tidier copy of a match that newer API builds nest inside each row.
struct V2ProfileMatchListing: Decodable, Sendable {
    struct Event: Decodable, Sendable {
        let name: String?
        let stage: String?
        let series: String?
    }

    struct Team: Decodable, Sendable {
        let name: String?
        let logo: String?
    }

    struct Display: Decodable, Sendable {
        let date: String?
    }

    let event: Event?
    let teams: [Team]?
    let display: Display?
}

struct V2ProfileMatch: Decodable, Sendable {
    let matchID: String
    let url: String?
    let event: String?
    let date: String?
    let time: String?
    let team1: V2ProfileMatchTeam
    let team2: V2ProfileMatchTeam
    let score: String?
    let result: String?
    let listing: V2ProfileMatchListing?

    enum CodingKeys: String, CodingKey {
        case url, event, date, time, score, result, team1, team2
        case matchID = "match_id"
        case listing = "match"
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        matchID = try container.decode(String.self, forKey: .matchID)
        url = try container.decodeIfPresent(String.self, forKey: .url)
        event = try container.decodeIfPresent(String.self, forKey: .event)
        date = try container.decodeIfPresent(String.self, forKey: .date)
        time = try container.decodeIfPresent(String.self, forKey: .time)
        team1 = try container.decode(V2ProfileMatchTeam.self, forKey: .team1)
        team2 = try container.decode(V2ProfileMatchTeam.self, forKey: .team2)
        score = try container.decodeIfPresent(String.self, forKey: .score)
        result = try container.decodeIfPresent(String.self, forKey: .result)
        // Only makes the row nicer, so it must never cost the row.
        listing = try? container.decodeIfPresent(V2ProfileMatchListing.self, forKey: .listing)
    }

    var identityKey: String { matchID }
    var numericID: Int? { Int(matchID) }
}

extension VLRAPIClient {
    func fetchTeamProfile(id: Int) async throws -> V2TeamProfile? {
        let data = try await fetchV2(
            V2ProfileCollection<V2TeamProfile>.self,
            path: "team",
            queryItems: [
                URLQueryItem(name: "id", value: String(id)),
                URLQueryItem(name: "q", value: "profile")
            ]
        )
        guard let profile = data.segments.first else { return nil }
        guard Int(profile.id) == id else { throw VLRAPIError.invalidResponse }
        return profile
    }

    func fetchTeamMatches(id: Int) async throws -> [V2ProfileMatch] {
        let data = try await fetchV2(
            V2ProfileCollection<V2ProfileMatch>.self,
            path: "team",
            queryItems: [
                URLQueryItem(name: "id", value: String(id)),
                URLQueryItem(name: "q", value: "matches"),
                URLQueryItem(name: "page", value: "1")
            ]
        )
        return data.segments
    }

    func fetchPlayerProfile(id: Int) async throws -> V2PlayerProfile? {
        let data = try await fetchV2(
            V2ProfileCollection<V2PlayerProfile>.self,
            path: "player",
            queryItems: [
                URLQueryItem(name: "id", value: String(id)),
                URLQueryItem(name: "q", value: "profile"),
                URLQueryItem(name: "timespan", value: "90d")
            ]
        )
        guard let profile = data.segments.first else { return nil }
        guard Int(profile.id) == id else { throw VLRAPIError.invalidResponse }
        return profile
    }

    func fetchPlayerMatches(id: Int) async throws -> [V2ProfileMatch] {
        let data = try await fetchV2(
            V2ProfileCollection<V2ProfileMatch>.self,
            path: "player",
            queryItems: [
                URLQueryItem(name: "id", value: String(id)),
                URLQueryItem(name: "q", value: "matches"),
                URLQueryItem(name: "page", value: "1")
            ]
        )
        return data.segments
    }
}

func capturedProfileRequest<Value: Sendable>(
    _ operation: @escaping @Sendable () async throws -> Value
) async -> Result<Value, VLRAPIError> {
    do {
        return .success(try await operation())
    } catch is CancellationError {
        return .failure(.transport(.cancelled))
    } catch let error as VLRAPIError {
        return .failure(error)
    } catch {
        return .failure(.requestFailed(error.localizedDescription))
    }
}

@MainActor
final class TeamProfileViewModel: ObservableObject {
    enum State {
        case idle
        case loading
        case loaded(
            profile: V2TeamProfile?,
            matches: [V2ProfileMatch],
            profileIssue: String?,
            matchIssue: String?
        )
        case failed(message: String, retryable: Bool)
    }

    @Published private(set) var state: State = .idle

    private let teamID: Int
    private let client: VLRAPIClient

    init(teamID: Int, client: VLRAPIClient = .init()) {
        self.teamID = teamID
        self.client = client
    }

    /// Loads the profile once; later calls (e.g. when the view reappears) keep what is
    /// on screen. `forceRefresh` reloads in place and keeps loaded content if it fails.
    func load(forceRefresh: Bool = false) async {
        let hasContent: Bool
        if case .loaded = state { hasContent = true } else { hasContent = false }
        guard forceRefresh || !hasContent else { return }
        if !hasContent {
            state = .loading
        }
        let client = client
        let teamID = teamID
        async let profileResult = capturedProfileRequest { try await client.fetchTeamProfile(id: teamID) }
        async let matchResult = capturedProfileRequest { try await client.fetchTeamMatches(id: teamID) }
        let (profile, matches) = await (profileResult, matchResult)
        guard !Task.isCancelled else { return }
        let resolved = Self.resolve(profile: profile, matches: matches)
        if hasContent, case .failed = resolved {
            // A failed refresh keeps the profile that is already on screen.
            return
        }
        state = resolved
    }

    private static func resolve(
        profile: Result<V2TeamProfile?, VLRAPIError>,
        matches: Result<[V2ProfileMatch], VLRAPIError>
    ) -> State {
        let value = try? profile.get()
        let matchValues = (try? matches.get()) ?? []
        let profileError = profile.failure
        let matchError = matches.failure
        let resolvedProfile = value ?? nil

        if (profileError != nil || resolvedProfile == nil), matchError != nil {
            return .failed(
                message: profileError?.errorDescription ?? matchError?.errorDescription ?? "Team data is unavailable.",
                retryable: profileError?.isRetryable == true || matchError?.isRetryable == true
            )
        }
        return .loaded(
            profile: resolvedProfile,
            matches: matchValues,
            profileIssue: profileError?.errorDescription ?? (resolvedProfile == nil ? "No profile details were returned." : nil),
            matchIssue: matchError?.errorDescription
        )
    }
}

@MainActor
final class PlayerProfileViewModel: ObservableObject {
    enum State {
        case idle
        case loading
        case loaded(
            profile: V2PlayerProfile?,
            matches: [V2ProfileMatch],
            profileIssue: String?,
            matchIssue: String?
        )
        case failed(message: String, retryable: Bool)
    }

    @Published private(set) var state: State = .idle

    private let playerID: Int
    private let client: VLRAPIClient

    init(playerID: Int, client: VLRAPIClient = .init()) {
        self.playerID = playerID
        self.client = client
    }

    /// Loads the profile once; later calls (e.g. when the view reappears) keep what is
    /// on screen. `forceRefresh` reloads in place and keeps loaded content if it fails.
    func load(forceRefresh: Bool = false) async {
        let hasContent: Bool
        if case .loaded = state { hasContent = true } else { hasContent = false }
        guard forceRefresh || !hasContent else { return }
        if !hasContent {
            state = .loading
        }
        let client = client
        let playerID = playerID
        async let profileResult = capturedProfileRequest { try await client.fetchPlayerProfile(id: playerID) }
        async let matchResult = capturedProfileRequest { try await client.fetchPlayerMatches(id: playerID) }
        let (profile, matches) = await (profileResult, matchResult)
        guard !Task.isCancelled else { return }
        let resolved = Self.resolve(profile: profile, matches: matches)
        if hasContent, case .failed = resolved {
            // A failed refresh keeps the profile that is already on screen.
            return
        }
        state = resolved
    }

    private static func resolve(
        profile: Result<V2PlayerProfile?, VLRAPIError>,
        matches: Result<[V2ProfileMatch], VLRAPIError>
    ) -> State {
        let value = try? profile.get()
        let matchValues = (try? matches.get()) ?? []
        let profileError = profile.failure
        let matchError = matches.failure
        let resolvedProfile = value ?? nil

        if (profileError != nil || resolvedProfile == nil), matchError != nil {
            return .failed(
                message: profileError?.errorDescription ?? matchError?.errorDescription ?? "Player data is unavailable.",
                retryable: profileError?.isRetryable == true || matchError?.isRetryable == true
            )
        }
        return .loaded(
            profile: resolvedProfile,
            matches: matchValues,
            profileIssue: profileError?.errorDescription ?? (resolvedProfile == nil ? "No profile details were returned." : nil),
            matchIssue: matchError?.errorDescription
        )
    }
}

private extension Result {
    var failure: Failure? {
        if case .failure(let error) = self { return error }
        return nil
    }
}

// MARK: - Team

struct TeamProfileView: View {
    @StateObject private var viewModel: TeamProfileViewModel
    @StateObject private var sectionsViewModel: TeamSectionsViewModel
    @State private var selectedSection: TeamProfileSection = .overview
    @State private var reloadToken = 0
    @State private var scrollPosition = ScrollPosition(edge: .top)
    @State private var areTabsStuck = false
    @State private var headerHeight: CGFloat = 0
    @State private var pageHeight: CGFloat = 0
    /// The team's own colour, for the bars on Maps. Nil when its logo is black and white.
    @State private var accent: Color?

    private let teamID: Int
    private let fallbackName: String
    private let fallbackLogo: String?

    init(
        teamID: Int,
        name: String,
        logo: String? = nil,
        client: VLRAPIClient = .init()
    ) {
        self.teamID = teamID
        fallbackName = name
        fallbackLogo = logo
        _viewModel = StateObject(wrappedValue: TeamProfileViewModel(teamID: teamID, client: client))
        _sectionsViewModel = StateObject(wrappedValue: TeamSectionsViewModel(teamID: teamID, client: client))
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                header
                    .padding(.horizontal, Space.gutter)
                    .onGeometryChange(for: CGFloat.self, of: \.size.height) { headerHeight = $0 }
                if case .failed(let message, let retryable) = viewModel.state {
                    FailureState(title: "Team unavailable", message: message, retryable: retryable) {
                        reloadToken += 1
                    }
                    .padding(.horizontal, Space.gutter)
                } else {
                    tabs
                        .sticksToTop()
                    sections
                }
            }
        }
        .scrollIndicators(.hidden)
        .scrollPosition($scrollPosition)
        .onScrollGeometryChange(for: Bool.self) { geometry in
            headerHeight > 0 && geometry.contentOffset.y + geometry.contentInsets.top > headerHeight
        } action: { _, isStuck in
            areTabsStuck = isStuck
        }
        .onGeometryChange(for: CGFloat.self, of: \.size.height) { pageHeight = $0 }
        .refreshable {
            if selectedSection == .overview {
                await viewModel.load(forceRefresh: true)
            } else {
                await sectionsViewModel.refresh(selectedSection)
            }
        }
        .detailScreen(title: displayName, picture: {
            TeamMark(image: image, name: displayName, size: 28)
        })
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                FavoriteTeamButton(teamID: teamID, name: displayName, logo: displayLogo)
            }
            // The star draws its own circle; the system's glass around it would double up.
            .sharedBackgroundVisibility(.hidden)
            externalLink(path: "/team/\(teamID)", label: "View team on VLR.GG")
        }
        .task(id: reloadToken) { await viewModel.load() }
        .task(id: image) {
            let color = MatchCardColor.fill(from: await LogoColorSampler.colors(for: image.preferred(for: .dark)))
            if !Task.isCancelled { accent = color }
        }
        .onChange(of: displayName, initial: true) { _, name in
            FavoriteTeamsStore.shared.refreshDetails(teamID: teamID, name: name, logo: displayLogo)
        }
        .onChange(of: selectedSection) {
            // A new section starts at its top, with the tabs left where they are.
            if areTabsStuck { scrollPosition.scrollTo(y: headerHeight) }
        }
    }

    // MARK: Header

    private var header: some View {
        VStack(alignment: .leading, spacing: 0) {
            TeamProfileHeader(name: displayName, line: summary, image: image, isLoading: isLoading)
            if isLoading {
                SkeletonTiles(count: 3)
            } else if let rating = loadedProfile?.rating, rating.hasNumbers {
                StatGrid {
                    if let record = rating.record { StatTile(value: record, label: "Record") }
                    if let rate = rating.winRate { StatTile(value: TeamMapPercent.text(rate), label: "Win rate") }
                    if let points = rating.rating.nilIfBlank { StatTile(value: points, label: "Rating") }
                }
            }
        }
        .padding(.bottom, 4)
    }

    private var summary: String? {
        guard let profile = loadedProfile else { return nil }
        let country = profile.country?.lowercased() == "un" ? nil : (profile.countryName ?? profile.country).nilIfBlank
        return [profile.rating?.rank.nilIfBlank.map { String(localized: "Rank \($0)") }, country]
            .compactMap { $0 }
            .joined(separator: " · ")
            .nilIfBlank
    }

    private var tabs: some View {
        ChipPicker("Team profile section", options: TeamProfileSection.allCases, selection: $selectedSection) {
            Text($0.title)
        }
        // Keeps the pills clear of the bar's soft edge once they are stuck under it.
        .padding(.top, 18)
        .padding(.bottom, 8)
        .background(Color.canvas)
        .overlay(alignment: .bottom) {
            LinearGradient(colors: [.canvas, .canvas.opacity(0)], startPoint: .top, endPoint: .bottom)
                .frame(height: 16)
                .offset(y: 16)
                .opacity(areTabsStuck ? 1 : 0)
                .allowsHitTesting(false)
        }
    }

    // MARK: Sections

    private var sections: some View {
        DirectionalSwitcher(selection: selectedSection, order: TeamProfileSection.allCases) { section in
            VStack(alignment: .leading, spacing: Space.section) {
                if section == .overview {
                    overview
                } else {
                    TeamSectionContent(
                        section: section,
                        teamName: displayName,
                        accent: accent ?? .ink,
                        viewModel: sectionsViewModel
                    )
                }
            }
            .padding(.horizontal, Space.gutter)
            .padding(.top, 16)
            .padding(.bottom, Space.section)
            // At least a page tall, so a short section can't drag stuck tabs back down.
            .frame(maxWidth: .infinity, minHeight: max(0, pageHeight - 60), alignment: .top)
        }
    }

    @ViewBuilder
    private var overview: some View {
        if case .loaded(let profile, let matches, let profileIssue, let matchIssue) = viewModel.state {
            if let profileIssue { Notice("Team details unavailable", detail: profileIssue) }
            if let matchIssue { Notice("Recent matches unavailable", detail: matchIssue) }
            if let profile { TeamLineup(members: profile.roster ?? []) }
            if matchIssue == nil { RecentMatchesSection(matches: matches) }
            if let profile {
                EventResultsSection(placements: profile.eventPlacements ?? [])
                ProfileFacts(facts: [
                    ("Short name", profile.tag),
                    ("Peak rating", profile.rating?.peakRating),
                    ("Prize money", profile.totalWinnings)
                ])
            }
        } else {
            SkeletonRows()
        }
    }

    // MARK: Profile

    private var isLoading: Bool {
        switch viewModel.state {
        case .idle, .loading: true
        case .loaded, .failed: false
        }
    }

    private var loadedProfile: V2TeamProfile? {
        if case .loaded(let profile, _, _, _) = viewModel.state { return profile }
        return nil
    }

    private var displayName: String {
        (loadedProfile?.name).nilIfBlank ?? fallbackName
    }

    private var image: V3Image {
        V3Image(
            url: ProfilePicture.real(loadedProfile?.logo ?? fallbackLogo),
            lightURL: ProfilePicture.real(loadedProfile?.logoLight),
            darkURL: ProfilePicture.real(loadedProfile?.logoDark)
        )
    }

    /// The logo saved with a favourite. Match lists show logos on a dark card, so this
    /// prefers the dark variant like they do.
    private var displayLogo: String? {
        VLRAPI.preferredLogo(
            fallback: loadedProfile?.logo ?? fallbackLogo,
            light: loadedProfile?.logoLight,
            dark: loadedProfile?.logoDark,
            for: .dark
        )
    }
}

private extension V2TeamRating {
    var winRate: Double? {
        guard let match = streak?.firstMatch(of: /(\d+)\s*W\s*(\d+)\s*L/),
              let wins = Double(match.1), let losses = Double(match.2), wins + losses > 0 else { return nil }
        return wins / (wins + losses)
    }

    var hasNumbers: Bool { record != nil || rating.nilIfBlank != nil }
}

/// The team's players as a row of faces. Coaches and everyone else are on Roster.
private struct TeamLineup: View {
    let members: [V2TeamRosterMember]

    @ScaledMetric(relativeTo: .subheadline) private var faceWidth: CGFloat = 76

    var body: some View {
        let players = members.filter { !$0.isStaffMember }
        VStack(alignment: .leading, spacing: 16) {
            SectionTitle("Players")
            if players.isEmpty {
                ProfileNothing("No players listed.")
            } else {
                ScrollView(.horizontal) {
                    HStack(alignment: .top, spacing: 12) {
                        ForEach(players, id: \.identityKey) { player in
                            if let id = player.id.flatMap(Int.init) {
                                NavigationLink {
                                    PlayerProfileView(playerID: id, name: player.alias)
                                } label: {
                                    face(player)
                                }
                                .buttonStyle(PressableStyle(.card))
                                .accessibilityHint("Opens the player")
                            } else {
                                face(player)
                            }
                        }
                    }
                }
                .scrollIndicators(.hidden)
                .contentMargins(.horizontal, Space.gutter, for: .scrollContent)
                .padding(.horizontal, -Space.gutter)
            }
        }
    }

    private func face(_ player: V2TeamRosterMember) -> some View {
        VStack(spacing: 8) {
            RoundThumb(.person, url: ProfilePicture.real(player.avatar), name: player.alias, size: 72)
            Text(player.alias)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(Color.ink)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
        }
        .frame(width: max(faceWidth, 76))
        .contentShape(.rect)
        .accessibilityElement(children: .combine)
    }
}

// MARK: - Player

struct PlayerProfileView: View {
    @StateObject private var viewModel: PlayerProfileViewModel
    @State private var reloadToken = 0

    private let playerID: Int
    private let fallbackName: String

    init(
        playerID: Int,
        name: String,
        client: VLRAPIClient = .init()
    ) {
        self.playerID = playerID
        fallbackName = name
        _viewModel = StateObject(wrappedValue: PlayerProfileViewModel(playerID: playerID, client: client))
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                ProfileHero(name: displayName, line: summary, isLoading: isLoading) { photo(size: 104) }
                VStack(alignment: .leading, spacing: Space.section) { content }
            }
            .padding(.horizontal, Space.gutter)
            .padding(.bottom, Space.section)
        }
        .scrollIndicators(.hidden)
        .refreshable { await viewModel.load(forceRefresh: true) }
        .detailScreen(title: displayName, picture: {
            photo(size: 28)
        })
        .toolbar {
            externalLink(path: "/player/\(playerID)", label: "View player on VLR.GG")
        }
        .task(id: reloadToken) { await viewModel.load() }
    }

    @ViewBuilder
    private func photo(size: CGFloat) -> some View {
        if isLoading {
            // Not the initial, which would flash before every photo.
            Circle()
                .fill(Color.surface)
                .frame(width: size, height: size)
        } else {
            RoundThumb(.person, url: ProfilePicture.real(loadedProfile?.avatar), name: displayName, size: size)
        }
    }

    @ViewBuilder
    private var content: some View {
        switch viewModel.state {
        case .idle, .loading:
            SkeletonTiles(count: 3)
            SkeletonRows()
        case .failed(let message, let retryable):
            FailureState(title: "Player unavailable", message: message, retryable: retryable) {
                reloadToken += 1
            }
        case .loaded(let profile, let matches, let profileIssue, let matchIssue):
            if let profileIssue { Notice("Player details unavailable", detail: profileIssue) }
            if let matchIssue { Notice("Recent matches unavailable", detail: matchIssue) }
            headline(profile: profile, matches: matches)
            if let profile { PlayerAgentsSection(stats: profile.agentStats ?? []) }
            if matchIssue == nil { RecentMatchesSection(matches: matches) }
            if let profile {
                EventResultsSection(placements: profile.eventPlacements ?? [])
                ProfileFacts(facts: [
                    ("Name", profile.realName),
                    ("Country", ProfileText.countryName(profile.country)),
                    ("Team", profile.currentTeam?.name),
                    ("On the team", profile.currentTeam?.joined.map(ProfileText.sentenceCase)),
                    ("Prize money", profile.totalWinnings)
                ])
            }
        }
    }

    /// VLR.GG has no overall number for a player here, so these are the three things the
    /// page does know for sure.
    @ViewBuilder
    private func headline(profile: V2PlayerProfile?, matches: [V2ProfileMatch]) -> some View {
        let form = matches.prefix(10).compactMap(\.outcome)
        let agent = profile?.agentStats?.first?.agent.nilIfBlank
        let winnings = profile?.totalWinnings.nilIfBlank
        if !form.isEmpty || agent != nil || winnings != nil {
            StatGrid {
                if let agent { StatTile(value: AgentMark.displayName(agent), label: "Top agent") }
                if !form.isEmpty {
                    let wins = form.count { $0 == .won }
                    StatTile(value: "\(wins)–\(form.count - wins)", label: "Last \(form.count)")
                }
                if let winnings { StatTile(value: ProfileText.shortMoney(winnings), label: "Prize money") }
            }
        }
    }

    private var isLoading: Bool {
        switch viewModel.state {
        case .idle, .loading: true
        case .loaded, .failed: false
        }
    }

    private var loadedProfile: V2PlayerProfile? {
        if case .loaded(let profile, _, _, _) = viewModel.state { return profile }
        return nil
    }

    private var displayName: String {
        (loadedProfile?.name).nilIfBlank ?? fallbackName
    }

    private var summary: String? {
        [loadedProfile?.currentTeam?.name.nilIfBlank, ProfileText.countryName(loadedProfile?.country)]
            .compactMap { $0 }
            .joined(separator: " · ")
            .nilIfBlank
    }
}

@ToolbarContentBuilder
@MainActor
private func externalLink(path: String, label: LocalizedStringKey) -> some ToolbarContent {
    ToolbarItem(placement: .topBarTrailing) {
        if let url = VLRAPI.pageURL(from: path) {
            Link(destination: url) { Label(label, systemImage: "arrow.up.right") }
                .accessibilityHint("Opens VLR.GG")
        }
    }
}
