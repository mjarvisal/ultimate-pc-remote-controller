import Foundation
import Network
import zlib

extension Data {
    mutating func put<T: FixedWidthInteger>(_ x: T) {
        Swift.withUnsafeBytes(of: x.bigEndian) { append(contentsOf: $0) }
    }
    func number(_ i: Int, _ count: Int) -> UInt64 {
        self[i..<i+count].reduce(0) { ($0 << 8) | UInt64($1) }
    }
    var crc: UInt32 {
        withUnsafeBytes { UInt32(crc32(0, $0.bindMemory(to: UInt8.self).baseAddress, UInt32(count))) }
    }
    static func floats(_ values: [Float]) -> Data {
        var d = Data()
        for v in values { d.put(v.bitPattern) }
        return d
    }
    func grouped(_ n: Int) -> String {
        prefix(n).enumerated().map { i,b in (i > 0 && i % 2 == 0 ? "-" : "") + String(format:"%02X", b) }.joined()
    }
}
struct Invitation {
    let host: String, port: UInt16, pin: Data, ticket: Data
    init?(_ code: String, now: UInt64 = UInt64(Date().timeIntervalSince1970)) {
        guard code.hasPrefix("urpc:1:"), code.count <= 132 else { return nil }
        var s = code.dropFirst(7).replacingOccurrences(of:"-",with:"+").replacingOccurrences(of:"_",with:"/")
        while s.count % 4 != 0 { s += "=" }
        guard let d = Data(base64Encoded:s), let size = d.first else { return nil }
        let n = Int(size)
        guard d.count == n+75, n == 4 || n == 16 else { return nil }
        let address = Data(d[1...n])
        guard let ip = IPv4Address(address)?.debugDescription ?? IPv6Address(address)?.debugDescription else { return nil }
        host = ip
        port = UInt16(d.number(n+1,2))
        let expires = d.number(n+3,8)
        guard port >= 1024, expires > now, expires-now <= 120 else { return nil }
        pin = Data(d[n+11..<n+43])
        ticket = Data(d.suffix(32))
    }
}
struct Wire {
    let session: Data
    func frame(_ kind: UInt8, _ seq: UInt64, _ payload: Data = Data()) -> Data {
        var d = Data([0x55,0x52,1,kind])
        d.append(session)
        d.put(seq)
        d.put(DispatchTime.now().uptimeNanoseconds / 1000000)
        d.append(payload)
        d.put(d.crc)
        var packet = Data()
        packet.put(UInt32(d.count))
        return packet+d
    }
    func valid(_ d: Data, _ seq: UInt64) -> Bool {
        guard (40...1048632).contains(d.count), d.starts(with:[0x55,0x52,1]),
              d[4..<20] == session, d.number(20,8) == seq else { return false }
        return d.dropLast(4).crc == UInt32(d.number(d.count-4,4))
    }
}
