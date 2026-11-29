//
//  Rankings.swift
//  Flank
//
//  Created by Patryk Radziszewski on 23/04/2024.
//

import Foundation

struct RankingsDataModel: Hashable, Codable {
    let status: Int
    let segments: [Rankings]
}

struct Rankings: Hashable, Codable {
    let rank: String
    let team: String
    /// VLR.GG team id, from API builds that send it. Older payloads omit it.
    var team_id: Int? = nil
    let country: String
    let last_played: String
    let last_played_team: String
    let last_played_team_logo: String
    let record: String
    let earnings: String
    let logo: String
    let logo_light: String?
    let logo_dark: String?
    var logoURL: URL? {
        return URL(string: "https:" + logo)
    }
}

/// Finds the VLR.GG id of a ranked team, which the rankings endpoint doesn't send,
/// so a ranking row can open the full team profile.
///
/// Looks the name up with the search endpoint once, then remembers the answer on
/// this device, so reopening a team costs no request.
@MainActor
enum RankedTeamDirectory {
    /// v2: v1 could hold guesses from a single non-matching search hit.
    static let defaultsKey = "rankedTeamIDs.v2"

    static func cachedID(for name: String, defaults: UserDefaults = .standard) -> Int? {
        let ids = defaults.dictionary(forKey: defaultsKey) as? [String: Int]
        return ids?[key(name)]
    }

    /// The team's id, or nil when search has no team by that name.
    static func resolveID(
        for name: String,
        client: VLRAPIClient = .init(),
        defaults: UserDefaults = .standard
    ) async throws -> Int? {
        if let cached = cachedID(for: name, defaults: defaults) {
            return cached
        }
        let results = try await client.search(name)
        guard let id = bestTeamID(named: name, in: results) else { return nil }
        var ids = defaults.dictionary(forKey: defaultsKey) as? [String: Int] ?? [:]
        ids[key(name)] = id
        defaults.set(ids, forKey: defaultsKey)
        return id
    }

    /// The one hit whose name equals `name` (ignoring case and accents), preferring
    /// active teams. Nil rather than a guess when no hit matches exactly or several
    /// teams share the name, so a ranking never opens (and caches) the wrong team.
    nonisolated static func bestTeamID(named name: String, in results: V2SearchResults) -> Int? {
        let target = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let teams = results.teams.compactMap { SearchEntity($0, category: .teams) }
        let exact = teams.filter {
            $0.name.compare(target, options: [.caseInsensitive, .diacriticInsensitive]) == .orderedSame
        }
        let active = exact.filter { !$0.isInactive }
        let pool = active.isEmpty ? exact : active
        return pool.count == 1 ? pool[0].vlrID : nil
    }

    private static func key(_ name: String) -> String {
        name.trimmingCharacters(in: .whitespacesAndNewlines)
            .folding(options: [.caseInsensitive, .diacriticInsensitive], locale: nil)
    }
}

@MainActor
final class ShowRankings: ObservableObject {
    @Published private(set) var rankings: [Rankings] = []
    @Published private(set) var state: ListLoadState = .idle

    private let legacyCacheKey = "cachedRankings"
    /// Bumped per fetch so a slower, older request (e.g. a pull-to-refresh for the
    /// previous region) can't overwrite the selection the user switched to.
    private var latestRequest = 0
    private let cache: ListCache

    init(cache: ListCache = .shared) {
        self.cache = cache
    }

    private func cacheKey(for region: String) -> String {
        "cachedRankings.\(region)"
    }

    private func loadCachedRankings(for region: String) {
        if let cachedRankings = cache.load([Rankings].self, forKey: cacheKey(for: region)),
           !cachedRankings.isEmpty {
            rankings = cachedRankings
            return
        }

        let defaultRegion = UserDefaults.standard.string(forKey: "defaultRegion") ?? "na"
        if region == defaultRegion,
           let cachedRankings = cache.load([Rankings].self, forKey: legacyCacheKey),
           !cachedRankings.isEmpty {
            rankings = cachedRankings
            return
        }

        rankings = []
    }
    
    private func cacheRankings(for region: String) {
        guard !rankings.isEmpty else {
            return
        }

        cache.save(rankings, forKey: cacheKey(for: region))
    }
    
    func fetch(for region: String) async {
        latestRequest += 1
        let request = latestRequest
        loadCachedRankings(for: region)
        state = rankings.isEmpty ? .loading : .loaded

        do {
            let response = try await VLRAPI.fetch(
                RankingsDataModel.self,
                path: "rankings",
                queryItems: [URLQueryItem(name: "region", value: region)]
            )
            try Task.checkCancellation()
            guard request == latestRequest else { return }

            guard !response.segments.isEmpty else {
                if rankings.isEmpty {
                    Analytics.track(.loadFailed(surface: "rankings", category: .invalidResponse, retryable: true))
                    state = .empty
                }
                return
            }

            rankings = response.segments
            state = .loaded
            cacheRankings(for: region)
        } catch is CancellationError {
            return
        } catch {
            guard !Task.isCancelled, request == latestRequest else { return }
            state = .afterFailure(error, hasContent: !rankings.isEmpty, surface: "rankings")
        }
    }
}
