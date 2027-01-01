import Foundation
import Combine

@MainActor final class TVClient: ObservableObject {
    @Published private(set) var saved: [TVDevice] = []
    @Published private(set) var found: [TVDevice] = []
    @Published private(set) var selected: TVDevice?
    @Published private(set) var online = false
    @Published private(set) var busy = false
    @Published private(set) var scanning = false
    @Published private(set) var status = "Select a TV or add its local IP address."
    @Published private(set) var volume: Int?
    @Published private(set) var muted: Bool?
    @Published private(set) var channel = ""
    @Published private(set) var source = ""
    @Published private(set) var apps: [TVItem] = []
    @Published private(set) var inputs: [TVItem] = []
    @Published private(set) var pointerReady = false
    @Published private(set) var textReady = false
    @Published private(set) var pinRequested = false
    private var control: TVSocket?
    private var pointer: TVSocket?
    private var timeout: DispatchWorkItem?
    private var retry: DispatchWorkItem?
    private var retryCount = 0
    private var session = UUID()
    private var scanID = UUID()
    private var standby = false
    private var wakeUntil: TimeInterval = 0
    private var currentApp = ""
    private var currentChannel = ""
    private var sequence = 0
    private var nativeApps = Set<String>()
    private var firstText = true
    private let storage = "remote.tv.devices.v1"

    init() {
        if let data = UserDefaults.standard.data(forKey:storage),
           let list = try? JSONDecoder().decode([TVDevice].self,from:data) {
            saved = list
            selected = list.first
        }
    }

    private func persist() {
        if let bytes = try? JSONEncoder().encode(saved) {
            UserDefaults.standard.set(bytes,forKey:storage)
        }
    }
    func forget(_ device: TVDevice) {
        guard TVPairing.delete(device.id) else { status = "Could not remove the TV from Keychain."; return }
        saved.removeAll { $0.id == device.id }
        if selected?.id == device.id {
            disconnect()
            selected = saved.first
        }
        persist()
    }
    func saveMAC(_ mac: String) {
        guard var tv = selected else { return }
        let value = mac.trimmingCharacters(in:.whitespacesAndNewlines)
        guard value.isEmpty || TVProtocol.macBytes(value) != nil else {
            status = "Use the MAC of the TV’s active interface, e.g. 10:11:12:13:14:15."
            return
        }
        tv.mac = value
        selected = tv
        if let idx = saved.firstIndex(where:{ $0.id == tv.id }) {
            saved[idx] = tv
            persist()
        }
        status = value.isEmpty ? "Wake address cleared." : "Wake address saved."
    }

    func discover() {
        guard !scanning else { return }
        scanning = true
        found = []
        let id = UUID()
        scanID = id
        status = "Searching the local network…"
        Task { [weak self] in
            let devices = await Task.detached(priority:.utility) { TVDiscovery.search() }.value
            guard let self, self.scanID == id else { return }
            self.scanning = false
            self.found = devices
            self.status = devices.isEmpty ? "No TVs found. Enter the TV’s IP if multicast is unavailable." : "Select a TV to connect."
        }
    }

    func wake(_ device: TVDevice) {
        guard let packet = TVProtocol.magic(device.mac) else {
            status = "Set the TV’s network MAC address to enable wake."
            return
        }
        disconnect()
        selected = device
        busy = true
        let id = session
        Task { [weak self] in
            let sent = await Task.detached(priority:.userInitiated) { TVDiscovery.wake(packet,host:device.host) }.value
            guard let self, self.session == id else { return }
            guard sent != .failed else {
                self.busy = false
                self.status = "Wake unavailable. Turn on the TV manually and reconnect."
                return
            }
            self.wakeUntil = ProcessInfo.processInfo.systemUptime + 40
            self.status = sent == .broadcast ? "Wake sent. Waiting for the TV…" : "Trying direct wake without broadcast…"
            self.scheduleRetry(device,delay:5)
        }
    }

