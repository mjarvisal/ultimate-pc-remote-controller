import SwiftUI
import CoreMotion

// Quick controls never take over the PC input surface, including during a game.
struct TVQuickControls: View {
    @ObservedObject var tv: TVClient
    let open: () -> Void
    let close: () -> Void

    var body: some View {
        HStack(spacing: 0) {
            button("tv", "Full TV remote", open)
            button("speaker.minus", "Lower TV volume") { tv.key(.volumeDown) }
            button(tv.muted == true ? "speaker.slash.fill" : "speaker.slash", "Mute TV") { tv.key(.mute) }
            button("speaker.plus", "Raise TV volume") { tv.key(.volumeUp) }
            button("rectangle.on.rectangle", "TV sources") { tv.key(.source) }
            button("xmark", "Close quick controls", close)
        }
        .background(Color(red:0.09,green:0.16,blue:0.19),in:Capsule())
        .shadow(radius:6)
    }

    private func button(_ icon:String, _ name:String, _ perform:@escaping () -> Void) -> some View {
        Button(action:perform) { Image(systemName:icon).frame(width:44,height:46) }
            .accessibilityLabel(name)
    }
}

struct TVRemoteView: View {
    @ObservedObject var tv: TVClient
    let pcOnline: Bool
    let back: () -> Void
    @State private var brand: TVBrand = .lg
    @State private var host = ""
    @State private var name = ""
    @State private var mac = ""
    @State private var pin = ""
    @State private var editDevices = false
    @State private var forgetting: TVDevice?
    @State private var confirmOff = false
    @State private var panel = "Favorites"
    @AppStorage("tv.haptics") private var haptics = true

    private var address:String { host.trimmingCharacters(in:.whitespacesAndNewlines) }
    private var setup: some View {
        VStack(alignment:.leading,spacing:14) {
            if !tv.saved.isEmpty {
                Text("Paired TVs").font(.headline)
                ForEach(tv.saved) { d in
                    HStack {
                        device(d)
                        if !d.mac.isEmpty {
                            Button { tv.wake(d) } label: { Image(systemName:"power").frame(width:32,height:36) }
                                .accessibilityLabel("Wake " + d.name)
                        }
                        Button(role:.destructive) { forgetting = d } label: {
                            Image(systemName:"trash").frame(width:32,height:36)
                        }.accessibilityLabel("Forget " + d.name)
                    }
                }
            }
            Button { tv.discover() } label: {
                Label(tv.scanning ? "Searching…" : "Find TVs on Wi-Fi",systemImage:"wifi")
                    .frame(maxWidth:.infinity,minHeight:32)
            }.buttonStyle(.bordered).disabled(tv.scanning || tv.busy)
            ForEach(tv.found.filter { item in !tv.saved.contains { $0.id == item.id } }) { d in device(d) }
            Text("Enter a TV address").font(.headline)
            Picker("TV brand",selection:$brand) {
                ForEach(TVBrand.allCases) { b in Text(b.rawValue).tag(b) }
            }.pickerStyle(.segmented)
            TextField("Local IPv4 address",text:$host).keyboardType(.decimalPad)
                .textInputAutocapitalization(.never).autocorrectionDisabled()
            TextField("TV name (optional)",text:$name)
            Button {
                let d = TVDevice(brand:brand,host:address,name:name.isEmpty ? brand.rawValue : String(name.prefix(64)))
                tv.connect(tv.saved.first(where:{ $0.id == d.id }) ?? d)
                editDevices = false
            } label: {
                Text("Connect to TV").frame(maxWidth:.infinity,minHeight:32)
            }.buttonStyle(.borderedProminent).disabled(!TVProtocol.local(address) || tv.busy)
            Text("Turn on your TV and approve Ultimate Remote on its screen. Use the same trusted local network. If discovery is unavailable, enter the TV’s address from its network settings.")
                .font(.footnote).foregroundStyle(.secondary)
        }.textFieldStyle(.roundedBorder).frame(maxWidth:480)
    }

