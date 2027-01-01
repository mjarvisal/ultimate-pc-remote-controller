import Foundation
import Security
import CryptoKit
import Network

// A TV is enrolled by selecting its LAN address and allowing the connection
// on screen. Persist the observed certificate and issued token atomically.
struct TVPairing: Codable {
    let pin: Data
    let token: String

    private static func query(_ id: String) -> [CFString:Any] {
        [kSecClass:kSecClassGenericPassword,kSecAttrService:"eu.pulzargames.ur.television.v1",kSecAttrAccount:id]
    }
    static func load(_ id: String) -> TVPairing? {
        var request = query(id)
        request[kSecReturnData] = true
        var item: CFTypeRef?
        guard SecItemCopyMatching(request as CFDictionary,&item) == errSecSuccess,
              let data = item as? Data else { return nil }
        return try? JSONDecoder().decode(Self.self,from:data)
    }
    func save(_ id: String) -> Bool {
        guard let data = try? JSONEncoder().encode(self) else { return false }
        let attrs: [CFString:Any] = [kSecValueData:data,kSecAttrAccessible:kSecAttrAccessibleWhenUnlockedThisDeviceOnly]
        let q = Self.query(id)
        let result = SecItemUpdate(q as CFDictionary,attrs as CFDictionary)
        if result == errSecItemNotFound {
            return SecItemAdd(q.merging(attrs) { _,r in r } as CFDictionary,nil) == errSecSuccess
        }
        return result == errSecSuccess
    }
    static func delete(_ id: String) -> Bool {
        let result = SecItemDelete(query(id) as CFDictionary)
        return result == errSecSuccess || result == errSecItemNotFound
    }
}

// One peer per connection. Never let a self-signed TV weaken trust handling
// for the PC channel, other TVs or unrelated network requests.
final class TVSocket {
    private final class Peer {
        var pin = Data()
        var mismatch = false
    }
    private let peer = Peer()
    private let socket: NWConnection
    private var stopped = false
    private var pending = 0
    private var opened = false
    var canMove: Bool { pending < 3 && !stopped }
    var pin: Data { peer.pin }
    var ready: () -> Void = {}
    var received: (TVJSON) -> Void = { _ in }
    var failure: (Bool) -> Void = { _ in }

    init(_ url: URL, expected: Data?) {
        let tls = NWProtocolTLS.Options()
        let state = peer
        sec_protocol_options_set_min_tls_protocol_version(tls.securityProtocolOptions,.TLSv12)
        sec_protocol_options_set_verify_block(tls.securityProtocolOptions,{ _,trust,finish in
            let chain = SecTrustCopyCertificateChain(sec_trust_copy_ref(trust).takeRetainedValue()) as? [SecCertificate]
            guard let cert = chain?.first else { finish(false); return }
            let pin = Data(SHA256.hash(data:SecCertificateCopyData(cert) as Data))
            if let expected, pin != expected { state.mismatch = true; finish(false); return }
            state.pin = pin
            finish(true)
        },.main)
        let tcp = NWProtocolTCP.Options()
        tcp.enableKeepalive = true
        tcp.keepaliveIdle = 15
        tcp.keepaliveInterval = 5
        tcp.keepaliveCount = 3
        tcp.noDelay = true
        let config = NWParameters(tls:tls,tcp:tcp)
        config.prohibitedInterfaceTypes = [.cellular]
        let ws = NWProtocolWebSocket.Options()
        ws.autoReplyPing = true
        ws.maximumMessageSize = 2 * 1024 * 1024
        config.defaultProtocolStack.applicationProtocols.insert(ws,at:0)
        socket = NWConnection(to:.url(url),using:config)
    }

    func start() {
        socket.stateUpdateHandler = { [weak self] state in
            guard let self, !self.stopped else { return }
            switch state {
            case .ready:
                guard !self.pin.isEmpty else { self.fail(); return }
                self.opened = true
                self.ready()
                self.read()
            case .waiting:
                if self.opened || self.peer.mismatch { self.fail() }
            case .failed, .cancelled: self.fail()
            default: break
            }
        }
        socket.start(queue:.main)
    }
    private func fail() {
        guard !stopped else { return }
        close()
        failure(peer.mismatch)
    }
    func close() {
        stopped = true
        socket.cancel()
    }
    func send(_ json: TVJSON) {
        guard let data = try? JSONSerialization.data(withJSONObject:json) else { return }
        write(data)
    }
    func write(_ data: Data) {
        guard !stopped else { return }
        guard pending < 96 else { fail(); return }
        let meta = NWProtocolWebSocket.Metadata(opcode:.text)
        let context = NWConnection.ContentContext(identifier:"tv",metadata:[meta])
        pending += 1
        socket.send(content:data,contentContext:context,isComplete:true,completion:.contentProcessed { [weak self] error in
            self?.pending -= 1
            if error != nil { self?.fail() }
        })
    }
    private func read() {
        guard !stopped else { return }
        socket.receiveMessage { [weak self] data,context,_,error in
            guard let self,!self.stopped else { return }
            let meta = context?.protocolMetadata(definition:NWProtocolWebSocket.definition) as? NWProtocolWebSocket.Metadata
            guard error == nil, let meta, meta.opcode != .close else { self.fail(); return }
            if let data, let json = (try? JSONSerialization.jsonObject(with:data)) as? TVJSON {
                self.received(json)
            }
            self.read()
        }
    }
}