    func resumeLast() {
        guard !online, !busy, let device = saved.first else { return }
        connect(device)
    }

    func connect(_ device: TVDevice) {
        wakeUntil = 0
        retryCount = 0
        start(device)
    }

    private func start(_ device: TVDevice) {
        var tv = device
        tv.host = tv.host.trimmingCharacters(in:.whitespacesAndNewlines)
        guard TVProtocol.local(tv.host) else { status = "Enter the TV’s private IPv4 address."; return }
        if let paired = saved.first(where:{ $0.id == tv.id }) {
            if tv.mac.isEmpty { tv.mac = paired.mac }
            if tv.name == tv.brand.rawValue || tv.name.isEmpty { tv.name = paired.name }
        }
        if tv.name.isEmpty { tv.name = tv.brand.rawValue }
        let pairing = TVPairing.load(tv.id)
        guard pairing != nil || !saved.contains(where:{ $0.id == tv.id }) else {
            status = "TV key unavailable. Unlock the phone or forget the device and pair again."
            busy = false
            return
        }
        let token = pairing?.token ?? ""
        guard let url = TVProtocol.endpoint(tv,token:token) else { return }
        reset()
        selected = tv
        busy = true
        standby = false
        status = "Connecting to " + tv.name + "…"
        let transport = TVSocket(url,expected:pairing?.pin)
        control = transport
        transport.ready = { [weak self] in
            guard let self else { return }
            self.deadline(60)
            self.status = "Approve the connection on the TV if prompted."
            if tv.brand == .lg { self.control?.send(TVProtocol.register(token)) }
        }
        transport.received = { [weak self] json in
            guard let self else { return }
            if tv.brand == .lg { self.lg(json,oldToken:token) }
            else { self.samsung(json,oldToken:token) }
        }
        transport.failure = { [weak self] mismatch in
            guard let self else { return }
            if mismatch { self.end("TV certificate changed. Verify the TV, forget it and pair again.") }
            else { self.dropped() }
        }
        deadline(10)
        transport.start()
    }

    private func deadline(_ seconds: Int) {
        timeout?.cancel()
        let id = session
        let item = DispatchWorkItem { [weak self] in
            guard let self, self.session == id, !self.online else { return }
            if seconds == 10 { self.dropped() } else { self.end("TV authorization timed out.") }
        }
        timeout = item
        DispatchQueue.main.asyncAfter(deadline:.now()+Double(seconds),execute:item)
    }

    private func scheduleRetry(_ tv: TVDevice, delay: Double) {
        busy = true
        let id = session
        let item = DispatchWorkItem { [weak self] in
            guard let self, self.session == id else { return }
            self.start(tv)
        }
        retry = item
        DispatchQueue.main.asyncAfter(deadline:.now()+delay,execute:item)
    }
    private func dropped() {
        if standby { end("TV in standby."); return }
        if busy, !pinRequested, let tv = selected, ProcessInfo.processInfo.systemUptime < wakeUntil {
            reset()
            status = "Waiting for the TV to wake…"
            scheduleRetry(tv,delay:3)
            return
        }
        guard let tv = selected, saved.contains(where:{ $0.id == tv.id }), retryCount < 2 else {
            end("TV unreachable. Check power, Wi-Fi and local network access.")
            return
        }
        retryCount += 1
        reset()
        status = "Reconnecting to " + tv.name + "…"
        scheduleRetry(tv,delay:Double(retryCount*2))
    }

