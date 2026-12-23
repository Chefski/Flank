//
//  MatchesGallery.swift
//  Flank
//

#if DEBUG
import SwiftUI

/// Every state of the match components, from made-up matches between real teams.
struct MatchesGallery: View {
    @State private var score = (first: 1, second: 0)
    @State private var isFinal = false

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: Space.section) {
                    section("Deck") {
                        MatchCardDeck(matches: [
                            Sample.match(1, .live, .bbl(score.first), .eternalFire(score.second), mapText: "Haven"),
                            Sample.match(2, .live, .leviatan(1), .yfp(1)),
                            Sample.match(3, .live, .fut(0), .fnatic(1))
                        ])
                        HStack(spacing: 10) {
                            pill("First scores") { score.first += 1 }
                            pill("Second scores") { score.second += 1 }
                            pill("Reset") { score = (1, 0) }
                        }
                    }

                    section("Rows") {
                        ForEach(MatchDay.grouping(Sample.list(score: score))) { day in
                            VStack(alignment: .leading, spacing: 4) {
                                MatchDayHeader(date: day.date)
                                ForEach(day.matches) { MatchRow(match: $0) }
                            }
                        }
                    }

                    section("Rows on an event page") {
                        MatchRow(match: Sample.match(30, .live, .genG(1), .paperRex(1)))
                            .environment(\.matchCardHidesEventName, true)
                    }

                    section("Hero") {
                        MatchCard(
                            MatchFacts(Sample.match(
                                40, isFinal ? .completed : .live,
                                .bbl(score.first, isWinner: isFinal && score.first > score.second),
                                .fnatic(score.second, isWinner: isFinal && score.second > score.first),
                                mapText: "Haven"
                            )),
                            style: .hero,
                            linksTeams: true
                        )
                        HStack(spacing: 10) {
                            pill("First scores") { score.first += 1 }
                            pill("Second scores") { score.second += 1 }
                            pill("Finish") { isFinal.toggle() }
                        }
                        if let detail = Sample.detail { MatchCard(detail: detail) }
                    }

                    section("Cards") {
                        ForEach(Sample.cards) { MatchCardLink(match: $0) }
                    }
                }
                .padding(Space.gutter)
            }
            .background(Color.canvas)
        }
    }

    private func section(_ title: String, @ViewBuilder content: () -> some View) -> some View {
        VStack(alignment: .leading, spacing: 16) {
            Text(verbatim: title)
                .font(.footnote.weight(.semibold))
                .foregroundStyle(Color.inkSoft)
            content()
        }
    }

    private func pill(_ title: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(verbatim: title)
                .font(.footnote.weight(.semibold))
                .foregroundStyle(Color.ink)
                .padding(.horizontal, 14)
                .frame(minHeight: 44)
                .background(Color.surface, in: .capsule)
        }
        .buttonStyle(PressableStyle(.card))
    }
}

/// Matches decoded from the API's own JSON, so the gallery runs through the real models.
private enum Sample {
    struct Team {
        let id: Int?
        let name: String
        var light: String?
        var dark: String?
        var score: Int?
        var isWinner = false

        static func bbl(_ score: Int? = nil, isWinner: Bool = false) -> Team {
            Team(id: 397, name: "BBL Esports", light: "65b8ccef5e273", score: score, isWinner: isWinner)
        }
        static func eternalFire(_ score: Int? = nil) -> Team {
            Team(id: 6392, name: "Eternal Fire", light: "6628980dcdaea", score: score)
        }
        static func leviatan(_ score: Int? = nil) -> Team {
            Team(id: 2359, name: "LEVIATÁN", light: "61b8888cc3860", score: score)
        }
        static func yfp(_ score: Int? = nil) -> Team {
            Team(id: 9001, name: "YFP", light: "677826ad11d3b", score: score)
        }
        static func fut(_ score: Int? = nil, isWinner: Bool = false) -> Team {
            Team(id: 1184, name: "FUT Esports", light: "632be9976b8fe", dark: "632be99c96c64", score: score, isWinner: isWinner)
        }
        static func fnatic(_ score: Int? = nil, isWinner: Bool = false) -> Team {
            Team(id: 2593, name: "FNATIC", light: "62a40cc2b5e29", score: score, isWinner: isWinner)
        }
        static func genG(_ score: Int? = nil, isWinner: Bool = false) -> Team {
            Team(id: 17, name: "Gen.G", light: "6970c986eddc6", score: score, isWinner: isWinner)
        }
        static func paperRex(_ score: Int? = nil, isWinner: Bool = false) -> Team {
            Team(id: 624, name: "Paper Rex", light: "62bbeba74d5cb", dark: "62bbebb185a7e", score: score, isWinner: isWinner)
        }
        static func sentinels(_ score: Int? = nil, isWinner: Bool = false) -> Team {
            Team(id: 2, name: "Sentinels", light: "62875027c8e06", score: score, isWinner: isWinner)
        }
        static func liquid(_ score: Int? = nil, isWinner: Bool = false) -> Team {
            Team(id: 474, name: "Team Liquid", light: "640c381f0603f", dark: "640c38262824c", score: score, isWinner: isWinner)
        }
        static func thieves(_ score: Int? = nil, isWinner: Bool = false) -> Team {
            Team(id: 120, name: "100 Thieves", light: "603c00d5c5a08", dark: "603c00dbb7d39", score: score, isWinner: isWinner)
        }
        static let undecided = Team(id: nil, name: "TBD")
        static func noLogo(_ name: String, _ score: Int? = nil, isWinner: Bool = false) -> Team {
            Team(id: nil, name: name, score: score, isWinner: isWinner)
        }

