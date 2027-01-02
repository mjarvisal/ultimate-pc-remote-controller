import SwiftUI

@main struct RemoteApp: App {
    @StateObject var r = Remote()
    @Environment(\.scenePhase) var phase
    @State var started = false
    var body: some Scene {
        WindowGroup {
            Group {
                if r.online { Console(r:r) } else { Connect(r:r) }
            }.preferredColorScheme(.dark).tint(.mint)
            .overlay { if phase != .active { Color.black.ignoresSafeArea() } }
            .onAppear {
                if !started, let pc = r.servers.first { r.connect(pc.host,pc.port,attempts:3,savedOnly:true) }
                started = true
            }
            .onChange(of:phase) { _,p in
                if p == .inactive && r.online { r.reset(); r.game.stop() }
                if p == .active && r.online { r.game.start() }
                if p == .background { r.close() }
            }
        }
    }
}
struct Console: View {
    @ObservedObject var r: Remote
    @State var clear = 0
    @GestureState private var pressing = false
    @State private var press: AirPress?
    @State private var arm: DispatchWorkItem?
    init(r: Remote) { self.r = r }

    private func cancelAir() {
        arm?.cancel()
        arm = nil
        press = nil
        r.game.air = false
    }

    private func startAir(_ origin: CGPoint) {
        let active = AirPress(start: .now(), timing: r.prefs.airTiming, origin: origin)
        press = active
        r.game.pauseUntil = active.deadline
        let token = r.resetID
        let task = DispatchWorkItem {
            guard press?.start == active.start, r.resetID == token, r.online,
                  !r.settings, r.keyboard == 0, r.mode == .pad else { return }
            r.game.air = true
            UIImpactFeedbackGenerator(style: .medium).impactOccurred()
        }
        arm = task
        DispatchQueue.main.asyncAfter(deadline: active.deadline, execute: task)
    }

    private func pointerGesture(_ origin: CGPoint, _ size: CGSize) -> some Gesture {
        DragGesture(minimumDistance: 0, coordinateSpace: .named("surface"))
            .updating($pressing) { _, down, _ in down = true }
            .onChanged { v in
                if press == nil { startAir(origin) }
                guard var current = press else { return }
                let destination = current.drag(at: .now(), translation: v.translation, location: v.location)
                press = current
                guard let destination else { return }
                let x = min(0.92, max(0.08, destination.x / max(1, size.width)))
                r.prefs.pointerX = r.prefs.left ? 1 - x : x
                r.prefs.pointerY = min(0.9, max(0.1, destination.y / max(1, size.height)))
            }
            .onEnded { v in
                let click = press?.canClick(at: .now(), location: v.location) == true
                cancelAir()
                if click && r.online { r.click(1) }
            }
    }

    func pointer(_ size: CGSize) -> some View {
        let p = r.prefs
        let x = (p.left ? 1-p.pointerX:p.pointerX)*size.width
        let y = p.pointerY*size.height
        return Image(systemName:"cursorarrow.motionlines").font(.title2).frame(width:58,height:58)
            .background(.teal,in:Circle()).shadow(radius:6)
            .contentShape(Circle())
            .gesture(pointerGesture(CGPoint(x:x,y:y),size))
            .position(x:x,y:y)
            .accessibilityLabel("Air mouse")
    }
    var toolbar: some View {
        HStack {
            Menu {
                ForEach(Mode.allCases,id:\.self) { m in Button(m.rawValue) { r.mode = m } }
                Button("Disconnect",role:.destructive) { r.close() }
            } label: { Label(r.mode.rawValue,systemImage:"square.stack") }
            Spacer()
            if r.mode == .draw {
                Button("Clear") { clear += 1 }
                Button("1×") { r.requested = CGRect(x:0,y:0,width:1,height:1) }
            }
            if r.prefs.gyro && r.mode == .pad {
                if r.prefs.profile == 5 {
                    Text("HOLD").gesture(DragGesture(minimumDistance:0).onChanged { _ in r.game.held = true }.onEnded { _ in r.game.held = false })
                } else { Button("ZERO") { r.game.neutral = nil } }
            }
            Button("PC") { r.autoKeyboard = false; r.keyboard = r.keyboard == 2 ? 0:2 }
            Button { r.autoKeyboard = false; r.keyboard = r.keyboard == 1 ? 0:1 } label: { Image(systemName:"keyboard") }
            Button { r.settings = true } label: { Image(systemName:"slider.horizontal.3") }
        }.buttonStyle(.bordered).font(.subheadline).padding(.horizontal,6)
    }
    var body: some View {
        VStack(spacing:4) {
            toolbar
            if r.keyboard == 2 { PCKeys(r:r) }
            else {
                GeometryReader { geo in
                    ZStack {
                        RoundedRectangle(cornerRadius:20).fill(Color(red:0.065,green:0.1,blue:0.13))
                        if r.image == nil {
                            VStack {
                                Image(systemName:r.mode == .pad ? "hand.draw":"display").font(.largeTitle)
                                Text(r.wantsPreview ? "Waiting for PC preview" : r.notice)
                            }.foregroundStyle(.secondary)
                        }
                        Surface(remote:r,clear:clear).id(r.resetID)
                        if r.mode == .pad && r.keyboard == 0 {
                            if r.prefs.overlay {
                                VirtualPad(game:r.game,size:min(54,max(20,min(geo.size.height/6,geo.size.width/10)))).id(r.resetID)
                            } else { pointer(geo.size) }
                        }
                    }.coordinateSpace(name:"surface")
                }
                if r.wantsPreview { Text(r.stats).font(.caption2).foregroundStyle(.secondary) }
                if r.keyboard == 1 { Typing(r:r).padding(6) }
            }
        }
        .sheet(isPresented:$r.settings) { Settings(r:r) }
        .onChange(of:r.mode) { _,_ in r.ink.removeAll(); r.reset(); r.requested = CGRect(x:0,y:0,width:1,height:1) }
        .onChange(of:pressing) { _,down in if !down { cancelAir() } }
        .onChange(of:r.resetID) { _,_ in cancelAir() }
        .onChange(of:r.keyboard) { _,_ in cancelAir(); r.reset() }
        .onChange(of:r.settings) { _,_ in cancelAir(); r.reset() }
        .onDisappear { cancelAir() }
    }
}