    private func reset() {
        session = UUID()
        scanID = UUID()
        scanning = false
        timeout?.cancel()
        retry?.cancel()
        control?.close()
        pointer?.close()
        control = nil
        pointer = nil
        online = false
        busy = false
        pointerReady = false
        textReady = false
        pinRequested = false
        firstText = true
        volume = nil
        muted = nil
        apps.removeAll()
        inputs.removeAll()
        nativeApps.removeAll()
        channel = ""
        source = ""
        currentApp = ""
        currentChannel = ""
    }
    private func end(_ message: String) {
        wakeUntil = 0
        reset()
        status = message
    }
    func disconnect() {
        retryCount = 0
        end("TV disconnected.")
    }
    private func accept(_ token: String) -> Bool {
        guard !online, let tv = selected, let sessionPin = control?.pin, sessionPin.count == 32 else { return false }
        let pair = TVPairing(pin:sessionPin,token:token)
        guard token.utf8.count <= 4096, pair.save(tv.id) else { end("Could not save TV pairing."); return false }
        timeout?.cancel()
        saved.removeAll { $0.id == tv.id }
        saved.insert(tv,at:0)
        persist()
        retryCount = 0
        wakeUntil = 0
        busy = false
        online = true
        pinRequested = false
        status = "Connected to " + tv.name
        return true
    }

    // LG webOS: SSAP requests and subscriptions on the main socket, remote
    // buttons and relative mouse movements on the separately granted socket.
    func submitPIN(_ pin: String) {
        guard pinRequested, (4...10).contains(pin.count), pin.utf8.allSatisfy({ (48...57).contains($0) }) else {
            status = "Enter the PIN shown on the TV."
            return
        }
        pinRequested = false
        control?.send(TVProtocol.ssap("pin","pairing/setPin",["pin":pin]))
    }
    private func lg(_ message: TVJSON, oldToken: String) {
        let type = message["type"] as? String
        let payload = message["payload"] as? TVJSON ?? [:]
        let id = message["id"] as? String ?? ""
        if type == "error" || payload["returnValue"] as? Bool == false {
            if !online { end("TV refused pairing. Check LG Connect Apps or forget and pair again.") }
            else if id == "pointer" { status = "TV did not grant pointer or navigation access." }
            else if id.hasPrefix("key") { status = "This TV or app declined that command." }
            return
        }
        if type == "registered" {
            let clientKey = payload["client-key"] as? String ?? oldToken
            guard !clientKey.isEmpty else { end("TV did not issue a pairing key."); return }
            guard accept(clientKey) else { return }
            let requests = ["pointer":"com.webos.service.networkinput/getPointerInputSocket",
                            "inputs":"tv/getExternalInputList","apps":"com.webos.applicationManager/listLaunchPoints",
                            "network":"com.webos.service.connectionmanager/getinfo"]
            for (name,path) in requests { control?.send(TVProtocol.ssap(name,path)) }
            let states = ["volume":"audio/getVolume","audio":"audio/getStatus","channel":"tv/getCurrentChannel",
                          "ime":"com.webos.service.ime/registerRemoteKeyboard",
                          "source":"com.webos.applicationManager/getForegroundAppInfo"]
            for (name,path) in states { control?.send(TVProtocol.ssap(name,path,subscribe:true)) }
            return
        }
        if !online {
            if payload["pairingType"] as? String == "PIN" {
                pinRequested = true
                status = "Enter the PIN shown on the TV."
            }
            return
        }
        switch id {
        case "pointer":
            guard let path = payload["socketPath"] as? String, let host = selected?.host,
                  let url = TVProtocol.pointerURL(path,host:host), let pin = control?.pin else {
                status = "TV provided no secure pointer connection."
                return
            }
            pointer?.close()
            let secondary = TVSocket(url,expected:pin)
            pointer = secondary
            secondary.ready = { [weak self] in self?.pointerReady = true }
            secondary.failure = { [weak self] _ in
                self?.pointerReady = false
                self?.status = "Pointer unavailable. Reconnect for navigation."
            }
            secondary.start()
            DispatchQueue.main.asyncAfter(deadline:.now()+10) { [weak self,weak secondary] in
                guard let self, let secondary, self.pointer === secondary, !self.pointerReady else { return }
                secondary.close()
                self.pointer = nil
                self.status = "Pointer timed out. Reconnect for navigation."
            }
        case "apps":
            apps = items(payload["launchPoints"],id:"id",name:"title")
            updateSource()
        case "inputs":
            inputs = [TVItem(id:"TV",name:"Live TV")] + items(payload["devices"],id:"id",name:"label").filter { $0.id != "TV" }
        case "volume","audio":
            let state = TVProtocol.audio(payload)
            if let value = state.volume { volume = value }
            if let value = state.muted { muted = value }
        case "channel":
            currentChannel = payload["channelName"] as? String ?? payload["channelNumber"] as? String ?? ""
            updateSource()
        case "source":
            currentApp = payload["appId"] as? String ?? ""
            updateSource()
        case "ime":
            textReady = (payload["currentWidget"] as? TVJSON)?["focus"] as? Bool == true
        case "network":
            if let tv = selected, tv.mac.isEmpty, let mac = TVProtocol.activeMAC(payload,host:tv.host) {
                saveMAC(mac)
                status = "Connected to " + tv.name
            }
        default: break
        }
    }
    private func updateSource() {
        source = apps.first(where:{ $0.id == currentApp })?.name ?? currentApp
        channel = currentApp.isEmpty || currentApp == "com.webos.app.livetv" ? currentChannel : ""
    }
    private func items(_ value: Any?, id: String, name: String) -> [TVItem] {
        var seen = Set<String>()
        var list = [TVItem]()
        for row in (value as? [TVJSON] ?? []).prefix(512) {
            guard row["visible"] as? Bool != false, let item = row[id] as? String,
                  !item.isEmpty, item.utf8.count <= 256, seen.insert(item).inserted else { continue }
            let title = row[name] as? String ?? item
            list.append(TVItem(id:item,name:String(title.prefix(96))))
        }
        return list.sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
    }

