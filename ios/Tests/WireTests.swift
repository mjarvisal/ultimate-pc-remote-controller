import Security
import XCTest
@testable import UltimateRemote

final class WireTests: XCTestCase {
    func testMediaAndReport() {
        XCTAssertEqual(Video.units([0,0,1,7,9,0,0,0,1,8]),[[7,9],[8]])
        var r = Report()
        r.axes[0] = -2
        r.axes[4] = -1
        XCTAssertEqual(r.bytes.count,28)
        XCTAssertEqual(r.bytes.number(4,4),UInt64(Float(-1).bitPattern))
        XCTAssertEqual(r.bytes.number(20,4),0)
    }
    func testKeyboardTables() {
        XCTAssertEqual(Board.all.count,140)
        XCTAssertTrue(Board.all.contains { $0[0] == "fi" })
        XCTAssertTrue(Board.rows.flatMap { $0 }.contains(269))
    }
    func testWindowsReadyPacket() {
        let d = Data([85,82,1,128,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,0,0,0,0,0,0,0,1,0,0,0,0,0,0,3,232,78,235,144,172])
        XCTAssertTrue(Wire(session:Data(1...16)).valid(d,1))
        XCTAssertFalse(Wire(session:Data(0...15)).valid(d,1))
        XCTAssertFalse(Wire(session:Data(1...16)).valid(Data(d.prefix(39)),1))
    }
    func testMotionMapping() {
        var m = Mapping()
        XCTAssertEqual(m.output(0.02),0)
        m.direction = 2
        m.subtract = true
        XCTAssertEqual(m.output(1),0)
        XCTAssertEqual(m.output(-1),-1)
    }
    func testPersistentIdentity() throws {
        let identity = try Credentials.identity()
        var cert: SecCertificate?
        XCTAssertEqual(SecIdentityCopyCertificate(identity,&cert),errSecSuccess)
        let pin = try Credentials.pin(XCTUnwrap(cert))
        XCTAssertEqual(pin.count,32)
        var second: SecCertificate?
        let again = try Credentials.identity()
        XCTAssertEqual(SecIdentityCopyCertificate(again,&second),errSecSuccess)
        XCTAssertEqual(try Credentials.pin(XCTUnwrap(second)),pin)
    }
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
