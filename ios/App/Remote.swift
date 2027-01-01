import SwiftUI
import Security
import Network

struct PC: Codable, Identifiable {
    var host: String
    var port: UInt16
    var pin: Data
    var id: String { "[\(host)]:\(port)" }
}
enum Mode: String, CaseIterable { case pad = "Touchpad", draw = "Drawing", screen = "Touchscreen" }
struct Preferences: Codable {
    var gain = 1.2, scroll = 2.0, air = 16.0, hold = 0.45
    var invertX = false, invertY = false, left = false, precision = false
    var taps = [1,2,3]
    var follow = true, live = true, overlay = false, hardware = false, fusion = false
    var maps = [Mapping()]
    var profile = 0, gyro = false, strength = 1.0, dead = 0.05, angle = 45.0
    var preview = false, margin = 0.05, zoom = true, codec = 0
    var fps = 12.0, edge = 1280.0, kbps = 6000.0
    var brush = 0, color = 0, width = 3.0, delay = 0.6, fade = 1.2, keep = false
    var pointerX = 0.88, pointerY = 0.8
}
final class Remote: ObservableObject {
    @Published var prefs = (UserDefaults.standard.data(forKey:"options").flatMap { try? JSONDecoder().decode(Preferences.self,from:$0) }) ?? Preferences() {
        didSet { UserDefaults.standard.set(try? JSONEncoder().encode(prefs),forKey:"options") }
    }
    @Published var servers = (UserDefaults.standard.data(forKey:"pcs").flatMap { try? JSONDecoder().decode([PC].self,from:$0) }) ?? [PC]() {
        didSet { UserDefaults.standard.set(try? JSONEncoder().encode(servers),forKey:"pcs") }
    }
    @Published var notice = "Select a PC or scan its QR code"
    @Published var compare = ""
    @Published var busy = false
    @Published var online = false
    @Published var settings = false
    @Published var tvMode = false
    func showTV(_ active: Bool) {
        guard tvMode != active else { return }
        // Release PC holds once. Keep the PC control channel and heartbeat alive.
        reset()
        keyboard = 0
        autoKeyboard = false
        tvMode = active
        if active { game.stop() }
        else if online { game.start() }
    }
    @Published var keyboard = 0
    @Published var mode = Mode.pad
    @Published var image: UIImage?
    @Published var stats = ""
    @Published var resetID = UUID()
    @Published var crop = CGRect(x:0,y:0,width:1,height:1)
    var requested = CGRect(x:0,y:0,width:1,height:1)
    var revision: UInt32 = 0
    var fresh = 0.0
    var ink = [Pad.Stroke]()
    var control: Channel?, media: Channel?
    var pendingApproval: (()->Void)?
    var retry: DispatchWorkItem?
    var timer: Timer?
    var autoKeyboard = false
    var generation = UUID()
    var decoder = Video()
    lazy var game = Game(self)
    var clock: Double { ProcessInfo.processInfo.systemUptime }
    var wantsPreview: Bool { !tvMode && (mode != .pad || prefs.preview) }
    var pulling = false, mediaReady = false
    var nextPull = 0.0, heartbeat = 0.0, deadline = 0.0
    var total = 0, statsTime = 0.0
    func send(_ kind: UInt8, _ data: Data = Data()) { if online { control?.send(kind,data) } }
    func reset() {
        send(7)
        game.clear()
        resetID = UUID()
    }
    func close(_ reason: String = "Disconnected") {
        generation = UUID()
        retry?.cancel()
        timer?.invalidate()
        reset()
        game.stop()
        control?.stop()
        control = nil
        media?.stop()
        media = nil
        online = false
        busy = false
        compare = ""
        pendingApproval = nil
        keyboard = 0
        autoKeyboard = false
        notice = reason
        image = nil
        ink.removeAll()
        stats = ""
        revision = 0
        fresh = 0
        requested = CGRect(x:0,y:0,width:1,height:1)
        decoder = Video()
    }
    func connect(_ host: String, _ port: UInt16, qr: Invitation? = nil, attempts: Int = 1, savedOnly: Bool = false) {
        close()
        var pc = PC(host:host,port:port,pin:Data())
        let old = servers.first { $0.id == pc.id }
        guard !host.isEmpty, port >= 1024, !savedOnly || old != nil else { notice = "Check address and port"; return }
        if let qr, let old, old.pin != qr.pin { notice = "PC identity changed. Verify the PC before forgetting it."; return }
        let token = generation
        do {
            let identity = try Credentials.identity()
            var uuid = UUID().uuid
            let wire = Wire(session:withUnsafeBytes(of:&uuid) { Data($0) })
            let link = try Channel(host,port,identity,qr?.pin ?? old?.pin,wire)
            control = link
            busy = true
            notice = "Connecting to \(host)…"
            deadline = clock+9
            var hello = false, approved = false
            link.failed = { [weak self] reason in
                guard let self, self.generation == token else { return }
                let more = !self.online && attempts > 1
                self.close(reason)
                if more {
                    self.busy = true
                    self.notice = "Retrying · \(attempts-1) remaining"
                    let current = self.generation
                    let task = DispatchWorkItem { [weak self] in
                        guard self?.generation == current else { return }
                        self?.connect(host,port,attempts:attempts-1,savedOnly:true)
                    }
                    self.retry = task
                    DispatchQueue.main.asyncAfter(deadline:.now()+1,execute:task)
                }
            }
            link.status = { [weak self,weak link] status in
                guard let self, let link, link.peer.count == 32 else { return }
                pc.pin = link.peer
                self.deadline = self.clock+90
                let label = Data("Ultimate Remote iOS".utf8)
                if let qr, status == 3 {
                    var cert: SecCertificate?
                    guard SecIdentityCopyCertificate(identity,&cert) == errSecSuccess, let cert, let pin = try? Credentials.pin(cert) else { self.close("Missing certificate"); return }
                    self.notice = "Compare phone code on PC\n"+pin.grouped(6)
                    hello = true
                    link.send(12,qr.ticket+label,hello:true)
                } else if status == 1 && old != nil && qr == nil {
                    hello = true
                    link.send(0,hello:true)
                } else if status == 2 && qr == nil && !savedOnly {
                    self.compare = link.peer.grouped(12)
                    self.notice = "Verify all fingerprint groups on Windows"
                    self.pendingApproval = { [weak self,weak link] in
                        let pin = String(format:"%08d",Int.random(in:0...99999999))
                        self?.notice = "Enter on Windows\n"+pin
                        hello = true
                        link?.send(0,Data(pin.utf8)+label,hello:true)
                        self?.compare = ""
                        self?.pendingApproval = nil
                    }
                } else { link.stop("Open pairing on Windows or check the saved PC") }
            }
            link.received = { [weak self,weak link] kind,data in
                guard let self, let link, hello else { link?.stop("Unexpected response"); return }
                if self.online {
                    if kind == 130 && self.prefs.follow && data.count == 1 && !self.settings && !self.tvMode {
                        if data.first == 1 && self.keyboard == 0 { self.autoKeyboard = true; self.keyboard = 1 }
                        if data.first == 0 && self.autoKeyboard { self.keyboard = 0; self.autoKeyboard = false }
                    } else if kind == 136 && data.count == 4 { self.display(UInt32(data.number(0,4))) }
                    else if kind != 129 && kind != 130 && kind != 136 { link.stop("Unknown response") }
                } else if kind == 134 && qr != nil && !approved && data.isEmpty {
                    approved = true
                    link.send(13,hello:true)
                } else if kind == 128 && data.isEmpty && (qr == nil || approved) {
                    self.servers = [pc]+self.servers.filter { $0.id != pc.id }
                    self.busy = false
                    self.online = true
                    self.settings = false
                    self.notice = host
                    if !self.tvMode { self.game.start() }
                    self.nextPull = 0
                } else { link.stop("Pairing failed") }
            }
            timer = Timer(timeInterval:0.008,repeats:true) { [weak self,weak link] _ in
                guard let self, let link else { return }
                let now = self.clock
                if !self.online { if now > self.deadline { link.stop("Connection timed out") }; return }
                if now-link.last > 3 { link.stop("Heartbeat lost"); return }
                if now-self.heartbeat >= 0.28 { self.send(1); self.heartbeat = now }
                self.preview(pc,identity,wire)
            }
            RunLoop.main.add(timer!,forMode:.common)
            link.start()
        } catch { close("Unable to load device identity · \(error)") }
    }
    func display(_ r: UInt32) {
        guard r != revision else { return }
        revision = r
        reset()
        requested = CGRect(x:0,y:0,width:1,height:1)
        image = nil
        fresh = 0
    }
    func preview(_ pc: PC,_ identity: SecIdentity,_ wire: Wire) {
        if !wantsPreview {
            media?.stop()
            media = nil
            image = nil
            fresh = 0
            return
        }
        if image != nil && clock-fresh > 1.5 { image = nil; if mode != .pad { reset() }; stats = "Preview stalled" }
        if let m = media, clock-m.last > 4 { m.stop("Preview timeout") }
        guard clock >= nextPull else { return }
        if media == nil {
            guard let m = try? Channel(pc.host,pc.port,identity,pc.pin,wire) else { return }
            media = m
            decoder = Video()
            pulling = false
            mediaReady = false
            m.failed = { [weak self] reason in
                self?.media = nil
                self?.stats = reason
                self?.nextPull = ProcessInfo.processInfo.systemUptime+1
            }
            m.status = { [weak m] s in
                if s == 1 { m?.send(14,hello:true) } else { m?.stop("Media unavailable") }
            }
            m.received = { [weak self,weak m] kind,d in
                guard let self, let m, m === self.media else { return }
                self.pulling = false
                switch kind {
                case 128: self.mediaReady = true
                case 132: self.stats = "Enable Share screen on the PC"; self.nextPull = self.clock+1
                case 133: self.nextPull = self.clock+0.08
                case 135 where d.count > 32:
                    let rev = UInt32(d.number(16,4))
                    guard rev >= self.revision else { return }
                    self.display(rev)
                    let v = [0,4,8,12].map { CGFloat(Float(bitPattern:UInt32(d.number($0,4)))) }
                    guard v.allSatisfy({ (0...1).contains($0) }), v[2] > 0, v[3] > 0,
                          d.number(20,2) <= 4096, d.number(22,2) <= 4096 else { m.stop("Invalid picture"); return }
                    let rect = CGRect(x:v[0],y:v[1],width:v[2],height:v[3])
                    self.total += d.count
                    if self.clock-self.statsTime > 1 {
                        let rate = Int(Double(self.total)*8/(self.clock-self.statsTime)/1000)
                        self.stats = (d[26] == 1 ? "WGC" : "GDI")+" · "+(d[24] == 0 ? "JPEG" : d[24] == 1 ? "AVC" : "HEVC")+" · \(d.number(20,2))×\(d.number(22,2)) · \(rate) kb/s"
                        self.total = 0
                        self.statsTime = self.clock
                    }
                    self.decoder.decode(d) { [weak self,weak m] frame in
                        guard let self, let m, self.media === m, self.revision == rev else { return }
                        self.image = frame
                        self.crop = rect
                        self.fresh = self.clock
                    }
                default: m.stop("Invalid media response")
                }
            }
            m.start()
        }
        guard mediaReady, !pulling else { return }
        let r = requested
        var body = Data.floats([r.minX,r.minY,r.width,r.height].map { Float($0) })
        body.put(UInt32(prefs.edge))
        body.put(UInt32(prefs.edge))
        body.append(contentsOf:[UInt8(prefs.codec),UInt8(prefs.fps),0,0])
        body.put(UInt32(prefs.kbps))
        pulling = true
        nextPull = clock+1/prefs.fps
        media?.send(15,body)
    }
}
