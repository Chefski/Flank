import XCTest
@testable import Flank

@MainActor
final class SpoilerFreeTests: XCTestCase {
    private var defaults: UserDefaults!
    private let suiteName = "SpoilerFreeTests"

    override func setUp() async throws {
        defaults = UserDefaults(suiteName: suiteName)
        defaults.removePersistentDomain(forName: suiteName)
    }

    override func tearDown() async throws {
        defaults.removePersistentDomain(forName: suiteName)
    }

    // MARK: The setting

    func testNothingIsHiddenUntilItIsTurnedOn() throws {
        let spoilers = SpoilerGuard(defaults: defaults)
        let facts = MatchFacts(try match())
        XCTAssertFalse(spoilers.isOn)
        XCTAssertEqual(spoilers.facts(facts), facts)
    }

    func testRevealingAMatchLastsAndLeavesTheOthersHidden() {
        let spoilers = SpoilerGuard(defaults: defaults)
        spoilers.setOn(true)
        spoilers.reveal(matchID: 1)

        let relaunched = SpoilerGuard(defaults: defaults)
        XCTAssertTrue(relaunched.isOn)
        XCTAssertFalse(relaunched.hidesResult(matchID: 1))
        XCTAssertTrue(relaunched.hidesResult(matchID: 2))
        XCTAssertTrue(relaunched.hidesResult(matchID: nil), "An unknown match can't have been revealed")
    }

    func testTurningItOnAgainStartsOver() {
        let spoilers = SpoilerGuard(defaults: defaults)
        spoilers.setOn(true)
        spoilers.reveal(matchID: 1)
        spoilers.setOn(false)
        XCTAssertFalse(spoilers.hidesResult(matchID: 2))
        spoilers.setOn(true)
        XCTAssertTrue(spoilers.hidesResult(matchID: 1))
    }

    func testAPageHidesItsResultsAgainAfterTheSwitchIsTurnedBackOn() {
        let spoilers = SpoilerGuard(defaults: defaults)
        var page = PageReveal(spoilers: spoilers)
        XCTAssertFalse(page.hidesResults)
        spoilers.setOn(true)
        XCTAssertTrue(page.hidesResults)
        page.show()
        XCTAssertFalse(page.hidesResults)
        spoilers.setOn(false)
        spoilers.setOn(true)
        XCTAssertTrue(page.hidesResults, "Also when the page wasn't on screen to notice")
    }

    func testOnlyTheLatestRevealsAreKept() {
        let spoilers = SpoilerGuard(defaults: defaults)
        spoilers.setOn(true)
        for id in 1...(SpoilerGuard.revealedLimit + 1) { spoilers.reveal(matchID: id) }
        XCTAssertEqual(spoilers.revealedMatches.count, SpoilerGuard.revealedLimit)
        XCTAssertTrue(spoilers.hidesResult(matchID: 1))
        XCTAssertFalse(spoilers.hidesResult(matchID: SpoilerGuard.revealedLimit + 1))
    }

    func testTheWidgetsHearAboutItAtLaunchAndOnEveryChange() {
        var heard: [Bool] = []
        let spoilers = SpoilerGuard(defaults: defaults) { isOn, _ in heard.append(isOn) }
        spoilers.setOn(true)
        spoilers.setOn(true)
        spoilers.setOn(false)
        XCTAssertEqual(heard, [false, true, false])
    }

    func testLiveActivitiesHearAboutRevealedMatches() {
        var revealed: [Int] = []
        let spoilers = SpoilerGuard(defaults: defaults) { revealed = $1 }
        spoilers.setOn(true)
        spoilers.reveal(matchID: 7)
        XCTAssertEqual(revealed, [7])
        // The same keys as in the App Group, so these defaults can stand in for it.
        XCTAssertFalse(SpoilerSetting.hidesScore(ofMatch: 7, in: defaults))
        XCTAssertTrue(SpoilerSetting.hidesScore(ofMatch: 8, in: defaults))
        spoilers.setOn(false)
        XCTAssertFalse(SpoilerSetting.hidesScore(ofMatch: 8, in: defaults))
        XCTAssertTrue(SpoilerSetting.hidesScore(ofMatch: 7, in: nil), "Hidden when the setting can't be read")
        defaults.removeObject(forKey: SpoilerSetting.key)
        XCTAssertTrue(SpoilerSetting.hidesScore(ofMatch: 7, in: defaults), "Or was never saved")
    }

    // MARK: What is left of a match

    func testHiddenResultLeavesNoTrace() throws {
        let spoilers = SpoilerGuard(defaults: defaults)
        spoilers.setOn(true)
        let shown = MatchFacts(try match())
        XCTAssertEqual(shown.leader, 1)
        XCTAssertEqual(shown.loser, 0)

        let hidden = spoilers.facts(shown)
        XCTAssertTrue(hidden.isResultHidden)
        XCTAssertFalse(hidden.hasScore)
        XCTAssertNil(hidden.loser)
        XCTAssertEqual(hidden.leader, 0, "The card's colour must not follow the winner")
        let label = hidden.accessibilityLabel()
        XCTAssertTrue(label.contains("result hidden"), label)
        XCTAssertFalse(label.contains("won") || label.contains("score"), label)
    }

