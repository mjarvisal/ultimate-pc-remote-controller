import Dispatch
import XCTest
@testable import UltimateRemote

final class AirTimingTests: XCTestCase {
    func testDefaultsAndBounds() {
        let t = AirTiming()
        XCTAssertEqual(t.aim, 150)
        XCTAssertEqual(t.move, 1000)
        XCTAssertTrue(t.canClick(149))
        XCTAssertFalse(t.canClick(150))
        XCTAssertFalse(t.canMove(999))
        XCTAssertTrue(t.canMove(1000))
        XCTAssertFalse(AirTiming(aim: 0).canClick(0))
        XCTAssertEqual(AirTiming(aim: -50, move: 9000), AirTiming(aim: 0, move: 3000))
        XCTAssertEqual(AirTiming(aim: 2500, move: 100), AirTiming(aim: 1500, move: 1500))
    }
    func testRepositionStartsAtUnlockAndStopsClicking() {
        let start = DispatchTime.now()
        let p = CGPoint(x: 80, y: 80)
        var press = AirPress(start: start, timing: AirTiming(), origin: p)
        XCTAssertTrue(press.canClick(at: start + .milliseconds(149), location: p))
        XCTAssertFalse(press.canClick(at: press.deadline, location: p))
        XCTAssertNil(press.drag(at: start + .milliseconds(999), translation: CGSize(width: 20, height: 0), location: p))
        XCTAssertNil(press.drag(at: start + .milliseconds(1000), translation: CGSize(width: 21, height: 0), location: p))
        let moved = press.drag(at: start + .milliseconds(1001), translation: CGSize(width: 35, height: 0), location: p)
        XCTAssertEqual(moved, CGPoint(x: 95, y: 80))
        XCTAssertTrue(press.moved)
        var slip = AirPress(start: start, timing: AirTiming(), origin: p)
        XCTAssertNil(slip.drag(at: start, translation: .zero, location: .zero))
        XCTAssertFalse(slip.canClick(at: start + .milliseconds(10), location: p))
    }
    func testOldPreferencesKeepTheirSettings() throws {
        var old = Preferences()
        old.gain = 3.2
        let data = try JSONEncoder().encode(old)
        XCTAssertFalse(String(decoding: data, as: UTF8.self).contains("airAimMs"))
        var loaded = try JSONDecoder().decode(Preferences.self, from: data)
        XCTAssertEqual(loaded.airTiming, AirTiming())
        XCTAssertEqual(loaded.gain, 3.2)
        loaded.airTiming = AirTiming(aim: 325, move: 1200)
        let saved = try JSONEncoder().encode(loaded)
        let again = try JSONDecoder().decode(Preferences.self, from: saved)
        XCTAssertEqual(again.airTiming, loaded.airTiming)
    }
}