    private func samsung(_ message: TVJSON, oldToken: String) {
        let event = message["event"] as? String
        let data = message["data"] as? TVJSON ?? [:]
        switch event {
        case "ms.channel.connect":
            let token = data["token"] as? String ?? (data["token"] as? NSNumber)?.stringValue ?? oldToken
            guard accept(token) else { return }
            inputs = [TVItem(id:"KEY_TV",name:"Live TV"),TVItem(id:"KEY_HDMI",name:"HDMI")]
            inputs += (1...4).map { TVItem(id:"KEY_HDMI" + String($0),name:"HDMI " + String($0)) }
            control?.send(TVProtocol.emit("ed.installedApp.get"))
        case "ms.channel.unauthorized","ms.channel.timeOut","ms.channel.timeout":
            end("Samsung TV refused access. Check Device Connection Manager and pair again.")
        case "ms.error":
            if !online { end("TV pairing failed.") }
            else { status = "This Samsung TV did not accept a request." }
        case "ed.installedApp.get" where online:
            let list = data["data"] as? [TVJSON] ?? []
            apps = items(list,id:"appId",name:"name")
            for row in list.prefix(512) {
                if let id = row["appId"] as? String, let kind = row["app_type"] as? Int, kind != 2 {
                    nativeApps.insert(id)
                }
            }
        case "ms.remote.touchEnable": pointerReady = true
        case "ms.remote.touchDisable": pointerReady = false
        case "ms.remote.imeStart","ms.remote.imeEnd":
            textReady = event == "ms.remote.imeStart"
            firstText = true
        default: break
        }
    }

    private func request(_ path: String, _ payload: TVJSON = [:]) {
        sequence &+= 1
        control?.send(TVProtocol.ssap("key" + String(sequence),path,payload))
    }
    private func sendButton(_ value: String) {
        guard pointerReady else { status = "LG navigation is waiting for the pointer connection."; return }
        pointer?.write(Data("type:button\nname:\(value)\n\n".utf8))
    }
    func key(_ key: TVKey) {
        guard online, let tv = selected else { return }
        standby = key == .powerOff
        if tv.brand == .samsung {
            control?.send(TVProtocol.samsung(key.samsung))
            return
        }
        switch key {
        case .volumeUp: request("audio/volumeUp")
        case .volumeDown: request("audio/volumeDown")
        case .mute:
            if let muted { request("audio/setMute",["mute":!muted]) }
            else { sendButton("MUTE") }
        case .channelUp: request("tv/channelUp")
        case .channelDown: request("tv/channelDown")
        case .powerOff: request("system/turnOff")
        case .play, .pause, .stop, .rewind, .fastForward: request("media.controls/" + key.rawValue)
        case .delete: request("com.webos.service.ime/deleteCharacters",["count":1])
        case .enter: request("com.webos.service.ime/sendEnterKey")
        default: sendButton(key.lgButton)
        }
    }

