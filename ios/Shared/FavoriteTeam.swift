//
//  FavoriteTeam.swift
//  Flank
//
//  Built into both the app and the widget extension.
//

import Foundation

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

    /// Reads the list `FavoriteTeamsStore` saves; empty when there is none.
    static func decode(_ data: Data?) -> [FavoriteTeamRecord] {
        guard let data else { return [] }
        return (try? JSONDecoder.favorites.decode([FavoriteTeamRecord].self, from: data)) ?? []
    }

    /// The favourites in a saved list, sorted by name.
    static func favorites(from data: Data?) -> [FavoriteTeam] {
        favorites(in: decode(data))
    }

    static func favorites(in records: [FavoriteTeamRecord]) -> [FavoriteTeam] {
        records
            .filter(\.isFavorite)
            .map { FavoriteTeam(id: $0.id, name: $0.name, logo: $0.logo) }
            .sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
    }
}

extension JSONEncoder {
    static var favorites: JSONEncoder {
        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .secondsSince1970
        encoder.outputFormatting = .sortedKeys
        return encoder
    }
}

extension JSONDecoder {
    static var favorites: JSONDecoder {
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .secondsSince1970
        return decoder
    }
}
