import UIKit
import XCTest
@testable import Flank

final class MatchActivityTests: XCTestCase {
    private typealias State = MatchActivityAttributes.ContentState
    private let now = Date(timeIntervalSince1970: 1_800_000_000)

    // MARK: The contract with the server

    func testReadsAnUpdateWithFieldsThisVersionDoesNotKnow() throws {
        let state = try JSONDecoder().decode(State.self, from: Data("""
        {"v": 2, "seq": 42, "phase": "live", "series": [1, 0], "map": {"n": 2}, "updatedAt": 1798016400}
        """.utf8))
        XCTAssertEqual(state.knownPhase, .live)
        XCTAssertEqual(state.score?.first, 1)
        XCTAssertEqual(state.updatedAt, 1_798_016_400)
    }

    func testAnUnknownPhaseIsStillReadable() throws {
        let state = try JSONDecoder().decode(State.self, from: Data(#"{"phase": "overtime", "updatedAt": 1}"#.utf8))
        XCTAssertEqual(state.knownPhase, .unknown)
        XCTAssertNil(state.score)
    }

    func testAnUpdateNeedsItsPhaseAndTime() {
        for json in [#"{"updatedAt": 1}"#, #"{"phase": "live"}"#] {
            XCTAssertThrowsError(try JSONDecoder().decode(State.self, from: Data(json.utf8)), json)
        }
    }

    func testAMapWithLittleKnownAboutItDoesNotSpoilTheUpdate() throws {
        let state = try JSONDecoder().decode(State.self, from: Data("""
        {"phase": "live", "updatedAt": 1, "maps": [{}, {"name": "Haven", "status": "warmup", "score": [3]}]}
        """.utf8))
        XCTAssertEqual(state.maps?.count, 2)
        XCTAssertNil(state.maps?[1].knownStatus)
        XCTAssertNil(state.maps?[1].rounds)
    }

    func testMapFilesStayInTheirFolder() {
        XCTAssertNil(MatchActivityArt.mapFile("../.."))
        for name in ["Abyss", "../Abyss"] {
            guard let file = MatchActivityArt.mapFile(name) else { continue }
            XCTAssertEqual(file.lastPathComponent, "map-abyss.png")
            XCTAssertEqual(file.deletingLastPathComponent().lastPathComponent, "Activity")
        }
    }

    func testInvertingALogoKeepsItsBackgroundClear() throws {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let logo = UIGraphicsImageRenderer(size: CGSize(width: 4, height: 2), format: format).image { context in
            UIColor.black.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 2, height: 2))
        }
        let image = try XCTUnwrap(MatchActivityArtSaver.inverted(logo).cgImage)
        var pixels = [UInt8](repeating: 0, count: 4 * 2 * 4)
        let context = try XCTUnwrap(CGContext(
            data: &pixels, width: 4, height: 2, bitsPerComponent: 8, bytesPerRow: 16,
            space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
        ))
        context.draw(image, in: CGRect(x: 0, y: 0, width: 4, height: 2))
        XCTAssertEqual(Array(pixels[0..<4]), [255, 255, 255, 255], "Black turns white")
        XCTAssertEqual(pixels[15], 0, "Clear stays clear")
    }

    func testAHalfScoreIsNoScore() {
        XCTAssertNil(State(phase: "live", series: [1], updatedAt: 0).score)
    }

    func testStaysFarUnderTheSizeLimit() throws {
        let name = String(repeating: "ż", count: 60)
        let attributes = MatchActivityAttributes(
            matchID: .max, eventName: name + name, bestOf: 5,
            teams: [.init(id: .max, name: name, tag: name), .init(id: .max, name: name, tag: name)]
        )
        let map = MatchActivityAttributes.Map(name: "Fracture", score: [13, 11], status: "played")
        let state = State(phase: "scheduled", series: [2, 2], maps: Array(repeating: map, count: 5), startsAt: .max, updatedAt: .max, redraw: .max)
        let size = try JSONEncoder().encode(attributes).count + JSONEncoder().encode(state).count
        XCTAssertLessThan(size, 2048, "The system takes 4 KB for both together")
    }

    /// What `push/` sends, as `contentState` in its state.js writes it.
    func testReadsWhatTheServerSends() throws {
        let state = try JSONDecoder().decode(State.self, from: Data("""
        {"phase":"live","series":[0,1],"maps":[{"name":"Corrode","status":"played","score":[10,13]},
         {"name":"Abyss","status":"live","score":[8,9]},{"name":"Pearl","status":"next"}],
         "startsAt":1799996400,"updatedAt":1800000000}
        """.utf8))
        XCTAssertEqual(state.knownPhase, .live)
        XCTAssertEqual(state.score?.second, 1)
        XCTAssertEqual(state.maps?.map(\.knownStatus), [.played, .live, .next])
        XCTAssertEqual(state.maps?[1].rounds?.first, 8)
    }

    // MARK: From a match to an activity

    func testPhaseFollowsTheMatch() throws {
        XCTAssertEqual(try state(status: "live").knownPhase, .live)
        XCTAssertEqual(try state(status: "completed").knownPhase, .ended)
        XCTAssertEqual(try state(status: "scheduled", startsIn: 600).knownPhase, .scheduled)
        XCTAssertEqual(try state(status: "scheduled", startsIn: -600).knownPhase, .delayed)
        XCTAssertEqual(try state(status: "postponed").knownPhase, .unknown)
    }

