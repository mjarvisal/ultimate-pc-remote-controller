import XCTest
@testable import UltimateRemote

final class TVModeTests: XCTestCase {
    @MainActor func testSwitchPreservesPCSessionWithoutForwardingInput() async {
        let r = Remote()
        let session = r.generation
        r.online = true
        r.mode = .draw
        r.keyboard = 2
        r.game.base.mask = 16
        r.game.air = true
        r.showTV(true)
        XCTAssertTrue(r.online)
        XCTAssertEqual(r.generation,session)
        XCTAssertFalse(r.wantsPreview)
        XCTAssertEqual(r.game.base,Report())
        XCTAssertFalse(r.game.air)
        XCTAssertEqual(r.keyboard,0)
        r.showTV(false)
        XCTAssertTrue(r.online)
        XCTAssertEqual(r.generation,session)
        XCTAssertTrue(r.wantsPreview)
        XCTAssertEqual(r.mode,.draw)
        r.close()
    }
}
