import SwiftUI
import VisionKit

struct Scan: UIViewControllerRepresentable {
    let found: (String)->Void
    class Coordinator: NSObject, DataScannerViewControllerDelegate {
        var found: ((String)->Void)?
        func dataScanner(_ scanner: DataScannerViewController,didAdd items: [RecognizedItem],allItems: [RecognizedItem]) {
            for item in items {
                if case .barcode(let b) = item, let s = b.payloadStringValue, s.hasPrefix("urpc:1:") {
                    scanner.stopScanning()
                    found?(s)
                    found = nil
                    return
                }
            }
        }
    }
    func makeCoordinator() -> Coordinator { let c = Coordinator(); c.found = found; return c }
    func makeUIViewController(context: Context) -> DataScannerViewController {
        let vc = DataScannerViewController(recognizedDataTypes:[.barcode(symbologies:[.qr])],isHighlightingEnabled:true)
        vc.delegate = context.coordinator
        DispatchQueue.main.async { try? vc.startScanning() }
        return vc
    }
    func updateUIViewController(_ vc: DataScannerViewController,context: Context) {}
}
struct Connect: View {
    @ObservedObject var r: Remote
    @State var host = ""
    @State var port = "47381"
    @State var scan = false
    @State var forget: PC?
    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Label(r.notice,systemImage:r.busy ? "network":"desktopcomputer").monospacedDigit()
                    if !r.compare.isEmpty {
                        Text(r.compare).font(.system(.headline,design:.monospaced))
                        Button("All groups match · Continue") { r.pendingApproval?() }
                    }
                    if r.busy { Button("Stop connection attempts",role:.destructive) { r.close() } }
                }
                if !r.busy {
                    if !r.servers.isEmpty {
                        Section("Paired servers") {
                            ForEach(r.servers) { pc in
                                Button(pc.id) { r.connect(pc.host,pc.port) }
                                    .swipeActions { Button("Forget",role:.destructive) { forget = pc } }
                            }
                        }
                    }
                    Section("Open pairing in the Windows app") {
                        Button { scan = true } label: { Label("Scan PC invitation",systemImage:"qrcode.viewfinder") }
                            .disabled(!DataScannerViewController.isSupported || !DataScannerViewController.isAvailable)
                        TextField("IP address or host",text:$host).textInputAutocapitalization(.never).autocorrectionDisabled()
                        TextField("Port",text:$port).keyboardType(.numberPad)
                        Button("Connect with PIN") { r.connect(host.trimmingCharacters(in:.whitespaces),UInt16(port) ?? 0) }
                            .disabled(host.isEmpty)
                    }
                    Section { Text("Unofficial iOS preview · 0.5.1 (2)\nUse a trusted Wi-Fi network or VPN.").font(.footnote) }
                }
            }.navigationTitle("Ultimate PC Remote")
            .confirmationDialog("Forget this PC and its trusted key?",isPresented:Binding(get:{forget != nil},set:{if !$0 { forget = nil }})) {
                Button("Forget PC",role:.destructive) { if let pc = forget { r.servers.removeAll { $0.id == pc.id } } }
            }
            .sheet(isPresented:$scan) {
                NavigationStack {
                    Scan { s in
                        scan = false
                        guard let qr = Invitation(s) else { r.notice = "Invalid or expired invitation"; return }
                        r.connect(qr.host,qr.port,qr:qr)
                    }.navigationTitle("Scan Windows QR").navigationBarTitleDisplayMode(.inline)
                    .toolbar { Button("Cancel") { scan = false } }
                }
            }
        }
    }
}
struct Settings: View {
    @ObservedObject var r: Remote
    func slider(_ label: String,_ value: Binding<Double>,_ range: ClosedRange<Double>,_ step: Double = 0.1) -> some View {
        VStack {
            HStack { Text(label); Spacer(); Text(value.wrappedValue.formatted(.number.precision(.fractionLength(0...2)))).monospacedDigit() }
            Slider(value:value,in:range,step:step)
        }
    }
    private var airMouse: some View {
        let timing = r.prefs.airTiming
        let aim = Binding<Double>(get: { Double(r.prefs.airTiming.aim) }, set: {
            r.prefs.airTiming = AirTiming(aim: Int($0.rounded()), move: r.prefs.airTiming.move)
        })
        let move = Binding<Double>(get: { Double(r.prefs.airTiming.move) }, set: {
            r.prefs.airTiming = AirTiming(aim: r.prefs.airTiming.aim, move: Int($0.rounded()))
        })
        return Section("Air mouse") {
            slider("Activation delay (ms)", aim, 0...Double(AirTiming.maxAim), Double(AirTiming.step))
            slider("Reposition delay (ms)", move, Double(timing.aim)...Double(AirTiming.maxMove), Double(AirTiming.step))
            Text(timing.aim == 0 ? "Aiming starts immediately. Tap to click is off." :
                "Release before aiming to left-click. Pointer movement pauses during the activation delay.")
                .font(.footnote)
            Text("Both delays start when you touch the button. Hold and slide after the second delay to move it.")
                .font(.footnote)
            Button("Reset both delays") { r.prefs.airTiming = AirTiming() }
            slider("Sensitivity",$r.prefs.air,1...60,1)
            Toggle("Invert horizontal",isOn:$r.prefs.invertX)
            Toggle("Invert vertical",isOn:$r.prefs.invertY)
            Toggle("Left-handed",isOn:$r.prefs.left)
            Button("Reset button position") { r.prefs.pointerX = 0.88; r.prefs.pointerY = 0.8 }
        }
    }
    var body: some View {
        NavigationStack {
            Form {
                Section("Touchpad") {
                    Toggle("Windows Precision Touchpad",isOn:$r.prefs.precision)
                    slider("Pointer gain",$r.prefs.gain,0.1...6)
                    slider("Scroll",$r.prefs.scroll,0.1...10)
                    slider("Drag delay (s)",$r.prefs.hold,0.2...1.5,0.05)
                    ForEach(0..<3,id:\.self) { i in
                        Picker("\(i+1)-finger tap",selection:$r.prefs.taps[i]) {
                            Text("Off").tag(0); Text("Left").tag(1); Text("Right").tag(2); Text("Middle").tag(3)
                        }
                    }
                }
                airMouse
                Section("Keyboard") {
                    Toggle("Follow Windows text focus",isOn:$r.prefs.follow)
                    Toggle("Send text while composing",isOn:$r.prefs.live)
                }
                Section("Game controller") {
                    Toggle("Virtual gamepad",isOn:$r.prefs.overlay)
                    Toggle("Forward connected gamepad",isOn:$r.prefs.hardware)
                    Toggle("Mix phone gyro with controller",isOn:$r.prefs.fusion)
                    Toggle("Enable motion",isOn:$r.prefs.gyro)
                    Picker("Profile",selection:$r.prefs.profile) {
                        ForEach(Game.profiles.indices,id:\.self) { i in Text(Game.profiles[i]).tag(i) }
                    }
                    if r.prefs.profile == 8 {
                        NavigationLink("Edit mappings") { MappingEditor(maps:$r.prefs.maps) }
                    }
                    slider("Motion gain",$r.prefs.strength,0.1...4)
                    slider("Dead zone",$r.prefs.dead,0...0.5,0.01)
                    slider("Full steering angle",$r.prefs.angle,10...120,5)
                }
                Section("Screen preview") {
                    Toggle("Show on touchpad",isOn:$r.prefs.preview)
                    Toggle("Two-finger zoom and pan",isOn:$r.prefs.zoom)
                    Picker("Encoding",selection:$r.prefs.codec) {
                        Text("JPEG").tag(0); Text("H.264").tag(1); Text("HEVC").tag(2)
                    }
                    slider("Margin",$r.prefs.margin,0...0.25,0.01)
                    slider("FPS limit",$r.prefs.fps,5...120,1)
                    slider("Maximum edge",$r.prefs.edge,512...2048,64)
                    slider("Video kb/s",$r.prefs.kbps,500...40000,500)
                }
                Section("Local ink") {
                    Picker("Brush",selection:$r.prefs.brush) {
                        Text("Pen").tag(0); Text("Marker").tag(1); Text("Dashed").tag(2); Text("Off").tag(3)
                    }
                    HStack {
                        ForEach(Pad.colors.indices,id:\.self) { i in
                            Circle().fill(Color(uiColor:Pad.colors[i])).overlay(Circle().stroke(.gray,lineWidth:r.prefs.color == i ? 4:1))
                                .frame(height:26).onTapGesture { r.prefs.color = i }
                        }
                    }
                    slider("Width",$r.prefs.width,1...24,1)
                    Toggle("Keep strokes",isOn:$r.prefs.keep)
                    slider("Delay (s)",$r.prefs.delay,0...10)
                    slider("Fade (s)",$r.prefs.fade,0.2...5)
                }
                Button("Disconnect",role:.destructive) { r.settings = false; r.close() }
            }.navigationTitle("Controls").toolbar { Button("Done") { r.settings = false } }
        }
    }
}