    private func device(_ d:TVDevice) -> some View {
        Button {
            editDevices = false
            if !tv.online || tv.selected?.id != d.id { tv.connect(d) }
        } label: {
            HStack {
                Image(systemName:tv.online && tv.selected?.id == d.id ? "tv.fill":"tv")
                VStack(alignment:.leading) {
                    Text(d.name).lineLimit(1)
                    Text(d.host).monospacedDigit().foregroundStyle(.secondary).font(.caption)
                }
                Spacer()
                Image(systemName:"chevron.right").font(.caption)
            }.frame(minHeight:46).contentShape(Rectangle())
        }.disabled(tv.busy)
    }

    private var connected: some View {
        VStack(spacing:12) {
            HStack {
                Button { editDevices.toggle() } label: {
                    Label(editDevices ? "Return to controls" : (tv.selected?.name ?? "Paired TVs"),systemImage:"tv")
                        .lineLimit(1)
                    Image(systemName:editDevices ? "chevron.up":"chevron.down").font(.caption)
                }
                Spacer()
                Button("Disconnect") { tv.disconnect(); editDevices = false }.font(.subheadline)
            }.frame(minHeight:40)
            if editDevices { setup }
            else {
                if let d = tv.selected {
                    TVConsole(tv:tv,device:d,panel:$panel,haptics:haptics).id(d.id)
                }
                Divider()
                DisclosureGroup("TV options") {
                    VStack(alignment:.leading,spacing:12) {
                        Toggle("Haptic feedback",isOn:$haptics)
                        Text("Wake from standby").font(.headline)
                        Text("Use the MAC address of the TV’s active network connection. Broadcast wake requires multicast permission when signing on iOS.")
                            .font(.footnote).foregroundStyle(.secondary)
                        HStack {
                            TextField("00:11:22:33:44:55",text:$mac).textFieldStyle(.roundedBorder)
                                .autocorrectionDisabled().textInputAutocapitalization(.never)
                            Button("Save") { tv.saveMAC(mac) }.disabled(TVProtocol.macBytes(mac) == nil)
                        }
                    }.padding(.top,10)
                }
            }
        }
        .onAppear { mac = tv.selected?.mac ?? "" }
        .onChange(of:tv.selected?.mac) { _,v in mac = v ?? "" }
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing:12) {
                    HStack {
                        Circle().fill(tv.online ? Color.mint : Color.secondary).frame(width:7,height:7)
                        Text(tv.status).font(.footnote).foregroundStyle(.secondary)
                        Spacer()
                        if tv.busy { Button("Cancel") { tv.disconnect() } }
                    }
                    if tv.pinRequested {
                        HStack {
                            SecureField("PIN on the TV",text:$pin).keyboardType(.numberPad).textFieldStyle(.roundedBorder)
                            Button("Pair") { tv.submitPIN(pin); pin = "" }.disabled(pin.isEmpty)
                        }
                    }
                    if tv.online { connected }
                    else if !tv.busy { setup }
                }.frame(maxWidth:820).padding().frame(maxWidth:.infinity)
            }
            .scrollDismissesKeyboard(.interactively)
            .navigationTitle("TV Remote").navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement:.topBarLeading) {
                    Button(action:back) { Label(pcOnline ? "PC online" : "PC",systemImage:"chevron.left").labelStyle(.titleAndIcon) }
                }
                ToolbarItem(placement:.topBarTrailing) {
                    if tv.online {
                        Button { confirmOff = true } label: { Image(systemName:"power").foregroundStyle(.red) }
                            .accessibilityLabel("Turn off TV")
                    }
                }
            }
            .confirmationDialog("Turn off this TV?",isPresented:$confirmOff,titleVisibility:.visible) {
                Button("Turn off TV",role:.destructive) { tv.key(.powerOff) }
            }
            .confirmationDialog("Forget this TV and its saved credentials?",isPresented:Binding(
                get:{forgetting != nil},set:{if !$0 { forgetting = nil }}),titleVisibility:.visible) {
                Button("Forget TV",role:.destructive) {
                    if let d = forgetting { TVFavorite.removeAll(d.id); tv.forget(d) }
                }
            }
        }
        .onAppear { if !tv.online && !tv.busy { tv.resumeLast() } }
        .onChange(of:tv.busy) { _,busy in if !busy { pin = "" } }
    }
}

private struct TVConsole: View {
    @ObservedObject var tv: TVClient
    let device: TVDevice
    @Binding var panel: String
    let haptics: Bool
    @State private var pad = 0

