import Foundation
import Security
import CryptoKit

enum CredentialError: Error { case key, certificate, identity }
enum Credentials {
    static func der(_ tag: UInt8, _ body: Data) -> Data {
        var d = Data([tag])
        if body.count < 128 { d.append(UInt8(body.count)) }
        else if body.count < 256 { d.append(contentsOf:[129,UInt8(body.count)]) }
        else { d.append(130); d.put(UInt16(body.count)) }
        return d+body
    }
    static func publicInfo(_ key: SecKey) throws -> Data {
        guard let raw = SecKeyCopyExternalRepresentation(key,nil) as Data?, raw.count == 65, raw.first == 4 else { throw CredentialError.key }
        let algorithm = Data([0x30,19,6,7,42,134,72,206,61,2,1,6,8,42,134,72,206,61,3,1,7])
        return der(48,algorithm + der(3,Data([0])+raw))
    }
    static func pin(_ cert: SecCertificate) throws -> Data {
        guard let key = SecCertificateCopyKey(cert) else { throw CredentialError.key }
        return Data(SHA256.hash(data:try publicInfo(key)))
    }
    static let label = "eu.pulzargames.ur.client.v1"
    static func lookup() -> SecIdentity? {
        var result: CFTypeRef?
        let q: [CFString:Any] = [kSecClass:kSecClassIdentity,kSecReturnRef:true,kSecMatchLimit:kSecMatchLimitAll]
        guard SecItemCopyMatching(q as CFDictionary,&result) == errSecSuccess else { return nil }
        return (result as? [SecIdentity])?.first { item in
            var cert: SecCertificate?
            guard SecIdentityCopyCertificate(item,&cert) == errSecSuccess, let cert else { return false }
            return SecCertificateCopySubjectSummary(cert) as String? == label
        }
    }
    static func identity() throws -> SecIdentity {
        if let item = lookup() { return item }
        let priv: [CFString:Any] = [kSecAttrIsPermanent:true,kSecAttrApplicationTag:Data(label.utf8),kSecAttrAccessible:kSecAttrAccessibleWhenUnlockedThisDeviceOnly]
        let options: [CFString:Any] = [kSecAttrKeyType:kSecAttrKeyTypeECSECPrimeRandom,kSecAttrKeySizeInBits:256,kSecPrivateKeyAttrs:priv]
        guard let key = SecKeyCreateRandomKey(options as CFDictionary,nil), let pub = SecKeyCopyPublicKey(key) else { throw CredentialError.key }
        // X.509 v3 self-signed client identity. UR/1 authenticates the SPKI.
        let alg = Data([48,10,6,8,42,134,72,206,61,4,3,2])
        let name = der(48,der(49,der(48,Data([6,3,85,4,3])+der(12,Data(label.utf8)))))
        let dates = der(48,der(23,Data("240101000000Z".utf8))+der(23,Data("490101000000Z".utf8)))
        var body = Data([160,3,2,1,2,2,1,1])
        body.append(alg)
        body.append(name)
        body.append(dates)
        body.append(name)
        body.append(try publicInfo(pub))
        let tbs = der(48,body)
        guard let sig = SecKeyCreateSignature(key,.ecdsaSignatureMessageX962SHA256,tbs as CFData,nil) as Data?,
              let cert = SecCertificateCreateWithData(nil,der(48,tbs+alg+der(3,Data([0])+sig)) as CFData) else { throw CredentialError.certificate }
        let add: [CFString:Any] = [kSecClass:kSecClassCertificate,kSecValueRef:cert]
        guard SecItemAdd(add as CFDictionary,nil) == errSecSuccess, let item = lookup() else { throw CredentialError.identity }
        return item
    }
}
