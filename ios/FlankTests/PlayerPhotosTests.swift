import XCTest
@testable import Flank

@MainActor
final class PlayerPhotosTests: XCTestCase {
    private actor Rosters {
        private(set) var requests: [Int] = []
        private var isFailing: Bool

        init(isFailing: Bool = false) { self.isFailing = isFailing }

        func recover() { isFailing = false }

        func roster(_ teamID: Int) throws -> [V2TeamRosterMember] {
            requests.append(teamID)
            if isFailing { throw URLError(.timedOut) }
            return try JSONDecoder().decode([V2TeamRosterMember].self, from: Data("""
            [{"id": "\(teamID)1", "alias": "a", "avatar": "https://owcdn.net/img/\(teamID).png"},
             {"id": "\(teamID)2", "alias": "b", "avatar": "https://www.vlr.gg/img/base/ph/sil.png"},
             {"id": "\(teamID)3", "alias": "c", "avatar": ""}]
            """.utf8))
        }
    }

    private func player(_ id: Int?) -> V3PlayerRef {
        V3PlayerRef(id: id, name: "a", url: nil)
    }

    func testTakesPhotosFromBothRostersOnce() async {
        let rosters = Rosters()
        let photos = PlayerPhotos { try await rosters.roster($0) }
        XCTAssertTrue(photos.isPending(teamID: 1))

        await photos.load(teamIDs: [1, 2])
        await photos.load(teamIDs: [1, 2])

        XCTAssertEqual(photos.url(for: player(11)), "https://owcdn.net/img/1.png")
        XCTAssertEqual(photos.url(for: player(21)), "https://owcdn.net/img/2.png")
        XCTAssertNil(photos.url(for: player(12)), "VLR.GG's silhouette isn't a photo")
        XCTAssertNil(photos.url(for: player(13)))
        XCTAssertNil(photos.url(for: player(99)), "Not on the roster")
        XCTAssertNil(photos.url(for: player(nil)))
        XCTAssertFalse(photos.isPending(teamID: 1))
        XCTAssertFalse(photos.isPending(teamID: nil))
        let requests = await rosters.requests
        XCTAssertEqual(requests.sorted(), [1, 2])
    }

    func testFailedRosterShowsInitialsAndIsTriedAgain() async {
        let rosters = Rosters(isFailing: true)
        let photos = PlayerPhotos { try await rosters.roster($0) }

        await photos.load(teamIDs: [1])
        XCTAssertFalse(photos.isPending(teamID: 1))
        XCTAssertNil(photos.url(for: player(11)))

        await rosters.recover()
        await photos.load(teamIDs: [1])
        XCTAssertEqual(photos.url(for: player(11)), "https://owcdn.net/img/1.png")
    }
}
