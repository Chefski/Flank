//
//  SpoilerGuard.swift
//  Flank
//

import Foundation
import Observation

/// Keeps results hidden until someone asks for them, and remembers which matches they
/// already asked about.
///
/// Views don't hide scores themselves: they show `MatchFacts` from `facts(_:)`, which has
/// no result left in it to give away.
@MainActor
@Observable
final class SpoilerGuard {
    static let shared = SpoilerGuard(defaults: .standard) { isOn, revealed in
        MatchWidgetBridge.saveSpoilerSetting(isOn, revealedMatches: revealed)
    }

    /// Enough for months of matches without the list growing forever.
    static let revealedLimit = 500

    private(set) var isOn: Bool
    /// Matches whose result has been asked for, oldest first.
    private(set) var revealedMatches: [Int]
    /// Counts how often it was turned on, so what a page showed before that is hidden again.
    private(set) var session = 0

    @ObservationIgnored private let defaults: UserDefaults
    @ObservationIgnored private let onChange: (_ isOn: Bool, _ revealedMatches: [Int]) -> Void

    /// - Parameter onChange: Gets the setting and the revealed matches at launch and after every change.
    init(defaults: UserDefaults, onChange: @escaping (Bool, [Int]) -> Void = { _, _ in }) {
        self.defaults = defaults
        self.onChange = onChange
        isOn = defaults.bool(forKey: SpoilerSetting.key)
        revealedMatches = defaults.array(forKey: SpoilerSetting.revealedKey) as? [Int] ?? []
        onChange(isOn, revealedMatches)
    }

    /// Turning it on starts over: everything is hidden, including what was revealed before.
    func setOn(_ isOn: Bool) {
        guard isOn != self.isOn else { return }
        self.isOn = isOn
        defaults.set(isOn, forKey: SpoilerSetting.key)
        if isOn {
            session += 1
            save(revealed: [])
        }
        onChange(isOn, revealedMatches)
    }

    func reveal(matchID: Int) {
        guard !revealedMatches.contains(matchID) else { return }
        save(revealed: Array((revealedMatches + [matchID]).suffix(Self.revealedLimit)))
        onChange(isOn, revealedMatches)
    }

    /// Whether to hide what happened in a match. One that hasn't started has nothing to hide.
    func hidesResult(matchID: Int?, status: V3MatchStatus = .completed) -> Bool {
        guard isOn, status != .scheduled else { return false }
        return matchID.map { !revealedMatches.contains($0) } ?? true
    }

    /// `facts` as they may be shown: without the result while it is hidden.
    func facts(_ facts: MatchFacts) -> MatchFacts {
        hidesResult(matchID: facts.matchID, status: facts.status) ? facts.withoutResult : facts
    }

    private func save(revealed: [Int]) {
        revealedMatches = revealed
        defaults.set(revealed, forKey: SpoilerSetting.revealedKey)
    }
}

/// Whether the results on one page were asked for. Lasts for the visit, as there may be new
/// ones next time, or until spoiler-free mode is turned on again.
@MainActor
struct PageReveal {
    private let spoilers: SpoilerGuard
    private var session: Int?

    init(spoilers: SpoilerGuard = .shared) {
        self.spoilers = spoilers
    }

    var hidesResults: Bool { spoilers.isOn && session != spoilers.session }

    mutating func show() {
        session = spoilers.session
    }
}

/// Which of a match's videos can be listed without saying how long the series went.
enum SpoilerFreeVods {
    /// The maps every series of this length has: a Bo3 always has two, and a third video
    /// would say it was close. Without a known length only the first map is certain.
    static func certainMaps(format: String?) -> Int {
        guard let bestOf = MatchBoard.bestOf(format), bestOf > 0 else { return 1 }
        // A Bo2 plays both maps; odd series end once one side has the majority.
        return bestOf.isMultiple(of: 2) ? bestOf : bestOf / 2 + 1
    }

    /// The videos of maps that were certain to be played. A video that doesn't say which
    /// map it shows is only safe on its own: next to others it could be the last map's.
    static func safe(in detail: V3MatchDetail) -> [V3Vod] {
        guard mayHideSome(format: detail.format) else { return detail.vods }
        let certain = certainMaps(format: detail.format)
        return detail.vods.filter { vod in
            mapNumber(of: vod, in: detail.games).map { $0 <= certain } ?? (detail.vods.count == 1)
        }
    }

    /// Whether to say that videos may be missing. Goes by the format alone: a note that
    /// only showed up when something was left out would itself be the spoiler.
    static func mayHideSome(format: String?) -> Bool {
        MatchBoard.bestOf(format).map { certainMaps(format: format) < $0 } ?? true
    }

    /// VLR.GG mostly names a video after its map ("Lotus") instead of numbering it. The API
    /// sends 0 for a map whose number it couldn't read.
    private static func mapNumber(of vod: V3Vod, in games: [V3Game]) -> Int? {
        let name = vod.name.trimmingCharacters(in: .whitespaces)
        let number = vod.mapNumber ?? games.first {
            $0.mapName.nilIfBlank?.caseInsensitiveCompare(name) == .orderedSame
        }?.number
        return number.flatMap { $0 > 0 ? $0 : nil }
    }
}
