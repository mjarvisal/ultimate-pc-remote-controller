import Network
import Security
import Foundation

final class Channel {
    let wire: Wire
    let socket: NWConnection
    private final class VerifiedPeer { var pin = Data() }
    private let verified = VerifiedPeer()
    var peer: Data { verified.pin }
    var status: (UInt8)->Void = { _ in }
    var received: (UInt8,Data)->Void = { _,_ in }
    var failed: (String)->Void = { _ in }
    private var stopped = false
    private var next: UInt64 = 1
    private var sequence: UInt64 = 0
    private var pending = 0
    private var buffer = Data()
    private var greeted = false
    var last = ProcessInfo.processInfo.systemUptime
    init(_ host: String, _ port: UInt16, _ identity: SecIdentity, _ expected: Data?, _ wire: Wire) throws {
        self.wire = wire
        let tls = NWProtocolTLS.Options()
        let opts = tls.securityProtocolOptions
        guard let local = sec_identity_create(identity), let p = NWEndpoint.Port(rawValue:port) else { throw CredentialError.identity }
        sec_protocol_options_set_local_identity(opts,local)
        sec_protocol_options_set_min_tls_protocol_version(opts,.TLSv13)
        let tcp = NWProtocolTCP.Options()
        tcp.noDelay = true
        let peerState = verified
        sec_protocol_options_set_verify_block(opts,{ _,trust,finish in
            let chain = SecTrustCopyCertificateChain(sec_trust_copy_ref(trust).takeRetainedValue()) as? [SecCertificate]
            guard let leaf = chain?.first, let pin = try? Credentials.pin(leaf),
                  expected == nil || pin == expected else { finish(false); return }
            peerState.pin = pin
            finish(true)
        },.main)
        socket = NWConnection(host:NWEndpoint.Host(host),port:p,using:NWParameters(tls:tls,tcp:tcp))
    }
    func start() {
        socket.stateUpdateHandler = { [weak self] state in
            switch state {
            case .ready: self?.read()
            case .failed(let error): self?.stop(error.localizedDescription)
            default: break
            }
        }
        socket.start(queue:.main)
    }
    func stop(_ message: String? = nil) {
        guard !stopped else { return }
        stopped = true
        socket.cancel()
        if let message { failed(message) }
    }
    func send(_ kind: UInt8, _ data: Data = Data(), hello: Bool = false) {
        guard !stopped else { return }
        guard pending < 192, data.count <= 8192 else { stop("Input queue full"); return }
        if !hello { sequence += 1 }
        pending += 1
        socket.send(content:wire.frame(kind,hello ? 0 : sequence,data),completion:.contentProcessed { [weak self] error in
            self?.pending -= 1
            if let error { self?.stop(error.localizedDescription) }
        })
    }
    private func read() {
        guard !stopped else { return }
        socket.receive(minimumIncompleteLength:1,maximumLength:65536) { [weak self] chunk,_,end,error in
            guard let self, !self.stopped else { return }
            guard let chunk, !chunk.isEmpty, error == nil else { self.stop("PC disconnected"); return }
            self.buffer.append(chunk)
            if !self.greeted {
                self.greeted = true
                let value = self.buffer.removeFirst()
                self.status(value)
            }
            while self.buffer.count >= 4 && !self.stopped {
                let size = Int(Data(self.buffer.prefix(4)).number(0,4))
                guard (40...1048632).contains(size) else { self.stop("Invalid length"); return }
                if self.buffer.count < size+4 { break }
                let d = Data(self.buffer.dropFirst(4).prefix(size))
                self.buffer.removeFirst(size+4)
                guard self.wire.valid(d,self.next) else { self.stop("Invalid response"); return }
                self.next += 1
                self.last = ProcessInfo.processInfo.systemUptime
                self.received(d[3],Data(d.dropFirst(36).dropLast(4)))
            }
            if end { self.stop("PC closed connection") } else { self.read() }
        }
    }
}