    private func send(_ key: TVKey) {
        if haptics { UIImpactFeedbackGenerator(style:.light).impactOccurred() }
        tv.key(key)
    }
    private func icon(_ key:TVKey,_ symbol:String,_ label:String,repeatable:Bool = false) -> some View {
        Button { send(key) } label: {
            Image(systemName:symbol).font(.title3).frame(maxWidth:.infinity,minHeight:46).contentShape(Rectangle())
        }.accessibilityLabel(label).buttonRepeatBehavior(repeatable ? .enabled : .disabled)
    }
    private func rocker(_ label:String,_ plus:TVKey,_ minus:TVKey,volume:Bool) -> some View {
        VStack(spacing:0) {
            icon(plus,volume ? "plus":"chevron.up",volume ? "Volume up":"Channel up",repeatable:true)
            Text(label).font(.caption.bold()).lineLimit(1).minimumScaleFactor(0.7)
            icon(minus,volume ? "minus":"chevron.down",volume ? "Volume down":"Channel down",repeatable:true)
        }.frame(width:46,height:142).padding(.vertical,4).background(Color.white.opacity(0.09),in:Capsule())
    }
    private var arrows: some View {
        VStack(spacing:0) {
            icon(.up,"chevron.up","Up",repeatable:true).frame(width:66)
            HStack(spacing:0) {
                icon(.left,"chevron.left","Left",repeatable:true)
                Button("OK") { send(.ok) }.font(.headline).frame(width:56,height:56)
                    .foregroundStyle(.black).background(.mint,in:Circle())
                icon(.right,"chevron.right","Right",repeatable:true)
            }
            icon(.down,"chevron.down","Down",repeatable:true).frame(width:66)
        }.frame(maxWidth:180,minHeight:166).background(Color.white.opacity(0.09),in:Circle())
    }
    private var remote: some View {
        VStack(spacing:12) {
            if !tv.source.isEmpty || !tv.channel.isEmpty {
                Text([tv.source,tv.channel].filter { !$0.isEmpty }.joined(separator:" · "))
                    .foregroundStyle(.secondary).font(.subheadline).lineLimit(1)
            }
            HStack(spacing:9) {
                rocker(tv.muted == true ? "Mute" : (tv.volume.map { String($0) } ?? "VOL"),.volumeUp,.volumeDown,volume:true)
                if pad == 0 { arrows }
                else { TVPad(tv:tv,pointer:pad == 2,haptics:haptics).id(pad) }
                rocker("CH",.channelUp,.channelDown,volume:false)
            }.foregroundStyle(.white)
            Picker("Navigation",selection:$pad) {
                Text("D-pad").tag(0)
                Text("Swipes").tag(1)
                if tv.pointerReady { Text("Pointer").tag(2) }
            }.pickerStyle(.segmented)
            .onChange(of:tv.pointerReady) { _,ready in if !ready { pad = 0 } }
            HStack(spacing:6) {
                icon(.back,"arrow.uturn.backward","Back")
                icon(.home,"house","Home")
                icon(.source,"rectangle.on.rectangle","Source")
                icon(.settings,"gearshape","TV settings")
                icon(.mute,tv.muted == true ? "speaker.slash.fill":"speaker.slash","Mute")
            }.background(Color.white.opacity(0.09),in:RoundedRectangle(cornerRadius:16))
            HStack(spacing:6) {
                icon(.rewind,"backward.fill","Rewind")
                icon(.play,"play.fill","Play")
                icon(.pause,"pause.fill","Pause")
                icon(.stop,"stop.fill","Stop")
                icon(.fastForward,"forward.fill","Fast forward")
            }
            HStack {
                Button("Guide") { send(.guide) }
                Spacer()
                Button("Info") { send(.info) }
                Spacer()
                Button("Exit") { send(.exit) }
            }.buttonStyle(.bordered)
        }.frame(maxWidth:370)
    }
    var body: some View {
        ViewThatFits(in:.horizontal) {
            HStack(alignment:.top,spacing:24) {
                remote.frame(minWidth:300)
                TVPanels(tv:tv,device:device,panel:$panel).frame(minWidth:300)
            }
            VStack(spacing:12) {
                remote
                TVPanels(tv:tv,device:device,panel:$panel)
            }
        }
    }
}
