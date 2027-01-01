import SwiftUI

@main struct RemoteApp: App {
    @StateObject var r = Remote()
    @StateObject var tv = TVClient()
    @State private var resumeTV = false
    @Environment(\.scenePhase) var phase
    @State var started = false
    var body: some Scene {
        WindowGroup {
            Group {
                if r.tvMode {
                    TVRemoteView(tv:tv, pcOnline:r.online) { r.showTV(false) }
                } else if r.online { Console(r:r,tv:tv) }
                else { Connect(r:r) }
            }.preferredColorScheme(.dark).tint(.mint)
            .overlay { if phase != .active { Color.black.ignoresSafeArea() } }
            .onAppear {
                if !started, let pc = r.servers.first { r.connect(pc.host,pc.port,attempts:3,savedOnly:true) }
                started = true
            }
            .onChange(of:phase) { _,p in
                if p == .inactive && r.online { r.reset(); r.game.stop() }
                if p == .active {
                    if r.online && !r.tvMode { r.game.start() }
                    if resumeTV { resumeTV = false; tv.resumeLast() }
                }
                if p == .background {
                    resumeTV = tv.online
                    tv.disconnect()
                    r.close()
                }
            }
        }
    }
}
struct Console: View {
    @ObservedObject var r: Remote
    @ObservedObject var tv: TVClient
    @State private var quickTV = false
    @State var clear = 0
    @State var began: Date?
    @State var arm: DispatchWorkItem?
    @State var moving = false
    @State var origin = CGPoint.zero
    func pointer(_ size: CGSize) -> some View {
        let p = r.prefs
        let x = (p.left ? 1-p.pointerX:p.pointerX)*size.width
        let y = p.pointerY*size.height
        return Image(systemName:"cursorarrow.motionlines").font(.title2).frame(width:58,height:58)
            .background(.teal,in:Circle()).shadow(radius:6).position(x:x,y:y)
            .gesture(DragGesture(minimumDistance:0,coordinateSpace:.named("surface")).onChanged { v in
                if began == nil {
                    began = Date()
                    origin = CGPoint(x:x,y:y)
                    let task = DispatchWorkItem { r.game.air = true; UIImpactFeedbackGenerator(style:.medium).impactOccurred() }
                    arm = task
                    DispatchQueue.main.asyncAfter(deadline:.now()+0.5,execute:task)
                }
                if let began, Date().timeIntervalSince(began) > 1, hypot(v.translation.width,v.translation.height) > 10 {
                    moving = true
                    r.game.air = false
                    let a = min(0.92,max(0.08,(origin.x+v.translation.width)/max(1,size.width)))
                    r.prefs.pointerX = p.left ? 1-a:a
                    r.prefs.pointerY = min(0.9,max(0.1,(origin.y+v.translation.height)/max(1,size.height)))
                }
            }.onEnded { _ in
                arm?.cancel()
                if !moving && !r.game.air { r.click(1) }
                r.game.air = false
                began = nil
                moving = false
            })
    }
    var toolbar: some View {
        HStack {
            Menu {
                ForEach(Mode.allCases,id:\.self) { m in Button(m.rawValue) { r.mode = m } }
                Button("TV Remote") { r.showTV(true) }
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
            Button {
                if tv.online { quickTV.toggle() } else { r.showTV(true) }
            } label: { Image(systemName:tv.online ? "tv.fill":"tv") }
                .accessibilityLabel(tv.online ? "Quick TV controls":"TV Remote")
            Button("PC") { r.autoKeyboard = false; r.keyboard = r.keyboard == 2 ? 0:2 }
            Button { r.autoKeyboard = false; r.keyboard = r.keyboard == 1 ? 0:1 } label: { Image(systemName:"keyboard") }
            Button { r.settings = true } label: { Image(systemName:"slider.horizontal.3") }
        }.buttonStyle(.bordered).font(.subheadline).padding(.horizontal,6)
    }
    var body: some View {
        VStack(spacing:4) {
            ScrollView(.horizontal, showsIndicators:false) {
                toolbar
            }.fixedSize(horizontal:false, vertical:true)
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
        .overlay(alignment:.top) {
            if quickTV && tv.online {
                TVQuickControls(tv:tv, open:{ r.showTV(true) }, close:{ quickTV = false })
                    .padding(.top,40)
            }
        }
        .onChange(of:tv.online) { _,online in if !online { quickTV = false } }
        .sheet(isPresented:$r.settings) { Settings(r:r) }
        .onChange(of:r.mode) { _,_ in r.ink.removeAll(); r.reset(); r.requested = CGRect(x:0,y:0,width:1,height:1) }
        .onChange(of:r.keyboard) { _,_ in arm?.cancel(); began = nil; r.reset() }
        .onChange(of:r.settings) { _,_ in arm?.cancel(); began = nil; r.reset() }
        .onDisappear { arm?.cancel() }
    }
}
