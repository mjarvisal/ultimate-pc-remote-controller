import SwiftUI
import CoreMotion
import GameController

extension Remote {
    func move(_ x: Double,_ y: Double, wheel: Bool = false) {
        guard x.isFinite && y.isFinite && (wheel || DispatchTime.now() >= game.pauseUntil) else { return }
        var d = Data()
        for v in [x,y] { d.put(Int32(max(-32000,min(32000,v.rounded())))) }
        send(wheel ? 4 : 2,d)
    }
    func button(_ b: Int,_ down: Bool) { if b > 0 { send(3,Data([UInt8(b),down ? 1:0])) } }
    func click(_ b: Int) { button(b,true); button(b,false) }
    func key(_ vk: Int,_ down: Bool) {
        var d = Data()
        d.put(UInt16(vk))
        d.append(down ? 1 : 0)
        send(6,d)
    }
    func press(_ vk: Int) { key(vk,true); key(vk,false) }
}
struct Report: Equatable {
    var mask: UInt32 = 0
    var axes = [Float](repeating:0,count:6)
    var bytes: Data {
        var d = Data()
        d.put(mask & 16383)
        return d+Data.floats(axes.enumerated().map { max($0.offset < 4 ? -1 : 0,min(1,$0.element)) })
    }
    init() {}
    init(_ p: GCExtendedGamepad) {
        let buttons: [GCControllerButtonInput?] = [p.buttonMenu,p.buttonOptions,p.buttonA,p.buttonB,p.buttonX,p.buttonY,p.dpad.up,p.dpad.down,p.dpad.left,p.dpad.right,p.leftShoulder,p.rightShoulder,p.leftThumbstickButton,p.rightThumbstickButton]
        for (i,b) in buttons.enumerated() where b?.isPressed == true { mask |= 1 << i }
        axes = [p.leftThumbstick.xAxis.value,p.leftThumbstick.yAxis.value,p.rightThumbstick.xAxis.value,p.rightThumbstick.yAxis.value,p.leftTrigger.value,p.rightTrigger.value]
    }
}
final class Game {
    static let profiles = ["Steering wheel","Steering + pedals","Right stick aim","Precision aim on LT","Gyro mouse","Gyro mouse on hold","Flight yoke","Lean to strafe","Custom"]
    unowned let r: Remote
    let motion = CMMotionManager()
    var tick: Timer?
    var base = Report(), sent = Report()
    var pauseUntil = DispatchTime.now()
    var air = false, held = false
    var neutral: CMAttitude?
    var dx = 0.0, dy = 0.0
    init(_ owner: Remote) { r = owner }
    func clear() { pauseUntil = .now(); base = Report(); sent = Report(); air = false; held = false; neutral = nil }
    func start() {
        tick?.invalidate()
        motion.deviceMotionUpdateInterval = 1/100
        motion.startDeviceMotionUpdates()
        tick = Timer(timeInterval:1/90,repeats:true) { [weak self] _ in self?.update() }
        RunLoop.main.add(tick!,forMode:.common)
    }
    func stop() { tick?.invalidate(); motion.stopDeviceMotionUpdates(); clear() }
    func orient(_ x: Double,_ y: Double) -> (Double,Double) {
        let o = (UIApplication.shared.connectedScenes.first as? UIWindowScene)?.interfaceOrientation
        switch o {
        case .landscapeLeft: return (-y,x)
        case .landscapeRight: return (y,-x)
        case .portraitUpsideDown: return (-x,-y)
        default: return (x,y)
        }
    }
    func update() {
        let p = r.prefs
        guard r.online, !r.settings, r.keyboard == 0 else { return }
        let virtual = p.overlay && r.mode == .pad
        let pad = p.hardware && !virtual ? GCController.controllers().first?.extendedGamepad : nil
        var state = virtual ? base : pad.map { Report($0) } ?? Report()
        if let m = motion.deviceMotion, r.clock-m.timestamp < 0.2 {
            if neutral == nil { neutral = m.attitude.copy() as? CMAttitude }
            let (x,y) = orient(-m.rotationRate.y,-m.rotationRate.x)
            let active = p.gyro && (virtual || (pad != nil && p.fusion))
            if air || (active && (p.profile == 4 || (p.profile == 5 && held))) {
                dx += x*p.air*(p.invertX ? -1:1)
                dy += y*p.air*(p.invertY ? -1:1)
                if abs(dx) >= 1 || abs(dy) >= 1 {
                    r.move(dx,dy)
                    dx -= dx.rounded()
                    dy -= dy.rounded()
                }
            }
            if active, let zero = neutral, let a = m.attitude.copy() as? CMAttitude {
                a.multiply(byInverseOf:zero)
                let (_,pitch) = orient(a.roll,a.pitch)
                func axis(_ value: Double) -> Float {
                    Float(abs(value) < p.dead ? 0 : value*p.strength)
                }
                let steer = axis(-a.yaw*180/Double.pi/p.angle)
                let tilt = axis(pitch*180/Double.pi/p.angle)
                switch p.profile {
                case 0,1,6,7:
                    state.axes[0] += steer*(p.profile == 7 ? 1.6:1)
                    if p.profile == 1 {
                        state.axes[4] = max(state.axes[4],tilt)
                        state.axes[5] = max(state.axes[5],-tilt)
                    }
                    if p.profile == 6 { state.axes[1] -= tilt; state.axes[2] += axis(x) }
                case 2,3:
                    if p.profile == 2 || state.axes[4] > 0.1 {
                        let gain: Float = p.profile == 2 ? 0.65 : 0.25
                        state.axes[2] += axis(x)*gain
                        state.axes[3] -= axis(y)*gain
                    }
                case 8:
                    let (yaw,up) = orient(-a.roll,a.pitch)
                    let scale = 180/Double.pi/p.angle
                    let angles = [yaw*scale,up*scale,-a.yaw*scale]
                    let rates = [x/Double.pi,-y/Double.pi,-m.rotationRate.z/Double.pi]
                    var mouse = [0.0,0.0]
                    for map in p.maps {
                        let value = map.output((map.rate ? rates:angles)[map.axis])
                        if map.destination < 6 { state.axes[map.destination] += Float(value) }
                        else { mouse[map.destination-6] += value*p.air }
                    }
                    if mouse != [0,0] { r.move(mouse[0],mouse[1]) }
                default: break
                }
            }
        }
        if state != sent { r.send(11,state.bytes); sent = state }
    }
}