    func testLiveMatchDoesNotSayWhichMapIsOn() throws {
        let live = MatchFacts(try match(status: "live", statusText: "Map 3"))
        XCTAssertEqual(live.currentMap, "Map 3")
        let spoilers = SpoilerGuard(defaults: defaults)
        spoilers.setOn(true)
        let hidden = spoilers.facts(live)
        XCTAssertNil(hidden.currentMap)
        XCTAssertFalse(hidden.statusLine(at: .now).contains("3"))
    }

    func testScheduledMatchHasNothingToHide() throws {
        let spoilers = SpoilerGuard(defaults: defaults)
        spoilers.setOn(true)
        XCTAssertFalse(spoilers.facts(MatchFacts(try match(status: "scheduled"))).isResultHidden)
    }

    // MARK: Videos

    func testSeriesLengthDecidesWhichMapsAreCertain() {
        XCTAssertEqual(SpoilerFreeVods.certainMaps(format: "Bo1"), 1)
        XCTAssertEqual(SpoilerFreeVods.certainMaps(format: "Bo2"), 2)
        XCTAssertEqual(SpoilerFreeVods.certainMaps(format: "Bo3"), 2)
        XCTAssertEqual(SpoilerFreeVods.certainMaps(format: "Bo5"), 3)
        XCTAssertEqual(SpoilerFreeVods.certainMaps(format: nil), 1)
        XCTAssertFalse(SpoilerFreeVods.mayHideSome(format: "Bo2"))
        XCTAssertTrue(SpoilerFreeVods.mayHideSome(format: "Bo3"))
        XCTAssertTrue(SpoilerFreeVods.mayHideSome(format: nil))
    }

    func testACloseSeriesListsTheSameVideosAsAQuickOne() throws {
        let quick = try detail(vods: ["Corrode", "Abyss"])
        let close = try detail(vods: ["Corrode", "abyss ", "Pearl"])
        XCTAssertEqual(SpoilerFreeVods.safe(in: quick).count, 2)
        XCTAssertEqual(SpoilerFreeVods.safe(in: close).map(\.name), ["Corrode", "abyss "])
    }

    func testVideosWithoutAMapAreOnlyListedAlone() throws {
        XCTAssertEqual(SpoilerFreeVods.safe(in: try detail(vods: ["Full match"])).count, 1)
        XCTAssertTrue(SpoilerFreeVods.safe(in: try detail(vods: ["Part 1", "Part 2", "Part 3"])).isEmpty)
    }

    func testAVideoOfAMapMissingFromTheMatchIsNotListedWithOthers() throws {
        // Pearl was the decider, but the match came without it.
        let match = try detail(vods: ["Corrode", "Abyss", "Pearl"], maps: ["Corrode", "Abyss"])
        XCTAssertEqual(SpoilerFreeVods.safe(in: match).map(\.name), ["Corrode", "Abyss"])
    }

    func testAMapWithoutANumberIsNotTakenForTheFirst() throws {
        let match = try detail(vods: ["Corrode", "Pearl"], maps: ["Corrode", "Pearl"], numbers: [1, 0])
        XCTAssertEqual(SpoilerFreeVods.safe(in: match).map(\.name), ["Corrode"])
    }

    func testEveryVideoIsListedWhenTheSeriesCannotEndEarly() throws {
        let match = try detail(vods: ["Part 1", "Part 2"], format: "Bo2")
        XCTAssertEqual(SpoilerFreeVods.safe(in: match).count, 2)
    }

    // MARK: Fixtures

    private func match(status: String = "completed", statusText: String = "") throws -> V3Match {
        try decode("""
        {"id": 7, "source": "results", "url": "/7", "status": "\(status)", "status_text": "\(statusText)",
         "event": {"name": "Champions"}, "teams": [
           {"id": 1, "name": "Alpha", "score": 1, "is_winner": false},
           {"id": 2, "name": "Beta", "score": 2, "is_winner": true}]}
        """)
    }

    private func detail(
        vods: [String],
        maps names: [String] = ["Corrode", "Abyss", "Pearl"],
        numbers: [Int] = [1, 2, 3],
        format: String = "Bo3"
    ) throws -> V3MatchDetail {
        let maps = names.enumerated().map { index, name in
            #"{"id": \#(index + 1), "number": \#(numbers[index]), "map_name": "\#(name)", "status": "completed"}"#
        }
        let videos = vods.map { #"{"name": "\#($0)", "url": "https://youtu.be/\#($0.count)", "platform": "youtube"}"# }
        return try decode("""
        {"id": 7, "url": "/7", "status": "completed", "format": "\(format)", "event": {"name": "Champions"},
         "teams": [], "games": [\(maps.joined(separator: ","))], "vods": [\(videos.joined(separator: ","))]}
        """)
    }

    private func decode<Value: Decodable>(_ json: String) throws -> Value {
        try JSONDecoder().decode(Value.self, from: Data(json.utf8))
    }
}
