import Dispatch
import Foundation

/// Milliseconds counted from the same press, matching Android's AirTiming.
struct AirTiming: Equatable {
    static let defaultAim = 150, defaultMove = 1000
    static let maxAim = 1500, maxMove = 3000, step = 25
    let aim: Int
    let move: Int

    init(aim: Int = AirTiming.defaultAim, move: Int = AirTiming.defaultMove) {
        self.aim = max(0, min(aim, Self.maxAim))
        self.move = max(self.aim, min(move, Self.maxMove))
    }
    func canClick(_ elapsed: Int) -> Bool { elapsed < aim }
    func canMove(_ elapsed: Int) -> Bool { elapsed >= move }
}

/// Snapshot the timing when the finger lands. Ignore movement before unlock.
struct AirPress {
    let start: DispatchTime
    let timing: AirTiming
    let origin: CGPoint
    private var anchor = CGSize.zero
    private(set) var moved = false
    private var tap = true

    init(start: DispatchTime, timing: AirTiming, origin: CGPoint) {
        self.start = start
        self.timing = timing
        self.origin = origin
    }
    var deadline: DispatchTime { start + .milliseconds(timing.aim) }

    private func elapsed(_ time: DispatchTime) -> Int {
        guard time >= start else { return 0 }
        return Int((time.uptimeNanoseconds - start.uptimeNanoseconds) / 1_000_000)
    }
    func canClick(at time: DispatchTime, location: CGPoint) -> Bool {
        tap && !moved && timing.canClick(elapsed(time)) && inside(location)
    }
    private func inside(_ position: CGPoint) -> Bool {
        // A 58-point control with a 10-point tolerance for thumb movement.
        abs(position.x - origin.x) <= 39 && abs(position.y - origin.y) <= 39
    }
    mutating func drag(at time: DispatchTime, translation: CGSize, location: CGPoint) -> CGPoint? {
        if !inside(location) { tap = false }
        guard timing.canMove(elapsed(time)) else {
            anchor = translation
            return nil
        }
        let dx = translation.width - anchor.width, dy = translation.height - anchor.height
        guard moved || hypot(dx, dy) > 10 else { return nil }
        moved = true
        return CGPoint(x: origin.x + dx, y: origin.y + dy)
    }
}
