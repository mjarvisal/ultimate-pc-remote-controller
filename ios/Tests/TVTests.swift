import XCTest
#if TV_ONLY
@testable import UltimateTV
#else
@testable import UltimateRemote
#endif

final class TVTests: XCTestCase {
    let host = "192.168.50.18"

    func testAppBundleMatchesScheme() {
        let bundle = Bundle.main
        let info = bundle.infoDictionary
        XCTAssertNotNil(info?["NSLocalNetworkUsageDescription"])
        XCTAssertNotNil(info?["NSMotionUsageDescription"])
        #if TV_ONLY
        XCTAssertEqual(info?["CFBundleExecutable"] as? String,"UltimateTV")
        XCTAssertNil(info?["NSCameraUsageDescription"])
        XCTAssertNil(bundle.url(forResource:"Layouts",withExtension:"json"))
        #else
        XCTAssertEqual(info?["CFBundleExecutable"] as? String,"UltimateRemote")
        XCTAssertNotNil(info?["NSCameraUsageDescription"])
        XCTAssertNotNil(bundle.url(forResource:"Layouts",withExtension:"json"))
        #endif
    }

    func testTVEndpointAndCredentials() throws {
        let lg = TVDevice(brand:.lg,host:host,name:"LG")
        let samsung = TVDevice(brand:.samsung,host:host,name:"Samsung")
        let token = "abc+123&another=1"
        let url = try XCTUnwrap(TVProtocol.endpoint(samsung,token:token))
        XCTAssertEqual(url.scheme,"wss")
        XCTAssertEqual(url.port,8002)
        XCTAssertEqual(url.path,"/api/v2/channels/samsung.remote.control")
        let query = try XCTUnwrap(URLComponents(url:url,resolvingAgainstBaseURL:false)?.queryItems)
        XCTAssertEqual(query.map { $0.name },["name","token"])
        XCTAssertEqual(query.last?.value,token)
        XCTAssertEqual(TVProtocol.endpoint(lg,token:token)?.absoluteString,"wss://" + host + ":3001/")
        XCTAssertNil(TVProtocol.endpoint(TVDevice(brand:.lg,host:"example.com",name:"bad"),token:token))
        let first = try XCTUnwrap(TVProtocol.register("")["payload"] as? TVJSON)
        XCTAssertNil(first["client-key"])
        XCTAssertEqual(first["pairingType"] as? String,"PROMPT")
        let paired = try XCTUnwrap(TVProtocol.register(token)["payload"] as? TVJSON)
        XCTAssertEqual(paired["client-key"] as? String,token)
        XCTAssertNotEqual(lg.id,samsung.id)
        XCTAssertFalse(String(decoding:try JSONEncoder().encode(lg),as:UTF8.self).contains(token))
    }
    func testDiscoveryAndValidation() {
        for good in [host,"172.16.0.1","172.31.255.10","10.1.1.3","169.254.1.50"] {
            XCTAssertTrue(TVProtocol.local(good))
        }
        for bad in ["127.0.0.1","172.32.0.1","192.168.1.999","8.8.8.8","192.168.01.4",host + "@example.org",host + ":3001"] {
            XCTAssertFalse(TVProtocol.local(bad))
        }
        let status = "HTTP/1.1 200 OK\r\n"
        XCTAssertEqual(TVDiscovery.parse(status + "ST: urn:lge-com:service:webos-second-screen:1",host:host)?.brand,.lg)
        XCTAssertEqual(TVDiscovery.parse(status + "SERVER: Samsung SmartTV",host:host)?.brand,.samsung)
        XCTAssertNil(TVDiscovery.parse(status + "SERVER: generic",host:host))
        XCTAssertNil(TVDiscovery.parse(status + "SERVER: webOS",host:"8.8.8.8"))
        XCTAssertNil(TVDiscovery.parse("HTTP/1.1 302 Found\r\nST: webOS",host:host))
    }
    func testPointerOriginRestriction() {
        let allowed = "wss://" + host + ":3001/resources/123"
        XCTAssertEqual(TVProtocol.pointerURL(allowed,host:host)?.absoluteString,allowed)
        XCTAssertEqual(TVProtocol.pointerURL("ws://" + host + ":3000/resources/123",host:host)?.absoluteString,allowed)
        for bad in ["wss://192.168.50.19:3001/path","wss://bad@" + host + ":3001/path",
                    "http://" + host + ":3001/path","wss://" + host + ":443/path"] {
            XCTAssertNil(TVProtocol.pointerURL(bad,host:host))
        }
    }
    func testTVCommands() throws {
        let command = TVProtocol.ssap("vol","audio/getVolume",subscribe:true)
        XCTAssertEqual(command["uri"] as? String,"ssap://audio/getVolume")
        XCTAssertEqual(command["type"] as? String,"subscribe")
        XCTAssertEqual(TVKey.ok.lgButton,"ENTER")
        XCTAssertEqual(TVKey.source.lgButton,"INPUT_HUB")
        XCTAssertEqual(TVKey.back.samsung,"KEY_RETURN")
        XCTAssertEqual(TVKey.volumeDown.samsung,"KEY_VOLDOWN")
        for key in TVKey.allCases {
            let frame = TVProtocol.samsung(key.samsung)
            let params = try XCTUnwrap(frame["params"] as? TVJSON)
            XCTAssertEqual(params["Cmd"] as? String,"Click")
            XCTAssertEqual(params["DataOfCmd"] as? String,key.samsung)
            XCTAssertTrue(JSONSerialization.isValidJSONObject(frame))
        }
        let text = "Ääkköset 📺"
        let params = try XCTUnwrap(TVProtocol.keyboard(text)["params"] as? TVJSON)
        XCTAssertEqual(params["Cmd"] as? String,Data(text.utf8).base64EncodedString())
    }
    func testWebOSSubscriptions() {
        let nested = TVProtocol.audio(["volumeStatus":["muteStatus":true,"volume":24]])
        XCTAssertEqual(nested.volume,24)
        XCTAssertEqual(nested.muted,true)
        XCTAssertEqual(TVProtocol.audio(["muted":"false"]).muted,false)
        XCTAssertEqual(TVProtocol.audio(["mute":false,"volumeStatus":["volume":12]]).muted,false)
        XCTAssertNil(TVProtocol.audio(["volume":10]).muted)
        let network: TVJSON = [
            "wiredInfo":["macAddress":"02:00:00:00:00:01","state":"connected"],
            "wifiInfo":["macAddress":"02:00:00:00:00:02","ipAddress":host]
        ]
        XCTAssertEqual(TVProtocol.activeMAC(network,host:host),"02:00:00:00:00:02")
        XCTAssertEqual(TVProtocol.activeMAC(network,host:"10.1.2.3"),"02:00:00:00:00:01")
    }

    func testWakePacket() throws {
        let packet = try XCTUnwrap(TVProtocol.magic("02:10:20:30:40:50"))
        XCTAssertEqual(packet.count,102)
        XCTAssertEqual(packet.prefix(6),Data(repeating:255,count:6))
        for index in 1...16 {
            XCTAssertEqual(packet.subdata(in:index*6..<(index+1)*6),Data([2,16,32,48,64,80]))
        }
        for invalid in ["","00:00:00:00:00:00","FF:FF:FF:FF:FF:FF","01:02:03:04:05:06","02:03"] {
            XCTAssertNil(TVProtocol.magic(invalid))
        }
    }

    func testSwipeMappingAndFavoriteIsolation() {
        XCTAssertEqual(TVGestures.direction(.zero),.ok)
        XCTAssertEqual(TVGestures.direction(CGSize(width:8,height:80)),.down)
        XCTAssertEqual(TVGestures.direction(CGSize(width:-50,height:-11)),.left)
        XCTAssertNotEqual(TVFavorite.key("LG"),TVFavorite.key("Samsung"))
        let item = TVItem(id:"1",name:"One")
        XCTAssertNotEqual(TVFavorite(kind:"Channel",item:item).id,TVFavorite(kind:"App",item:item).id)
    }
}
