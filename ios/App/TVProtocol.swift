import Foundation

enum TVBrand: String, CaseIterable, Identifiable, Codable {
    case lg = "LG webOS"
    case samsung = "Samsung Tizen"
    var id: String { rawValue }
}

struct TVDevice: Codable, Hashable, Identifiable {
    var brand: TVBrand
    var host: String
    var name: String
    var mac: String = ""
    var id: String { brand.rawValue + "@" + host }
}

struct TVItem: Codable, Hashable, Identifiable {
    var id: String
    var name: String
}

enum TVKey: String, CaseIterable {
    case up, down, left, right, ok, back, home, settings, source, volumeUp, volumeDown, mute
    case channelUp, channelDown, play, pause, rewind, fastForward, stop, guide, info, powerOff
    case exit, red, green, yellow, blue, delete, enter

    var samsung: String {
        switch self {
        case .ok: return "KEY_ENTER"
        case .back: return "KEY_RETURN"
        case .settings: return "KEY_MENU"
        case .volumeUp: return "KEY_VOLUP"
        case .volumeDown: return "KEY_VOLDOWN"
        case .channelUp: return "KEY_CHUP"
        case .channelDown: return "KEY_CHDOWN"
        case .fastForward: return "KEY_FF"
        case .delete: return "KEY_BACKSPACE"
        default: return "KEY_" + rawValue.uppercased()
        }
    }

    var lgButton: String {
        switch self {
        case .ok: return "ENTER"
        case .settings: return "MENU"
        case .source: return "INPUT_HUB"
        default: return rawValue.uppercased()
        }
    }
}

typealias TVJSON = [String: Any]

enum TVProtocol {
    static func local(_ host: String) -> Bool {
        let octets = host.components(separatedBy: ".")
        let bytes = octets.compactMap { UInt8($0) }
        guard bytes.count == 4, bytes.map({ String($0) }) == octets else { return false }
        return bytes[0] == 10 || (bytes[0] == 172 && (16...31).contains(bytes[1]))
            || (bytes[0] == 192 && bytes[1] == 168) || (bytes[0] == 169 && bytes[1] == 254)
    }

    static func endpoint(_ tv: TVDevice, token: String) -> URL? {
        guard local(tv.host) else { return nil }
        var c = URLComponents()
        c.scheme = "wss"
        c.host = tv.host
        c.port = tv.brand == .lg ? 3001 : 8002
        if tv.brand == .samsung {
            c.path = "/api/v2/channels/samsung.remote.control"
            let name = Data("Ultimate Remote".utf8).base64EncodedString()
            var query = [URLQueryItem(name:"name",value:name)]
            if !token.isEmpty { query.append(URLQueryItem(name:"token",value:token)) }
            c.queryItems = query
            c.percentEncodedQuery = c.percentEncodedQuery?.replacingOccurrences(of:"+",with:"%2B")
        } else { c.path = "/" }
        return c.url
    }

    // Only the path comes from SSAP. Never follow a supplied URL to a different peer.
    static func pointerURL(_ path: String, host: String) -> URL? {
        guard local(host), path.utf8.count < 4096,
              var c = URLComponents(string:path), c.host == host,
              c.user == nil, c.password == nil, c.fragment == nil,
              c.scheme == "wss" || c.scheme == "ws", !c.path.isEmpty,
              c.port == 3001 || c.port == 3000 else { return nil }
        c.scheme = "wss"
        c.port = 3001
        return c.url
    }

    static func register(_ token: String) -> TVJSON {
        let permissions = [
            "LAUNCH", "CONTROL_AUDIO", "CONTROL_INPUT_MEDIA_PLAYBACK", "CONTROL_INPUT_TV",
            "CONTROL_POWER", "CONTROL_INPUT_TEXT", "CONTROL_MOUSE_AND_KEYBOARD", "READ_INSTALLED_APPS",
            "READ_INPUT_DEVICE_LIST", "READ_CURRENT_CHANNEL", "READ_RUNNING_APPS", "READ_NETWORK_STATE"
        ]
        let manifest: TVJSON = ["manifestVersion":1, "appVersion":"0.6.0",
            "localizedAppNames":["":"Ultimate Remote"], "permissions":permissions]
        var payload: TVJSON = ["pairingType":"PROMPT","forcePairing":false,"manifest":manifest]
        if !token.isEmpty { payload["client-key"] = token }
        return ["type":"register","id":"register","payload":payload]
    }

    static func ssap(_ id: String, _ path: String, _ payload: TVJSON = [:], subscribe: Bool = false) -> TVJSON {
        ["id":id,"type":subscribe ? "subscribe" : "request","uri":"ssap://" + path,"payload":payload]
    }
    static func samsung(_ key: String) -> TVJSON {
        ["method":"ms.remote.control", "params":["Cmd":"Click","TypeOfRemote":"SendRemoteKey",
                                               "DataOfCmd":key,"Option":"false"]]
    }
    static func emit(_ event: String, _ data: TVJSON? = nil, to: String = "host") -> TVJSON {
        var params: TVJSON = ["event":event,"to":to]
        if let data { params["data"] = data }
        return ["method":"ms.channel.emit","params":params]
    }
    static func keyboard(_ value: String) -> TVJSON {
        ["method":"ms.remote.control", "params":["Cmd":Data(value.utf8).base64EncodedString(),
                "DataOfCmd":"base64","TypeOfRemote":"SendInputString"]]
    }

    // Different generations return top-level and nested fields. Never
    // overwrite a known value when a partial subscription event omits it.
    static func audio(_ payload: TVJSON) -> (volume: Int?, muted: Bool?) {
        let nested = payload["volumeStatus"] as? TVJSON ?? [:]
        let fields = nested.merging(payload) { nestedValue, _ in nestedValue }
        let volume = fields["volume"] as? Int ?? (fields["volume"] as? String).flatMap { Int($0) }
        for key in ["mute","muted","muteStatus"] {
            if let value = fields[key] as? Bool { return (volume,value) }
            if let value = fields[key] as? String {
                switch value.lowercased() {
                case "true","1","on": return (volume,true)
                case "false","0","off": return (volume,false)
                default: break
                }
            }
        }
        return (volume,nil)
    }

    static func activeMAC(_ payload: TVJSON, host: String) -> String? {
        var fallback: String?
        for key in ["wiredInfo","wifiInfo"] {
            guard let info = payload[key] as? TVJSON, let mac = info["macAddress"] as? String,
                  macBytes(mac) != nil else { continue }
            if info["ipAddress"] as? String == host { return mac }
            if info["state"] as? String == "connected" { fallback = mac }
        }
        return fallback
    }

    static func macBytes(_ mac: String) -> [UInt8]? {
        let chars = Array(mac.filter { $0 != ":" && $0 != "-" })
        guard chars.count == 12, chars.allSatisfy({ $0.isHexDigit }) else { return nil }
        let bytes = stride(from:0,to:12,by:2).compactMap { UInt8(String(chars[$0...($0+1)]),radix:16) }
        guard bytes.count == 6, bytes[0] & 1 == 0, bytes.contains(where:{ $0 != 0 }) else { return nil }
        return bytes
    }
    static func magic(_ mac: String) -> Data? {
        guard let bytes = macBytes(mac) else { return nil }
        var packet = Data(repeating:255,count:6)
        for _ in 0..<16 { packet.append(contentsOf:bytes) }
        return packet
    }
}
