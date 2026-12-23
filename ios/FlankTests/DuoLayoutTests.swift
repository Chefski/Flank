//
//  DuoLayoutTests.swift
//  FlankTests
//

import SwiftUI
import XCTest
@testable import Flank

/// Sizes and regions are the ones iPhone Duo reports.
final class DuoLayoutTests: XCTestCase {
    // MARK: Rail

    func testRailStartsBelowCameraAndClockOnOuterDisplay() {
        let top = RailLayout.top(
            occlusions: [
                CGRect(x: 399.7, y: 29.3, width: 37, height: 37),
                CGRect(x: 382, y: 0, width: 84, height: 174)
            ],
            rail: CGRect(x: 382, y: 0, width: 84, height: 644)
        )
        XCTAssertEqual(top, 174)
    }

    func testRailIgnoresWhatIsNotInItOrAtItsBottom() {
        let rail = CGRect(x: 867, y: 0, width: 84, height: 635)
        XCTAssertEqual(RailLayout.top(occlusions: [], rail: rail), RailLayout.minimumTop)
        XCTAssertEqual(
            RailLayout.top(occlusions: [CGRect(x: 0, y: 0, width: 84, height: 124)], rail: rail),
            RailLayout.minimumTop
        )
        XCTAssertEqual(
            RailLayout.top(occlusions: [CGRect(x: 867, y: 545, width: 84, height: 124)], rail: rail),
            RailLayout.minimumTop
        )
    }

    func testRailKeepsItsWidthWhereNoInsetIsReported() {
        XCTAssertEqual(RailLayout.width(inset: 88), 88)
        XCTAssertEqual(RailLayout.width(inset: 0), 84, "The dock of the left app in Split View")
    }

    // MARK: Split

    func testSplitsOnlyOnOpenDisplayHeldSideways() {
        XCTAssertTrue(SplitLayout.isSplit(width: 867, sizeClass: .regular))
        XCTAssertFalse(SplitLayout.isSplit(width: 669, sizeClass: .regular), "Open and upright")
        XCTAssertFalse(SplitLayout.isSplit(width: 382, sizeClass: .compact), "Closed")
        XCTAssertFalse(SplitLayout.isSplit(width: 867, sizeClass: .compact))
    }

    // MARK: Trays

    func testTrayLeavesTheRailFree() {
        let area = TrayArea(safeArea: EdgeInsets(top: 0, leading: 0, bottom: 34, trailing: 84), fold: nil)
        XCTAssertEqual(area.leading, 0)
        XCTAssertEqual(area.trailing, 84)
        XCTAssertEqual(area.top, 0)
    }

    func testTrayStaysOnOneSideOfTheFold() {
        let book = TrayArea(
            safeArea: EdgeInsets(top: 0, leading: 0, bottom: 34, trailing: 84),
            fold: CGRect(x: 455.5, y: 0, width: 40, height: 669)
        )
        XCTAssertEqual(book.leading, 495.5)
        XCTAssertEqual(book.trailing, 84)

        let laptop = TrayArea(
            safeArea: EdgeInsets(top: 82, leading: 0, bottom: 34, trailing: 0),
            fold: CGRect(x: 0, y: 373.5, width: 669, height: 40)
        )
        XCTAssertEqual(laptop.top, 413.5)
        XCTAssertEqual(laptop.leading, 0)
    }

    // MARK: Dock

    @MainActor
    func testStandingDockIsAsLongAsItsTabs() {
        XCTAssertGreaterThan(FlankDock.length(.vertical), FlankDock.length(.horizontal))
        // What the outer display has left under the camera and three buttons.
        XCTAssertLessThan(FlankDock.length(.vertical) + FlankDock.bottomGap, 644 - 174 - 3 * 52)
    }
}
