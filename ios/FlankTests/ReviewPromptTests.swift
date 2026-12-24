import SwiftUI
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

    // MARK: Leaving a match

    func testPagesOpenedFromAMatchDoNotCountAsLeavingIt() async throws {
        let model = PagesModel()
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.rootViewController = UIHostingController(rootView: Pages(model: model))
        window.makeKeyAndVisible()
        defer { window.isHidden = true }

        model.path = [1]
        try await wait(for: "the match to open") { model.matchAppeared == 1 }

        for visit in 1...2 {
            model.child = visit
            try await wait(for: "the child page to cover the match") { model.matchDisappeared == visit }
            model.child = nil
            try await wait(for: "the match to come back") { model.matchAppeared == visit + 1 }
        }
        XCTAssertEqual(model.closed, 0)

        model.path = []
        try await wait(for: "the match to close") { model.closed > 0 }
        XCTAssertEqual(model.closed, 1)
    }

    private func wait(for what: String, until condition: () -> Bool) async throws {
        let deadline = ContinuousClock.now + .seconds(10)
        while !condition() {
            guard ContinuousClock.now < deadline else {
                XCTFail("Timed out waiting for \(what)")
                throw CancellationError()
            }
            try await Task.sleep(for: .milliseconds(20))
        }
        // Lets the transition finish, so that the next one isn't dropped.
        try await Task.sleep(for: .milliseconds(700))
    }
}

@MainActor
@Observable
private final class PagesModel {
    var path: [Int] = []
    var child: Int?
    var matchAppeared = 0
    var matchDisappeared = 0
    var closed = 0
}

/// A tab with a match page that opens other pages, as `MatchDetailView` does.
private struct Pages: View {
    @Bindable var model: PagesModel

    var body: some View {
        TabNavigation(.matches, path: $model.path) {
            Text(verbatim: "List")
        } destination: { _ in
            Text(verbatim: "Match")
                .navigationDestination(item: $model.child) { _ in Text(verbatim: "Player") }
                .onAppear { model.matchAppeared += 1 }
                .onDisappear { model.matchDisappeared += 1 }
                .onPageClosed { model.closed += 1 }
        }
    }
}