        var json: [String: Any] {
            func url(_ id: String?) -> Any { id.map { "https://owcdn.net/img/\($0).png" } ?? NSNull() }
            return [
                "id": id ?? NSNull(), "name": name, "country_code": "un",
                "image": ["url": url(light), "light_url": url(light), "dark_url": url(dark ?? light)],
                "score": score ?? NSNull(), "is_winner": isWinner
            ]
        }
    }

    static let longEvent = "Kaizen Valorant Championship Season 1: Division 1"

    static func match(
        _ id: Int,
        _ status: V3MatchStatus,
        _ first: Team,
        _ second: Team,
        event: String = "VCT 2027: EMEA Kickoff",
        minutes: Double? = nil,
        printed: (date: String, time: String)? = nil,
        mapText: String? = nil
    ) -> V3Match {
        let startsAt = minutes.map { Date(timeIntervalSinceNow: $0 * 60).formatted(.iso8601) }
        return decode([
            // Negative, so a missing logo is never looked up under a real match's number.
            "id": -id, "source": "upcoming", "url": "", "status": status.rawValue,
            "status_text": mapText ?? (status == .live ? "LIVE" : NSNull() as Any),
            "starts_at": startsAt ?? NSNull() as Any,
            "display": ["date": printed?.date ?? NSNull() as Any, "time": printed?.time ?? NSNull() as Any],
            "event": ["name": event, "stage": "Main Event", "series": "Upper Round 1"],
            "teams": [first.json, second.json]
        ])
    }

    static func list(score: (first: Int, second: Int)) -> [V3Match] {
        [
            match(10, .live, .bbl(score.first), .eternalFire(score.second), minutes: -40, mapText: "Haven"),
            match(11, .scheduled, .fut(), .genG(), minutes: 20),
            match(12, .scheduled, .leviatan(), .sentinels(), event: longEvent, minutes: 150),
            match(13, .scheduled, .fnatic(), .undecided, minutes: 60 * 25),
            match(14, .scheduled, .noLogo("meowwwwwwwwwwwwwwwwwww"), .noLogo("Shopify Rebellion Black Academy"), event: longEvent, minutes: 60 * 24 * 5),
            match(15, .scheduled, .undecided, .undecided),
            match(16, .completed, .liquid(2, isWinner: true), .paperRex(1), printed: ("Mon, December 21, 2026", "11:30 AM")),
            // 11 pm in New York is already the 21st in Europe.
            match(17, .completed, .thieves(0), .fnatic(2, isWinner: true), printed: ("Sun, December 20, 2026", "11:00 PM"))
        ]
    }

    static let cards: [V3Match] = [
        match(20, .scheduled, .leviatan(), .sentinels(), minutes: 20),
        match(21, .scheduled, .sentinels(), .liquid(), minutes: 150),
        match(22, .scheduled, .undecided, .liquid(), minutes: 60 * 25),
        match(23, .live, .paperRex(1), .genG(0)),
        match(24, .completed, .thieves(1), .genG(2, isWinner: true), printed: ("Mon, December 21, 2026", "11:30 AM")),
        match(25, .live, .noLogo("meowwwwwwwwwwwwwwwwwww", 0), .noLogo("Shopify Rebellion Black Academy", 0), event: longEvent),
        match(26, .scheduled, .yfp(), .fut())
    ]

    static let detail: V3MatchDetail? = {
        let match: [String: Any] = [
            "id": -50, "url": "", "status": "live", "format": "Bo3",
            "event": ["name": longEvent, "stage": "Main Event", "series": "Grand Final"],
            "teams": [Team.leviatan(1).json, Team.sentinels(1).json],
            "games": [
                ["id": 1, "number": 1, "map_name": "Ascent", "status": "completed"],
                ["id": 2, "number": 2, "map_name": "Lotus", "status": "completed"],
                ["id": 3, "number": 3, "map_name": "Haven", "status": "in_progress"]
            ]
        ]
        return decode(match)
    }()

    private static func decode<Value: Decodable>(_ json: [String: Any]) -> Value {
        do {
            return try VLRAPI.decoder.decode(Value.self, from: JSONSerialization.data(withJSONObject: json))
        } catch {
            fatalError("Gallery sample doesn't match the API models: \(error)")
        }
    }
}
#endif
