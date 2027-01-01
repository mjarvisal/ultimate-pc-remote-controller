import XCTest
@testable import UltimateRemote

final class WireTests: XCTestCase {
    func testFrame() {
        XCTAssertEqual(Data("123456789".utf8).crc,0xcbf43926)
        let w = Wire(session:Data(1...16))
        var d = Data(w.frame(1,1).dropFirst(4))
        XCTAssertTrue(w.valid(d,1))
        XCTAssertFalse(w.valid(d,2))
        d[3] ^= 1
        XCTAssertFalse(w.valid(d,1))
    }
    func testInvitation() {
        var d = Data([4,192,168,1,9])
        d.put(UInt16(47381))
        d.put(UInt64(110))
        d.append(Data(0..<64))
        let s = "urpc:1:"+d.base64EncodedString().replacingOccurrences(of:"=",with:"")
        XCTAssertEqual(Invitation(s,now:100)?.host,"192.168.1.9")
        XCTAssertNil(Invitation(s,now:110))
        XCTAssertNil(Invitation("urpc:1:",now:0))
    }
}
