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

    func testSwipeMappingAndFavoriteIsolation() {
        XCTAssertEqual(TVGestures.direction(.zero),.ok)
        XCTAssertEqual(TVGestures.direction(CGSize(width:8,height:80)),.down)
        XCTAssertEqual(TVGestures.direction(CGSize(width:-50,height:-11)),.left)
        XCTAssertNotEqual(TVFavorite.key("LG"),TVFavorite.key("Samsung"))
        let item = TVItem(id:"1",name:"One")
        XCTAssertNotEqual(TVFavorite(kind:"Channel",item:item).id,TVFavorite(kind:"App",item:item).id)
    }
}
