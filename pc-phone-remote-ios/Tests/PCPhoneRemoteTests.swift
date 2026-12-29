import CryptoKit
import Foundation
import XCTest
@testable import PCPhoneRemote

final class PCPhoneRemoteTests: XCTestCase {
    func testDeviceProfileUrlsAndHttpsDetection() {
        let lanHttp = DeviceProfile(name: "Desk", host: "192.168.1.42", port: "8765", pin: "123456")
        XCTAssertFalse(lanHttp.isHttps)
        XCTAssertEqual(lanHttp.baseURL?.absoluteString, "http://192.168.1.42:8765")

        let pinnedLan = DeviceProfile(
            name: "SecureDesk",
            host: "192.168.1.42",
            port: "8765",
            pin: "",
            tlsFingerprint: String(repeating: "ab", count: 32)
        )
        XCTAssertTrue(pinnedLan.isHttps)
        XCTAssertEqual(pinnedLan.baseURL?.absoluteString, "https://192.168.1.42:8765")

        XCTAssertTrue(ProfileStore.isPrivateOrLocalHost("192.168.0.15"))
        XCTAssertTrue(ProfileStore.isPrivateOrLocalHost("10.12.0.5"))
        XCTAssertTrue(ProfileStore.isPrivateOrLocalHost("100.85.12.4"))
        XCTAssertTrue(ProfileStore.isPrivateOrLocalHost("my-pc.local"))
        XCTAssertFalse(ProfileStore.isPrivateOrLocalHost("relay.example.com"))
    }

    func testFingerprintNormalizationAndFormatting() {
        let raw = "AA:BB:CC:11:22:33:" + String(repeating: "0f", count: 26)
        let norm = ProfileStore.normalizeFingerprint(raw)
        XCTAssertEqual(norm.count, 64)
        XCTAssertTrue(norm.hasPrefix("aabbcc112233"))
        XCTAssertTrue(ProfileStore.formatFingerprint(norm).hasPrefix("AABB:CC11:2233:"))
        XCTAssertEqual(ProfileStore.normalizeFingerprint("too-short"), "")
    }

    func testEnrollDeepLinkParsing() throws {
        let fakePub = P256.KeyAgreement.PrivateKey().publicKey.x963Representation.base64EncodedString()
        var comps = URLComponents()
        comps.scheme = "pcphone"
        comps.host = "enroll"
        comps.queryItems = [
            URLQueryItem(name: "tok", value: "tok123"),
            URLQueryItem(name: "pub", value: fakePub),
            URLQueryItem(name: "fp", value: "deadbeef"),
            URLQueryItem(name: "user", value: "WORK\\Alice"),
            URLQueryItem(name: "pc", value: "Workstation"),
            URLQueryItem(name: "host", value: "192.168.1.77"),
            URLQueryItem(name: "port", value: "8765"),
            URLQueryItem(name: "pin", value: "654321"),
            URLQueryItem(name: "tls_fp", value: String(repeating: "cd", count: 32)),
        ]
        let uriString = try XCTUnwrap(comps.url?.absoluteString)
        let parsed = try UnlockCrypto.parseEnrollUri(uriString)
        XCTAssertEqual(parsed.enrollToken, "tok123")
        XCTAssertEqual(parsed.pcName, "Workstation")
        XCTAssertEqual(parsed.qualifiedUser, "WORK\\Alice")
        XCTAssertEqual(parsed.host, "192.168.1.77")
        XCTAssertEqual(parsed.port, "8765")
        XCTAssertEqual(parsed.pin, "654321")
        XCTAssertEqual(parsed.tlsFingerprint.count, 64)
    }

    func testRelayV2E2ESealRequestCreatesValidEnvelope() throws {
        let agentKey = P256.KeyAgreement.PrivateKey()
        let agentPubB64 = agentKey.publicKey.x963Representation.base64EncodedString()
        let sealed = try RelayE2E.sealRequest(
            agentPubB64: agentPubB64,
            agentId: "home-pc",
            payload: ["action": "status"]
        )
        XCTAssertEqual(sealed.envelope["e2e"] as? String, RelayE2E.suite)
        XCTAssertEqual(sealed.envelope["agent_id"] as? String, "home-pc")
        XCTAssertFalse(sealed.reqId.isEmpty)
        XCTAssertNotNil(sealed.envelope["eph_pub"] as? String)
        XCTAssertNotNil(sealed.envelope["iv"] as? String)
        XCTAssertNotNil(sealed.envelope["ct"] as? String)
    }
}
