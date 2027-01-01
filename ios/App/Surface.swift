import SwiftUI
import AVFoundation

struct Surface: UIViewRepresentable {
    @ObservedObject var remote: Remote
    let clear: Int
    func makeUIView(context: Context) -> Pad { Pad(remote) }
    func updateUIView(_ pad: Pad,context: Context) {
        if pad.clear != clear { pad.lines.removeAll(); pad.clear = clear }
        pad.setNeedsDisplay()
    }
}
final class Pad: UIView {
    struct Stroke {
        var points: [CGPoint]
        let prefs: Preferences
        var end: Double?
    }
    static let colors: [UIColor] = [.systemMint,.systemBlue,.systemRed,.systemOrange,.systemYellow,.systemPurple,.white,.black]
    var lines: [Stroke] { get { r.ink } set { r.ink = newValue } _modify { yield &r.ink } }
    var clear = 0
    var contacts = [UITouch:Int]()
    var active = [UITouch:Int]()
    var down = [UITouch:CGPoint]()
    var previous = CGPoint.zero
    var start = 0.0, count = 0, distance = 0.0
    var moved = false, dragging = false, zooming = false
    var hold: DispatchWorkItem?
    var fade: Timer?
    let r: Remote
    init(_ r: Remote) {
        self.r = r
        super.init(frame:.zero)
        isMultipleTouchEnabled = true
        isOpaque = false
        backgroundColor = .clear
        contentMode = .redraw
        if !lines.isEmpty { animate() }
    }
    required init?(coder: NSCoder) { fatalError() }
    deinit { fade?.invalidate(); hold?.cancel() }
    var box: CGRect {
        guard let image = r.image else { return bounds }
        return AVMakeRect(aspectRatio:image.size,insideRect:bounds.insetBy(dx:bounds.width*r.prefs.margin,dy:bounds.height*r.prefs.margin))
    }
    override func draw(_ rect: CGRect) {
        let b = box
        r.image?.draw(in:b)
        guard r.mode == .draw, r.image != nil, let ctx = UIGraphicsGetCurrentContext() else { return }
        ctx.clip(to:b)
        let c = r.crop
        for line in lines {
            let p = line.prefs
            let age = r.clock-(line.end ?? r.clock)
            let opacity = p.keep ? 1 : max(0,min(1,1-(age-p.delay)/p.fade))
            guard opacity > 0 else { continue }
            let path = UIBezierPath()
            path.lineWidth = p.width
            path.lineCapStyle = p.brush == 1 ? .square : .round
            path.lineJoinStyle = .round
            if p.brush == 2 { path.setLineDash([8,6],count:2,phase:0) }
            for (i,q) in line.points.enumerated() {
                let t = CGPoint(x:b.minX+(q.x-c.minX)*b.width/c.width,y:b.minY+(q.y-c.minY)*b.height/c.height)
                if i == 0 { path.move(to:t) }
                path.addLine(to:t)
            }
            Self.colors[p.color].withAlphaComponent(opacity*(p.brush == 1 ? 0.4:1)).setStroke()
            path.stroke()
        }
    }
    func send(_ t: UITouch,_ phase: UInt8) {
        let pad = r.mode == .pad
        let b = pad ? bounds : box
        let location = t.location(in:self)
        guard b.width > 0, b.height > 0 else { return }
        if phase == 0 {
            guard b.contains(location), pad || (r.image != nil && r.clock-r.fresh < 1.5),
                  let id = (0..<(pad ? 5:10)).first(where:{ !contacts.values.contains($0) }) else { return }
            contacts[t] = id
        }
        guard let id = contacts[t] else { return }
        let c = pad ? CGRect(x:0,y:0,width:1,height:1) : r.crop
        let x = c.minX+min(1,max(0,(location.x-b.minX)/b.width))*c.width
        let y = c.minY+min(1,max(0,(location.y-b.minY)/b.height))*c.height
        let force = t.maximumPossibleForce > 0 ? t.force/t.maximumPossibleForce : 0.5
        var d = Data([UInt8(id),phase])
        d.append(Data.floats([Float(x),Float(y),Float(min(1,max(0,force)))]))
        if !pad { d.put(r.revision) }
        r.send(pad ? 10:8,d)
        if r.mode == .draw {
            if phase == 0 && r.prefs.brush != 3 {
                active[t] = lines.count
                lines.append(Stroke(points:[],prefs:r.prefs))
            }
            if let i = active[t], lines.indices.contains(i) {
                if lines[i].points.count < 20000 { lines[i].points.append(CGPoint(x:x,y:y)) }
                if phase >= 2 {
                    lines[i].end = r.clock
                    active.removeValue(forKey:t)
                    animate()
                }
                setNeedsDisplay()
            }
        }
        if phase >= 2 { contacts.removeValue(forKey:t) }
    }
    func animate() {
        guard fade == nil else { return }
        fade = Timer.scheduledTimer(withTimeInterval:0.04,repeats:true) { [weak self] timer in
            guard let self else { timer.invalidate(); return }
            if self.active.isEmpty {
                self.lines.removeAll { line in !line.prefs.keep && self.r.clock-(line.end ?? self.r.clock) > line.prefs.delay+line.prefs.fade }
                if self.lines.count > 512 { self.lines.removeFirst(self.lines.count-512) }
            }
            self.setNeedsDisplay()
            if !self.lines.contains(where:{ !$0.prefs.keep }) { timer.invalidate(); self.fade = nil }
        }
    }
    var centerPoint: CGPoint {
        let pts = down.keys.map { $0.location(in:self) }
        let n = CGFloat(max(1,pts.count))
        return CGPoint(x:pts.reduce(0){$0+$1.x}/n,y:pts.reduce(0){$0+$1.y}/n)
    }
    var span: CGFloat {
        let p = down.keys.map { $0.location(in:self) }
        return p.count < 2 ? 0 : hypot(p[1].x-p[0].x,p[1].y-p[0].y)
    }
    override func touchesBegan(_ touches: Set<UITouch>,with event: UIEvent?) {
        if r.prefs.overlay && r.game.base != Report() { return }
        if down.isEmpty { start = r.clock; moved = false; count = 0; zooming = false }
        for t in touches { down[t] = t.location(in:self) }
        count = max(count,down.count)
        previous = centerPoint
        distance = span
        hold?.cancel()
        if r.mode == .draw && r.prefs.zoom && down.count >= 2 {
            for t in Array(contacts.keys) { send(t,3) }
            zooming = true
        } else if r.mode != .pad || r.prefs.precision {
            for t in touches { send(t,0) }
        } else if count == 1 {
            let work = DispatchWorkItem { [weak self] in
                guard let self, self.down.count == 1, !self.moved, self.window != nil else { return }
                self.dragging = true
                UIImpactFeedbackGenerator(style:.medium).impactOccurred()
                self.r.button(self.r.prefs.taps[0],true)
            }
            hold = work
            DispatchQueue.main.asyncAfter(deadline:.now()+r.prefs.hold,execute:work)
        }
    }
    override func touchesMoved(_ touches: Set<UITouch>,with event: UIEvent?) {
        guard !down.isEmpty else { return }
        let now = centerPoint
        let dx = now.x-previous.x, dy = now.y-previous.y
        defer { previous = now; distance = span }
        if zooming {
            let b = box, c = r.requested
            guard down.count == 2, span > 3, distance > 3, b.width > 0, b.height > 0 else { return }
            let w = min(1,max(1/16,c.width*distance/span))
            let x = c.minX+((previous.x-b.minX)*c.width-(now.x-b.minX)*w)/b.width
            let y = c.minY+((previous.y-b.minY)*c.height-(now.y-b.minY)*w)/b.height
            r.requested = CGRect(x:max(0,min(1-w,x)),y:max(0,min(1-w,y)),width:w,height:w)
        } else if r.mode != .pad || r.prefs.precision {
            for t in touches { send(t,1) }
        } else {
            for (t,p) in down {
                let q = t.location(in:self)
                if hypot(p.x-q.x,p.y-q.y) > 4 { moved = true; hold?.cancel() }
            }
            if down.count == 1 && count == 1 { r.move(dx*r.prefs.gain,dy*r.prefs.gain) }
            if down.count == 2 { r.move(dx*r.prefs.scroll,-dy*r.prefs.scroll,wheel:true) }
        }
    }
    func end(_ touches: Set<UITouch>,_ cancel: Bool) {
        hold?.cancel()
        guard !down.isEmpty else { return }
        if cancel { moved = true }
        for t in touches { send(t,cancel ? 3:2); down.removeValue(forKey:t) }
        previous = centerPoint
        if down.isEmpty {
            if dragging { r.button(r.prefs.taps[0],false); dragging = false }
            else if !moved && r.mode == .pad && !r.prefs.precision && (1...3).contains(count) && r.clock-start < r.prefs.hold { r.click(r.prefs.taps[count-1]) }
        }
    }
    override func touchesEnded(_ touches: Set<UITouch>,with event: UIEvent?) { end(touches,false) }
    override func touchesCancelled(_ touches: Set<UITouch>,with event: UIEvent?) { end(touches,true) }
}
