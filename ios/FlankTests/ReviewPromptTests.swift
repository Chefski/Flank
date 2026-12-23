import XCTest
@testable import Flank

@MainActor
final class ReviewPromptTests: XCTestCase {
    private var defaults: UserDefaults!
    private var suiteName: String!
    private var clock = Date(timeIntervalSince1970: 1_800_000_000)

    override func setUp() {
        super.setUp()
        suiteName = "ReviewPromptTests.\(UUID().uuidString)"
        defaults = UserDefaults(suiteName: suiteName)
    }

    override func tearDown() {
        defaults.removePersistentDomain(forName: suiteName)
        super.tearDown()
    }

    private func makePrompt(version: String = "1.5.0") -> ReviewPrompt {
        ReviewPrompt(defaults: defaults, version: version, now: { [unowned self] in clock })
    }

    private func read(_ matches: Int, on prompt: ReviewPrompt) {
        for _ in 0..<matches { prompt.matchRead() }
    }

    private func nextDay() {
        clock += 86_400
    }

    func testManyMatchesInOneDayAreNotEnough() {
        let prompt = makePrompt()
        read(20, on: prompt)
        XCTAssertFalse(prompt.isDue)
    }

    func testAsksAfterEnoughMatchesOnEnoughDays() {
        let prompt = makePrompt()
        read(2, on: prompt)
        nextDay()
        read(2, on: prompt)
        XCTAssertFalse(prompt.isDue)
        nextDay()
        read(1, on: prompt)
        XCTAssertTrue(prompt.isDue)
    }

    func testCountsAcrossLaunches() {
        read(3, on: makePrompt())
        nextDay()
        read(3, on: makePrompt())
        nextDay()
        let prompt = makePrompt()
        read(1, on: prompt)
        XCTAssertTrue(prompt.isDue)
    }

    func testAsksOncePerVersion() {
        let prompt = makePrompt()
        for _ in 0..<3 {
            read(5, on: prompt)
            nextDay()
        }
        prompt.didAsk()
        XCTAssertFalse(prompt.isDue)

        let relaunched = makePrompt()
        for _ in 0..<3 {
            read(5, on: relaunched)
            nextDay()
        }
        XCTAssertFalse(relaunched.isDue)

        let updated = makePrompt(version: "1.6.0")
        read(5, on: updated)
        XCTAssertFalse(updated.isDue)
        for _ in 0..<2 {
            nextDay()
            read(1, on: updated)
        }
        XCTAssertTrue(updated.isDue)
    }
}