    private func motion(_ x: Double) -> Int {
        x.isFinite ? Int(max(-4096,min(4096,x.rounded()))) : 0
    }
    func move(_ dx: Double, _ dy: Double) {
        guard online, pointerReady else { return }
        // Drop stale motion while keeping room for intentional clicks and key presses.
        guard (selected?.brand == .lg ? pointer : control)?.canMove == true else { return }
        let x = motion(dx), y = motion(dy)
        guard x != 0 || y != 0 else { return }
        if selected?.brand == .lg {
            pointer?.write(Data("type:move\ndx:\(x)\ndy:\(y)\ndown:0\n\n".utf8))
        } else {
            let position: TVJSON = ["x":x,"y":y,"Time":"0"]
            let params: TVJSON = ["Cmd":"Move","TypeOfRemote":"ProcessMouseDevice","Position":position]
            control?.send(["method":"ms.remote.control","params":params])
        }
    }
    func scroll(_ dy: Double) {
        guard online, pointerReady, dy != 0 else { return }
        if selected?.brand == .lg {
            pointer?.write(Data("type:scroll\ndx:0\ndy:\(motion(dy))\n\n".utf8))
        } else { key(dy > 0 ? .down : .up) }
    }
    func click() {
        guard online else { return }
        if selected?.brand == .lg, pointerReady {
            pointer?.write(Data("type:click\n\n".utf8))
        } else { key(.ok) }
    }

    func number(_ digits: String) {
        guard online, (1...8).contains(digits.count), digits.utf8.allSatisfy({ (48...57).contains($0) }) else { return }
        let id = session
        for (index,digit) in digits.enumerated() {
            DispatchQueue.main.asyncAfter(deadline:.now()+Double(index)*0.16) { [weak self] in
                guard let self, self.online, self.session == id else { return }
                if self.selected?.brand == .lg { self.sendButton(String(digit)) }
                else { self.control?.send(TVProtocol.samsung("KEY_" + String(digit))) }
            }
        }
    }
    func text(_ value: String) {
        guard online, !value.isEmpty else { return }
        guard value.utf8.count <= 4096 else { status = "Send a shorter text selection."; return }
        if selected?.brand == .lg {
            request("com.webos.service.ime/insertText",["text":value,"replace":false])
        } else {
            if firstText {
                control?.send(TVProtocol.emit("custom.remote.textReceived",to:"broadcast"))
                firstText = false
            }
            control?.send(TVProtocol.keyboard(value))
        }
    }
    func launch(_ id: String) {
        guard online, !id.isEmpty, id.utf8.count <= 256 else { return }
        if selected?.brand == .lg { request("system.launcher/launch",["id":id]) }
        else {
            let kind = nativeApps.contains(id) ? "NATIVE_LAUNCH" : "DEEP_LINK"
            control?.send(TVProtocol.emit("ed.apps.launch",["appId":id,"action_type":kind,"metaTag":""]))
        }
    }
    func input(_ id: String) {
        guard online, !id.isEmpty, id.utf8.count <= 96 else { return }
        if selected?.brand == .lg, id == "TV" { launch("com.webos.app.livetv") }
        else if selected?.brand == .lg { request("tv/switchInput",["inputId":id]) }
        else if inputs.contains(where:{ $0.id == id }) { control?.send(TVProtocol.samsung(id)) }
    }
}