struct VirtualPad: View {
    let game: Game
    let size: CGFloat
    @State var left = CGSize.zero
    @State var right = CGSize.zero
    func button(_ label: String,_ bit: Int) -> some View {
        Text(label).font(.caption.bold()).frame(width:size,height:size)
            .background(.teal.opacity(0.55),in:Circle())
            .gesture(DragGesture(minimumDistance:0).onChanged { v in
                if bit >= 14 { game.base.axes[bit-10] = Float(max(0,min(1,1-v.translation.height/80))) }
                else { game.base.mask |= 1 << bit }
                game.update()
            }.onEnded { _ in
                if bit >= 14 { game.base.axes[bit-10] = 0 }
                else { game.base.mask &= ~(1 << bit) }
                game.update()
            })
    }
    func stick(_ i: Int,_ offset: Binding<CGSize>) -> some View {
        Circle().fill(.white.opacity(0.15)).frame(width:size*2.5,height:size*2.5)
            .overlay(Circle().fill(.mint).frame(width:size,height:size).offset(offset.wrappedValue))
            .gesture(DragGesture(minimumDistance:0).onChanged { v in
                let x = v.location.x-size*1.25, y = v.location.y-size*1.25
                let z = max(size,hypot(x,y))
                game.base.axes[i] = Float(x/z)
                game.base.axes[i+1] = Float(-y/z)
                offset.wrappedValue = CGSize(width:x/z*size,height:y/z*size)
                game.update()
            }.onEnded { _ in
                game.base.axes[i] = 0; game.base.axes[i+1] = 0
                offset.wrappedValue = .zero
                game.update()
            })
    }
    var body: some View {
        HStack {
            VStack(spacing:3) {
                HStack { button("LT",14); button("LB",10); button("LS",12); button("⊖",1) }
                stick(0,$left)
                VStack(spacing:0) {
                    button("↑",6)
                    HStack { button("←",8); button("↓",7); button("→",9) }
                }
            }
            Spacer()
            VStack(spacing:3) {
                HStack { button("⊕",0); button("RS",13); button("RB",11); button("RT",15) }
                button("Y",5)
                HStack { button("X",4); button("A",2); button("B",3) }
                stick(2,$right)
            }
        }
    }
}