    func testKeepsTheLastScoreWhenNewsComesWithoutOne() throws {
        let previous = State(phase: "live", series: [1, 0], startsAt: 5, updatedAt: 1, redraw: 3)
        let match = try detail(status: "live", scores: "null")
        let state = MatchActivityPlanner.state(for: match, previous: previous, now: now)
        XCTAssertEqual(state.series, [1, 0])
        XCTAssertEqual(state.redraw, 3)
        XCTAssertEqual(state.updatedAt, 1_800_000_000)
    }

    func testDoesNotPassTheLastScoreOffAsTheFinalOne() throws {
        let previous = State(phase: "live", series: [1, 1], updatedAt: 1)
        let match = try detail(status: "completed", scores: "null")
        let state = MatchActivityPlanner.state(for: match, previous: previous, now: now)
        XCTAssertEqual(state.knownPhase, .ended)
        XCTAssertNil(state.series)
    }

    func testMapsSayWhatWasPlayedWhatIsOnAndWhatIsNext() throws {
        let games = """
        {"id": 1, "number": 1, "map_name": "Corrode", "status": "completed", "score": {"team1": 10, "team2": 13}},
        {"id": 2, "number": 2, "map_name": "Abyss", "status": "in_progress", "score": {"team1": 8, "team2": 9}},
        {"id": 3, "number": 3, "map_name": "Pearl", "status": "scheduled"}
        """
        let live = MatchActivityPlanner.state(for: try detail(status: "live", games: games), now: now)
        XCTAssertEqual(live.maps, [
            .init(name: "Corrode", score: [10, 13], status: "played"),
            .init(name: "Abyss", score: [8, 9], status: "live"),
            .init(name: "Pearl", status: "next")
        ])
        let ended = MatchActivityPlanner.state(for: try detail(status: "completed", games: games), now: now)
        XCTAssertEqual(ended.maps?.last?.knownStatus, .skipped)
        XCTAssertNil(try state(status: "live").maps, "Before the maps are picked")
    }

    func testCanBeFollowedFromAnHourBeforeUntilTheEnd() throws {
        func canFollow(_ status: String, startsIn: TimeInterval) throws -> Bool {
            MatchActivityPlanner.canFollow(try detail(status: status, startsIn: startsIn), now: now)
        }
        XCTAssertFalse(try canFollow("scheduled", startsIn: 2 * 3600))
        XCTAssertTrue(try canFollow("scheduled", startsIn: 1800))
        XCTAssertTrue(try canFollow("scheduled", startsIn: -1800), "Late to start")
        XCTAssertTrue(try canFollow("live", startsIn: -1800))
        XCTAssertFalse(try canFollow("completed", startsIn: -7200))
    }

    func testAttributesNameTheTeams() throws {
        let attributes = MatchActivityPlanner.attributes(for: try detail(status: "live"))
        XCTAssertEqual(attributes.matchID, 7)
        XCTAssertEqual(attributes.bestOf, 3)
        XCTAssertEqual(attributes.teams.map(\.name), ["Alpha Esports", "Team Beta"])
        XCTAssertEqual(attributes.team(5).name, "TBD")
    }

    func testShortNames() {
        XCTAssertEqual(MatchActivityAttributes.Team(name: "Sentinels", tag: "SEN").shortName, "SEN")
        XCTAssertEqual(MatchActivityAttributes.Team(name: "Team Liquid", tag: nil).shortName, "LIQU")
        XCTAssertEqual(MatchActivityAttributes.Team(name: "100 Thieves", tag: "").shortName, "100")
        XCTAssertEqual(MatchActivityAttributes.Team(name: "", tag: nil).shortName, "TBD")
    }

    func testStatusSaysWhenUpdatesStopped() {
        let live = State(phase: "live", series: [1, 0], updatedAt: 1_800_000_000)
        XCTAssertEqual(live.statusText(bestOf: 3, isStale: false), "Live · Best of 3")
        XCTAssertTrue(live.statusText(bestOf: 3, isStale: true).hasPrefix("Updates paused"))
        let ended = State(phase: "ended", series: [2, 0], updatedAt: 1_800_000_000)
        XCTAssertEqual(ended.statusText(bestOf: 3, isStale: true), "Final")
    }

    // MARK: Fixtures

    private func state(status: String, startsIn: TimeInterval = 0) throws -> State {
        MatchActivityPlanner.state(for: try detail(status: status, startsIn: startsIn), now: now)
    }

    private func detail(status: String, startsIn: TimeInterval = 0, scores: String = "1", games: String = "") throws -> V3MatchDetail {
        let start = now.addingTimeInterval(startsIn).formatted(.iso8601)
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .iso8601
        return try decoder.decode(V3MatchDetail.self, from: Data("""
        {"id": 7, "url": "/7", "status": "\(status)", "starts_at": "\(start)", "format": "Bo3",
         "event": {"name": "Champions"}, "games": [\(games)], "teams": [
           {"id": 1, "name": "Alpha Esports", "score": \(scores)}, {"id": 2, "name": "Team Beta", "score": \(scores)}]}
        """.utf8))
    }
}
