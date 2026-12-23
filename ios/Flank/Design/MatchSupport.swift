//
//  MatchSupport.swift
//  Flank
//
//  Names, flags and logos every match view shares.
//

import SwiftUI

extension V3Match {
    /// The full event name with its stage and series, for card accessibility labels.
    var accessibilityEventDescription: String {
        [event.name, event.stage, event.series]
            .compactMap { $0?.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
            .joined(separator: ", ")
    }
}

/// Shorter event names for space-constrained rows.
enum EventNameFormatter {
    /// Drops the "VCT 2027: " style circuit prefix that every top-tier event shares, so
    /// cards show the part that tells events apart ("EMEA Kickoff - Europe Qualifier
    /// Playoffs"). Other circuits (Challengers, Game Changers) keep their prefix, which
    /// is what tells their tier apart. Use the full name in accessibility labels.
    static func cardName(_ name: String) -> String {
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let range = trimmed.range(
            of: #"^(VCT|Champions Tour)\s+(\d{4}|\d{2})\s*:\s*"#,
            options: [.regularExpression, .caseInsensitive]
        ) else {
            return trimmed
        }
        let remainder = trimmed[range.upperBound...].trimmingCharacters(in: .whitespacesAndNewlines)
        return remainder.isEmpty ? trimmed : remainder
    }
}

func countryFlag(_ code: String?) -> String? {
    // VLR.GG uses "un" for international or unknown, not the United Nations.
    guard let code, code.count == 2, code.lowercased() != "un" else { return nil }
    let scalars = code.uppercased().unicodeScalars.compactMap {
        UnicodeScalar(127_397 + Int($0.value))
    }
    guard scalars.count == 2 else { return nil }
    return String(String.UnicodeScalarView(scalars))
}

/// Team logos a screen already has, such as an event's team list, so match rows can
/// show them without asking the API for each match.
struct TeamLogoDirectory: Equatable, Sendable {
    private var byID: [Int: V3Image] = [:]
    private var byName: [String: V3Image] = [:]

    init(teams: [V3TeamRef] = []) {
        for team in teams {
            add(team)
        }
    }

    var isEmpty: Bool { byID.isEmpty && byName.isEmpty }

    mutating func add(_ team: V3TeamRef) {
        guard team.image.preferred(for: .light) != nil else { return }
        if let id = team.id, byID[id] == nil {
            byID[id] = team.image
        }
        let name = Self.nameKey(team.name)
        if !name.isEmpty, byName[name] == nil {
            byName[name] = team.image
        }
    }

    /// The logo for `team`, matched by team ID first, then by case-insensitive name.
    func image(for team: V3TeamRef?) -> V3Image? {
        guard let team else { return nil }
        if let id = team.id, let image = byID[id] {
            return image
        }
        return byName[Self.nameKey(team.name)]
    }

    private static func nameKey(_ name: String) -> String {
        name.trimmingCharacters(in: .whitespacesAndNewlines)
            .folding(options: [.caseInsensitive, .diacriticInsensitive], locale: Locale(identifier: "en_US_POSIX"))
    }
}

extension EnvironmentValues {
    @Entry var teamLogoDirectory = TeamLogoDirectory()
    /// Set by an event's own page: match cards there show stage · series instead of
    /// repeating the event name.
    @Entry var matchCardHidesEventName = false
}
