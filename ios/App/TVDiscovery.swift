import Foundation
import Darwin

// Only explicit discovery and wake actions send UDP. No subnet probes or
// network requests to untrusted SSDP LOCATION values. Manual IP works without
// the multicast entitlement on devices where discovery is unavailable.
enum TVDiscovery {
    static func parse(_ reply: String, host: String) -> TVDevice? {
        guard TVProtocol.local(host), reply.utf8.count <= 8192,
              reply.uppercased().hasPrefix("HTTP/1.1 200") else { return nil }
        let text = reply.lowercased()
        let brand: TVBrand
        if text.contains("webos") || text.contains("lge-com:service:webos-second-screen") {
            brand = .lg
        } else if text.contains("samsung") && (text.contains("tv") || text.contains("mediarenderer") || text.contains("multiscreen")) {
            brand = .samsung
        } else { return nil }
        return TVDevice(brand:brand,host:host,name:brand.rawValue)
    }

    private static func send(_ fd: Int32, _ data: Data, to host: String, port: UInt16) -> Bool {
        var addr = sockaddr_in()
        addr.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
        addr.sin_family = sa_family_t(AF_INET)
        addr.sin_port = port.bigEndian
        addr.sin_addr.s_addr = inet_addr(host)
        let size = socklen_t(MemoryLayout<sockaddr_in>.size)
        let n = withUnsafePointer(to:&addr) { p in
            p.withMemoryRebound(to:sockaddr.self,capacity:1) { dest in
                data.withUnsafeBytes { (b: UnsafeRawBufferPointer) in
                    sendto(fd,b.baseAddress,b.count,0,dest,size)
                }
            }
        }
        return n == data.count
    }

    enum WakeMode { case broadcast, unicast, failed }
    static func wake(_ packet: Data, host: String) -> WakeMode {
        guard TVProtocol.local(host), packet.count == 102 else { return .failed }
        let fd = socket(AF_INET,SOCK_DGRAM,Int32(IPPROTO_UDP))
        guard fd >= 0 else { return .failed }
        defer { close(fd) }
        // A unicast packet may reach a sleeping TV while its ARP entry is
        // cached, including on iOS profiles without broadcast permission.
        let unicast = send(fd,packet,to:host,port:9)
        var on: Int32 = 1
        if setsockopt(fd,SOL_SOCKET,SO_BROADCAST,&on,socklen_t(MemoryLayout<Int32>.size)) == 0,
           send(fd,packet,to:"255.255.255.255",port:9) { return .broadcast }
        return unicast ? .unicast : .failed
    }

    static func search() -> [TVDevice] {
        let fd = socket(AF_INET,SOCK_DGRAM,Int32(IPPROTO_UDP))
        guard fd >= 0 else { return [] }
        defer { close(fd) }
        for st in ["urn:lge-com:service:webos-second-screen:1","urn:samsung.com:service:MultiScreenService:1","urn:schemas-upnp-org:device:MediaRenderer:1","ssdp:all"] {
            let msg = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: \(st)\r\n\r\n"
            _ = send(fd,Data(msg.utf8),to:"239.255.255.250",port:1900)
        }
        var record = pollfd(fd:fd,events:Int16(POLLIN),revents:0)
        let until = ProcessInfo.processInfo.systemUptime + 3.2
        var results = [TVDevice]()
        var buf = [UInt8](repeating:0,count:8192)
        while ProcessInfo.processInfo.systemUptime < until, results.count < 64 {
            let count = poll(&record,1,160)
            if count < 0 { break }
            if count == 0 { continue }
            var src = sockaddr_in()
            var length = socklen_t(MemoryLayout<sockaddr_in>.size)
            let n = withUnsafeMutablePointer(to:&src) { p in
                p.withMemoryRebound(to:sockaddr.self,capacity:1) { peer in
                    buf.withUnsafeMutableBytes { (b: UnsafeMutableRawBufferPointer) in
                        recvfrom(fd,b.baseAddress,b.count,Int32(MSG_DONTWAIT),peer,&length)
                    }
                }
            }
            guard n > 0 else { break }
            let host = withUnsafeBytes(of:src.sin_addr.s_addr) { bytes in bytes.map { String($0) }.joined(separator:".") }
            if let device = parse(String(decoding:buf.prefix(n),as:UTF8.self),host:host),
               !results.contains(where:{ $0.id == device.id }) { results.append(device) }
        }
        return results
    }
}
