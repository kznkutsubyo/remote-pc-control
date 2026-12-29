import AVFoundation
import CryptoKit
import Darwin
import Combine
import Foundation
import Network
import UIKit

struct DeviceProfile: Identifiable, Codable, Equatable {
    var id: String
    var name: String
    var host: String
    var port: String
    var pin: String
    var mac: String
    var tlsFingerprint: String
    var deviceToken: String
    var e2ePublicKey: String

    enum CodingKeys: String, CodingKey {
        case id, name, host, port, pin, mac, tlsFingerprint, deviceToken, e2ePublicKey
    }

    init(
        id: String = UUID().uuidString,
        name: String,
        host: String,
        port: String = "8765",
        pin: String,
        mac: String = "",
        tlsFingerprint: String = "",
        deviceToken: String = "",
        e2ePublicKey: String = ""
    ) {
        self.id = id
        self.name = name
        self.host = host
        self.port = port
        self.pin = pin
        self.mac = mac
        self.tlsFingerprint = ProfileStore.normalizeFingerprint(tlsFingerprint)
        self.deviceToken = deviceToken.trimmingCharacters(in: .whitespacesAndNewlines)
        self.e2ePublicKey = e2ePublicKey.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.id = try c.decodeIfPresent(String.self, forKey: .id) ?? UUID().uuidString
        self.name = try c.decodeIfPresent(String.self, forKey: .name) ?? "PC"
        self.host = try c.decodeIfPresent(String.self, forKey: .host) ?? ""
        self.port = try c.decodeIfPresent(String.self, forKey: .port) ?? "8765"
        self.pin = try c.decodeIfPresent(String.self, forKey: .pin) ?? ""
        self.mac = try c.decodeIfPresent(String.self, forKey: .mac) ?? ""
        self.tlsFingerprint = ProfileStore.normalizeFingerprint(
            try c.decodeIfPresent(String.self, forKey: .tlsFingerprint) ?? ""
        )
        self.deviceToken = (try c.decodeIfPresent(String.self, forKey: .deviceToken) ?? "")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        self.e2ePublicKey = (try c.decodeIfPresent(String.self, forKey: .e2ePublicKey) ?? "")
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    var relayAgentId: String {
        guard let u = URL(string: baseURL) else { return "default" }
        let p = u.path
        if p.hasPrefix("/pc/"), p.count > 4 {
            let sub = p.dropFirst(4)
            return String(sub.split(separator: "/").first ?? "default")
        }
        return "default"
    }

    var isRelayMultiPcPath: Bool {
        guard let u = URL(string: baseURL) else { return false }
        return u.path.hasPrefix("/pc/")
    }

    var isHttps: Bool {
        let clean = host.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return clean.hasPrefix("https://") || !tlsFingerprint.isEmpty
    }

    var baseURL: String {
        let clean = host.trimmingCharacters(in: .whitespacesAndNewlines)
        if clean.hasPrefix("http://") || clean.hasPrefix("https://") {
            return clean.hasSuffix("/") ? String(clean.dropLast()) : clean
        }
        let scheme = tlsFingerprint.isEmpty ? "http" : "https"
        return "\(scheme)://\(clean):\(port.isEmpty ? "8765" : port)"
    }
}

struct DiscoveredPC: Identifiable, Hashable {
    let name: String
    let host: String
    let port: Int
    let mac: String
    let os: String
    let https: Bool
    let tlsFingerprint: String

    var id: String { "\(host):\(port)" }
}

struct TofuCertificatePrompt: Identifiable {
    let id = UUID()
    let profileId: String
    let endpoint: String
    let sha256: String
    let pinMismatch: Bool
}

struct SharedFileEntry: Identifiable {
    let name: String
    let size: Int64
    var id: String { name }
}

struct DownloadedFileItem: Identifiable {
    let id = UUID()
    let url: URL
}

enum RemoteError: LocalizedError {
    case invalidAddress
    case authFailed(String)
    case serverError(String)
    case mjpgUnsupported

    var errorDescription: String? {
        switch self {
        case .invalidAddress: return "Invalid host or port."
        case .authFailed(let msg): return msg
        case .serverError(let msg): return msg
        case .mjpgUnsupported: return "MJPEG stream unsupported on relay."
        }
    }
}

@MainActor
final class AppStore: ObservableObject {
    enum SharedFilesState {
        case idle, loading, loaded([SharedFileEntry]), failed(String)
    }

    private static let selectedKey = ProfileStore.selectedKey
    private static let tourKey = "pcpr_ios_tour_done_v1"
    private static let tipsKey = "pcpr_ios_dismissed_tips"

    @Published var profiles: [DeviceProfile] = []
    @Published var selectedIndex: Int = 0
    @Published var currentTab: Int = 0
    @Published var statusData: [String: Any] = [:]
    @Published var unlockStatusData: [String: Any] = [:]
    @Published private var sharedFilesByProfile: [String: SharedFilesState] = [:]
    @Published var downloadingFileName: String?
    @Published var downloadedFileItem: DownloadedFileItem?
    @Published var activeTransferName: String?
    @Published var activeTransferProgress: Double = 0
    @Published var activeTransferDetail: String = ""
    @Published var sharedNoteText: String = ""
    @Published var clipboardText: String = ""
    @Published var bannerMessage: String = "Ready"
    @Published var bannerIsError: Bool = false
    @Published var showOnboardingTour: Bool = false
    @Published var dismissedTips: Set<String> = []
    @Published var discoveredPCs: [DiscoveredPC] = []
    @Published var isScanning: Bool = false
    @Published var pendingEnrollUri: ParsedEnrollUri?
    @Published var customButtons: [[String: String]] = []
    @Published var processes: [[String: Any]] = []
    @Published var audioDevices: [[String: Any]] = []
    @Published var audioSessions: [[String: Any]] = []
    @Published var brightnessPercent: Double = 80
    @Published var brightnessSupported: Bool = false
    @Published var pendingTofuChallenge: TofuCertificatePrompt?
    @Published var wolWakeActive: Bool = false
    @Published var wolWakeSucceeded: Bool = false
    @Published var wolWakeElapsed: Int = 0
    @Published var wolWakeStatus: String = ""
    @Published var wolWakeDiag: String = ""
    @Published var auditEvents: [[String: Any]] = []
    @Published var verifiedScripts: [[String: Any]] = []
    @Published var isAudioStreaming: Bool = false
    @Published var isMicStreaming: Bool = false
    @Published var nightLightOn: Bool = false

    private var pcAudioTask: Task<Void, Never>?
    private var pcAudioEngine: AVAudioEngine?
    private var pcAudioPlayerNode: AVAudioPlayerNode?
    private var micEngine: AVAudioEngine?

    private var cookiesByProfile: [String: String] = [:]
    private var probedRelayE2eProfiles: Set<String> = []
    private var activeTransferTask: Task<Void, Never>?
    private var wolWakeTask: Task<Void, Never>?
    private lazy var sessionDelegate: PinnedSessionDelegate = {
        PinnedSessionDelegate { [weak self] challenge in
            Task { @MainActor [weak self] in
                guard let self else { return }
                let matching = self.profiles.first { p in
                    guard let u = URL(string: p.baseURL), let h = u.host else { return false }
                    let pPort = u.port ?? (u.scheme?.lowercased() == "https" ? 443 : 80)
                    return h.caseInsensitiveCompare(challenge.host) == .orderedSame && pPort == challenge.port
                } ?? self.activeProfile
                guard let target = matching else { return }
                self.pendingTofuChallenge = TofuCertificatePrompt(
                    profileId: target.id,
                    endpoint: target.baseURL,
                    sha256: challenge.sha256,
                    pinMismatch: challenge.pinMismatch
                )
            }
        }
    }()
    private lazy var session: URLSession = {
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 6
        cfg.timeoutIntervalForResource = 12
        return URLSession(configuration: cfg, delegate: sessionDelegate, delegateQueue: nil)
    }()
    private lazy var streamSession: URLSession = {
        let cfg = URLSessionConfiguration.ephemeral
        cfg.timeoutIntervalForRequest = 10
        cfg.timeoutIntervalForResource = 3600
        return URLSession(configuration: cfg, delegate: sessionDelegate, delegateQueue: nil)
    }()

    init() {
        // PINs are resolved from the Keychain; legacy plaintext PINs are migrated on first load.
        profiles = ProfileStore.loadProfiles()
        selectedIndex = UserDefaults.standard.integer(forKey: Self.selectedKey)
        if !profiles.isEmpty {
            selectedIndex = max(0, min(selectedIndex, profiles.count - 1))
        } else {
            selectedIndex = 0
            currentTab = 3
        }
        showOnboardingTour = !UserDefaults.standard.bool(forKey: Self.tourKey)
        dismissedTips = Set(UserDefaults.standard.stringArray(forKey: Self.tipsKey) ?? [])
    }

    var activeProfile: DeviceProfile? {
        guard selectedIndex >= 0, selectedIndex < profiles.count else { return nil }
        return profiles[selectedIndex]
    }

    var sharedFilesState: SharedFilesState {
        guard let id = activeProfile?.id else { return .idle }
        return sharedFilesByProfile[id] ?? .idle
    }

    var canRefreshFiles: Bool {
        guard activeProfile != nil else { return false }
        if case .loading = sharedFilesState { return false }
        return true
    }

    func persistProfiles() {
        ProfileStore.saveProfiles(profiles)
        UserDefaults.standard.set(selectedIndex, forKey: Self.selectedKey)
    }

    func addOrUpdateProfile(_ profile: DeviceProfile) {
        if let idx = profiles.firstIndex(where: { $0.id == profile.id }) {
            profiles[idx] = profile
            cookiesByProfile.removeValue(forKey: profile.id)
            sharedFilesByProfile.removeValue(forKey: profile.id)
        } else {
            profiles.append(profile)
            selectedIndex = profiles.count - 1
        }
        persistProfiles()
    }

    func deleteProfile(id: String) {
        profiles.removeAll { $0.id == id }
        cookiesByProfile.removeValue(forKey: id)
        sharedFilesByProfile.removeValue(forKey: id)
        UnlockCrypto.clearEnrollment(profileId: id)
        ProfileStore.deletePin(profileId: id)
        selectedIndex = profiles.isEmpty ? 0 : max(0, min(selectedIndex, profiles.count - 1))
        persistProfiles()
    }

    func dismissTip(_ key: String) {
        dismissedTips.insert(key)
        UserDefaults.standard.set(Array(dismissedTips), forKey: Self.tipsKey)
    }

    func completeTour() {
        showOnboardingTour = false
        UserDefaults.standard.set(true, forKey: Self.tourKey)
    }

    func replayTour() {
        dismissedTips.removeAll()
        UserDefaults.standard.removeObject(forKey: Self.tipsKey)
        UserDefaults.standard.set(false, forKey: Self.tourKey)
        showOnboardingTour = true
    }

    private func setBanner(_ message: String, isError: Bool = false) {
        bannerMessage = message
        bannerIsError = isError
    }

    func trustPendingCertificate() {
        guard let prompt = pendingTofuChallenge else { return }
        pendingTofuChallenge = nil
        guard let idx = profiles.firstIndex(where: { $0.id == prompt.profileId }) else { return }
        profiles[idx].tlsFingerprint = ProfileStore.normalizeFingerprint(prompt.sha256)
        cookiesByProfile.removeValue(forKey: prompt.profileId)
        persistProfiles()
        Task { await refreshStatus() }
    }

    private func prepareEndpoint(profile: DeviceProfile, path: String) throws -> URL {
        guard let url = URL(string: "\(profile.baseURL)\(path)") else {
            throw RemoteError.invalidAddress
        }
        if url.scheme?.lowercased() == "http",
           !ProfileStore.isPrivateOrLocalHost(url.host ?? "")
        {
            throw RemoteError.serverError("HTTPS is required for non-LAN internet addresses.")
        }
        sessionDelegate.setExpectedFingerprint(profile.tlsFingerprint, for: profile.baseURL)
        return url
    }

    private func login(profile: DeviceProfile) async throws -> String {
        guard !profile.pin.isEmpty else {
            throw RemoteError.authFailed("Device access was revoked on PC. Re-scan QR or enter PIN.")
        }
        let url = try prepareEndpoint(profile: profile, path: "/login")
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        let encodedPin = profile.pin.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? profile.pin
        let devId = ProfileStore.clientDeviceId().addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? ""
        let devName = UIDevice.current.model.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? "iPhone"
        req.httpBody = Data("pin=\(encodedPin)&device_id=\(devId)&device_name=\(devName)&platform=ios".utf8)

        let (_, resp) = try await session.data(for: req)
        guard let http = resp as? HTTPURLResponse else {
            throw RemoteError.authFailed("No HTTP response")
        }
        if http.statusCode == 429 {
            throw RemoteError.authFailed("Too many failed attempts")
        }
        guard http.statusCode == 303,
              let rawCookie = http.value(forHTTPHeaderField: "Set-Cookie")
        else {
            throw RemoteError.authFailed("Wrong PC PIN or rejected login")
        }
        let cookiePair = rawCookie.split(separator: ";").first.map(String.init) ?? ""
        cookiesByProfile[profile.id] = cookiePair
        if let issued = http.value(forHTTPHeaderField: "X-Device-Token")?.trimmingCharacters(in: .whitespacesAndNewlines),
           !issued.isEmpty,
           let idx = profiles.firstIndex(where: { $0.id == profile.id })
        {
            profiles[idx].deviceToken = issued
            profiles[idx].pin = ""
            persistProfiles()
        }
        return cookiePair
    }

    nonisolated static let e2eSuite = "v2-p256-gcm"

    nonisolated static func sealRelayE2E(payload: [String: Any], agentPubB64: String, agentId: String) throws -> ([String: Any], SymmetricKey) {
        guard let agentPubRaw = Data(base64Encoded: agentPubB64), agentPubRaw.count == 65 else {
            throw RemoteError.serverError("Invalid Relay E2E P-256 public key")
        }
        let peerPub = try P256.KeyAgreement.PublicKey(x963Representation: agentPubRaw)
        let ephPriv = P256.KeyAgreement.PrivateKey()
        let ephPubRaw = ephPriv.publicKey.x963Representation
        let shared = try ephPriv.sharedSecretFromKeyAgreement(with: peerPub)

        var saltIn = Data()
        saltIn.append(ephPubRaw)
        saltIn.append(agentPubRaw)
        let salt = Data(SHA256.hash(data: saltIn))

        let reqKey = shared.hkdfDerivedSymmetricKey(
            using: SHA256.self,
            salt: salt,
            sharedInfo: Data("pcpr-relay-e2e-v2-req:\(agentId)".utf8),
            outputByteCount: 32
        )
        let respKey = shared.hkdfDerivedSymmetricKey(
            using: SHA256.self,
            salt: salt,
            sharedInfo: Data("pcpr-relay-e2e-v2-resp:\(agentId)".utf8),
            outputByteCount: 32
        )
        let plainData = try JSONSerialization.data(withJSONObject: payload)
        let nonce = AES.GCM.Nonce()
        let aad = Data("pcpr-e2e-req:\(agentId)".utf8)
        let sealed = try AES.GCM.seal(plainData, using: reqKey, nonce: nonce, authenticating: aad)
        var ctWithTag = Data(sealed.ciphertext)
        ctWithTag.append(sealed.tag)

        let env: [String: Any] = [
            "e2e": e2eSuite,
            "agent_id": agentId,
            "eph_pub": ephPubRaw.base64EncodedString(),
            "iv": Data(nonce).base64EncodedString(),
            "ct": ctWithTag.base64EncodedString(),
        ]
        return (env, respKey)
    }

    private static func openRelayE2E(envelope: [String: Any], respKey: SymmetricKey, agentId: String) throws -> [String: Any] {
        guard let ivStr = envelope["iv"] as? String,
              let ctStr = envelope["ct"] as? String,
              let ivData = Data(base64Encoded: ivStr),
              let ctAndTag = Data(base64Encoded: ctStr),
              ctAndTag.count >= 16
        else {
            throw RemoteError.serverError("Malformed E2E response envelope")
        }
        let nonce = try AES.GCM.Nonce(data: ivData)
        let ct = ctAndTag.prefix(ctAndTag.count - 16)
        let tag = ctAndTag.suffix(16)
        let box = try AES.GCM.SealedBox(nonce: nonce, ciphertext: ct, tag: tag)
        let aad = Data("pcpr-e2e-resp:\(agentId)".utf8)
        let pt = try AES.GCM.open(box, using: respKey, authenticating: aad)
        guard let inner = try JSONSerialization.jsonObject(with: pt) as? [String: Any] else {
            throw RemoteError.serverError("Invalid E2E JSON response")
        }
        if (inner["ok"] as? Bool) == false {
            let msg = (inner["message"] as? String) ?? "PC operation failed"
            throw RemoteError.serverError(msg)
        }
        return (inner["data"] as? [String: Any]) ?? inner
    }

    private func maybeDiscoverRelayE2EKey(profile: DeviceProfile) async {
        guard profile.e2ePublicKey.isEmpty, profile.isRelayMultiPcPath, !probedRelayE2eProfiles.contains(profile.id) else {
            return
        }
        probedRelayE2eProfiles.insert(profile.id)
        guard let e2eUrl = try? prepareEndpoint(profile: profile, path: "/api/e2e") else { return }
        var req = URLRequest(url: e2eUrl)
        req.httpMethod = "GET"
        if !profile.deviceToken.isEmpty {
            req.setValue("Bearer \(profile.deviceToken)", forHTTPHeaderField: "Authorization")
        } else if let cookie = cookiesByProfile[profile.id], !cookie.isEmpty {
            req.setValue(cookie, forHTTPHeaderField: "Cookie")
        }
        if let (data, resp) = try? await session.data(for: req),
           let http = resp as? HTTPURLResponse,
           http.statusCode == 200,
           let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
           let pub = (obj["e2e_pub"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
           !pub.isEmpty,
           let raw = Data(base64Encoded: pub), raw.count == 65,
           let idx = profiles.firstIndex(where: { $0.id == profile.id })
        {
            profiles[idx].e2ePublicKey = pub
            persistProfiles()
        }
    }

    @discardableResult
    func callAction(profile: DeviceProfile, payload: [String: Any]) async throws -> [String: Any] {
        var current = profiles.first(where: { $0.id == profile.id }) ?? profile
        let url = try prepareEndpoint(profile: current, path: "/api/v2")

        if !current.deviceToken.isEmpty {
            await maybeDiscoverRelayE2EKey(profile: current)
            current = profiles.first(where: { $0.id == profile.id }) ?? current
            let agentId = current.relayAgentId
            var respKey: SymmetricKey?
            let wireObj: [String: Any]
            if !current.e2ePublicKey.isEmpty {
                let (env, rk) = try Self.sealRelayE2E(payload: payload, agentPubB64: current.e2ePublicKey, agentId: agentId)
                wireObj = env
                respKey = rk
            } else {
                wireObj = payload
            }
            let bodyData = try JSONSerialization.data(withJSONObject: wireObj)

            var req = URLRequest(url: url)
            req.httpMethod = "POST"
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
            req.setValue("Bearer \(current.deviceToken)", forHTTPHeaderField: "Authorization")
            req.httpBody = bodyData

            let (data, resp) = try await session.data(for: req)
            guard let http = resp as? HTTPURLResponse else {
                throw RemoteError.serverError("Connection failed")
            }
            if http.statusCode == 401 {
                if let idx = profiles.firstIndex(where: { $0.id == current.id }) {
                    profiles[idx].deviceToken = ""
                    persistProfiles()
                }
                cookiesByProfile.removeValue(forKey: current.id)
                throw RemoteError.authFailed("Device access was revoked on PC. Re-scan QR or enter PIN.")
            }
            let obj = (try? JSONSerialization.jsonObject(with: data) as? [String: Any]) ?? [:]
            if !(200...299).contains(http.statusCode) {
                let msg = (obj["message"] as? String) ?? (obj["error"] as? String) ?? "HTTP \(http.statusCode)"
                throw RemoteError.serverError(msg)
            }
            if let rk = respKey, (obj["e2e"] as? String) == Self.e2eSuite {
                return try Self.openRelayE2E(envelope: obj, respKey: rk, agentId: agentId)
            }
            return obj
        }

        for attempt in 0..<2 {
            let cookie: String
            if let existing = cookiesByProfile[current.id], attempt == 0 {
                cookie = existing
            } else {
                cookie = try await login(profile: current)
                current = profiles.first(where: { $0.id == profile.id }) ?? current
            }
            await maybeDiscoverRelayE2EKey(profile: current)
            current = profiles.first(where: { $0.id == profile.id }) ?? current

            let agentId = current.relayAgentId
            var respKey: SymmetricKey?
            let wireObj: [String: Any]
            if !current.e2ePublicKey.isEmpty {
                let (env, rk) = try Self.sealRelayE2E(payload: payload, agentPubB64: current.e2ePublicKey, agentId: agentId)
                wireObj = env
                respKey = rk
            } else {
                wireObj = payload
            }
            let bodyData = try JSONSerialization.data(withJSONObject: wireObj)

            var req = URLRequest(url: url)
            req.httpMethod = "POST"
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
            if !cookie.isEmpty {
                req.setValue(cookie, forHTTPHeaderField: "Cookie")
            }
            req.httpBody = bodyData

            let (data, resp) = try await session.data(for: req)
            guard let http = resp as? HTTPURLResponse else {
                throw RemoteError.serverError("Connection failed")
            }
            if http.statusCode == 401 && attempt == 0 {
                cookiesByProfile.removeValue(forKey: current.id)
                continue
            }
            let obj = (try? JSONSerialization.jsonObject(with: data) as? [String: Any]) ?? [:]
            if !(200...299).contains(http.statusCode) {
                let msg = (obj["message"] as? String) ?? (obj["error"] as? String) ?? "HTTP \(http.statusCode)"
                throw RemoteError.serverError(msg)
            }
            if let rk = respKey, (obj["e2e"] as? String) == Self.e2eSuite {
                return try Self.openRelayE2E(envelope: obj, respKey: rk, agentId: agentId)
            }
            return obj
        }
        throw RemoteError.authFailed("Session expired")
    }

    func performCommand(_ payload: [String: Any], successNote: String? = nil) {
        guard let profile = activeProfile else { return }
        Task {
            do {
                let res = try await callAction(profile: profile, payload: payload)
                if let msg = successNote ?? (res["message"] as? String), !msg.isEmpty {
                    setBanner(msg)
                }
                if payload["action"] as? String != "touchpad" {
                    await refreshStatus()
                }
            } catch {
                setBanner(error.localizedDescription, isError: true)
            }
        }
    }

    func refreshStatus() async {
        guard let profile = activeProfile else { return }
        do {
            let res = try await callAction(profile: profile, payload: ["action": "status"])
            statusData = res
            if let mac = res["mac"] as? String, !mac.isEmpty, profile.mac != mac,
               let idx = profiles.firstIndex(where: { $0.id == profile.id })
            {
                profiles[idx].mac = mac
                persistProfiles()
            }
            setBanner("Connected to \(profile.name)")
            await refreshUnlockStatus()
        } catch {
            setBanner(error.localizedDescription, isError: true)
        }
    }

    func refreshUnlockStatus() async {
        guard let profile = activeProfile else { return }
        if let res = try? await callAction(profile: profile, payload: ["action": "unlock.status"]) {
            unlockStatusData = res
        }
    }

    func refreshNote() async {
        guard let profile = activeProfile else { return }
        if let res = try? await callAction(profile: profile, payload: ["action": "note.get"]) {
            sharedNoteText = (res["text"] as? String) ?? ""
        }
    }

    func saveNote() {
        performCommand(["action": "note.set", "text": sharedNoteText], successNote: "Shared note saved on PC")
    }

    func openPcSharedFolder() {
        performCommand(["action": "files.open_folder"], successNote: "Opened shared folder on PC")
    }

    func cancelActiveTransfer() {
        activeTransferTask?.cancel()
        activeTransferTask = nil
        downloadingFileName = nil
        activeTransferName = nil
        activeTransferProgress = 0
        activeTransferDetail = ""
        setBanner("File transfer cancelled")
    }

    func downloadFile(name: String) {
        guard let profile = activeProfile, activeTransferTask == nil else { return }
        downloadingFileName = name
        activeTransferName = "↓ \(name)"
        activeTransferProgress = 0
        activeTransferDetail = "Starting…"

        activeTransferTask = Task {
            defer {
                downloadingFileName = nil
                activeTransferName = nil
                activeTransferProgress = 0
                activeTransferDetail = ""
                activeTransferTask = nil
            }
            let cleanName = name
                .replacingOccurrences(of: "/", with: "_")
                .replacingOccurrences(of: "\\", with: "_")
            let dest = FileManager.default.temporaryDirectory.appendingPathComponent(cleanName.isEmpty ? "download.bin" : cleanName)
            try? FileManager.default.removeItem(at: dest)

            do {
                var current = profiles.first(where: { $0.id == profile.id }) ?? profile
                if current.deviceToken.isEmpty && cookiesByProfile[current.id] == nil {
                    _ = try await login(profile: current)
                    current = profiles.first(where: { $0.id == profile.id }) ?? current
                }
                let encName = name.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? name
                let url = try prepareEndpoint(profile: current, path: "/api/files/download?name=\(encName)")
                var req = URLRequest(url: url)
                req.httpMethod = "GET"
                if !current.deviceToken.isEmpty {
                    req.setValue("Bearer \(current.deviceToken)", forHTTPHeaderField: "Authorization")
                } else if let cookie = cookiesByProfile[current.id], !cookie.isEmpty {
                    req.setValue(cookie, forHTTPHeaderField: "Cookie")
                }

                let (bytes, resp) = try await streamSession.bytes(for: req)
                guard let http = resp as? HTTPURLResponse else {
                    throw RemoteError.serverError("Connection failed")
                }
                if http.statusCode == 404 && http.value(forHTTPHeaderField: "X-PCPR-Stream") == nil {
                    // Fallback to legacy JSON/Base64 files.get on Relay v1
                    let res = try await callAction(profile: current, payload: ["action": "files.get", "name": name])
                    guard let b64 = res["data"] as? String, let fileData = Data(base64Encoded: b64) else {
                        throw RemoteError.serverError("Invalid file payload")
                    }
                    try fileData.write(to: dest, options: .atomic)
                    downloadedFileItem = DownloadedFileItem(url: dest)
                    setBanner("Downloaded \(cleanName)")
                    return
                }
                if http.statusCode == 401 {
                    throw RemoteError.authFailed("Not authenticated")
                }
                if !(200...299).contains(http.statusCode) {
                    throw RemoteError.serverError("Download failed (HTTP \(http.statusCode))")
                }

                let total = resp.expectedContentLength
                FileManager.default.createFile(atPath: dest.path, contents: nil)
                let handle = try FileHandle(forWritingTo: dest)
                defer { try? handle.close() }

                var chunk = Data()
                chunk.reserveCapacity(65536)
                var received: Int64 = 0
                var lastUiUpdate = Date.distantPast

                for try await b in bytes {
                    try Task.checkCancellation()
                    chunk.append(b)
                    if chunk.count >= 65536 {
                        try handle.write(contentsOf: chunk)
                        received += Int64(chunk.count)
                        chunk.removeAll(keepingCapacity: true)
                        let now = Date()
                        if now.timeIntervalSince(lastUiUpdate) >= 0.08 {
                            lastUiUpdate = now
                            if total > 0 {
                                activeTransferProgress = min(1.0, Double(received) / Double(total))
                                activeTransferDetail = "\(ByteCountFormatter.string(fromByteCount: received, countStyle: .file)) / \(ByteCountFormatter.string(fromByteCount: total, countStyle: .file))"
                            } else {
                                activeTransferDetail = ByteCountFormatter.string(fromByteCount: received, countStyle: .file)
                            }
                        }
                    }
                }
                if !chunk.isEmpty {
                    try handle.write(contentsOf: chunk)
                    received += Int64(chunk.count)
                }
                try handle.close()
                downloadedFileItem = DownloadedFileItem(url: dest)
                setBanner("Downloaded \(cleanName) (\(ByteCountFormatter.string(fromByteCount: received, countStyle: .file)))")
            } catch is CancellationError {
                try? FileManager.default.removeItem(at: dest)
            } catch {
                try? FileManager.default.removeItem(at: dest)
                if !Task.isCancelled {
                    setBanner(error.localizedDescription, isError: true)
                }
            }
        }
    }

    func refreshFiles() async {
        guard let profile = activeProfile, canRefreshFiles else { return }
        sharedFilesByProfile[profile.id] = .loading
        let state: SharedFilesState
        do {
            let res = try await callAction(profile: profile, payload: ["action": "files.list"])
            let items = (res["files"] as? [[String: Any]]) ?? []
            state = .loaded(items.compactMap { row in
                guard let name = row["name"] as? String else { return nil }
                let size = (row["size"] as? NSNumber)?.int64Value ?? 0
                return SharedFileEntry(name: name, size: size)
            })
        } catch {
            state = Task.isCancelled ? .idle : .failed(error.localizedDescription)
        }
        guard profiles.contains(where: {
            $0.id == profile.id && $0.baseURL == profile.baseURL
        }) else { return }
        sharedFilesByProfile[profile.id] = state
    }

    func uploadFile(url: URL) {
        guard let profile = activeProfile, activeTransferTask == nil else { return }
        let fileName = url.lastPathComponent
        activeTransferName = "↑ \(fileName)"
        activeTransferProgress = 0
        activeTransferDetail = "Preparing…"

        activeTransferTask = Task {
            let needsStop = url.startAccessingSecurityScopedResource()
            defer {
                if needsStop { url.stopAccessingSecurityScopedResource() }
                activeTransferName = nil
                activeTransferProgress = 0
                activeTransferDetail = ""
                activeTransferTask = nil
            }
            let stagingURL = FileManager.default.temporaryDirectory.appendingPathComponent("upload-\(UUID().uuidString).tmp")
            defer { try? FileManager.default.removeItem(at: stagingURL) }

            do {
                try FileManager.default.copyItem(at: url, to: stagingURL)
                let fileSize = (try? stagingURL.resourceValues(forKeys: [.fileSizeKey]).fileSize).map(Int64.init) ?? 0
                var current = profiles.first(where: { $0.id == profile.id }) ?? profile
                if current.deviceToken.isEmpty && cookiesByProfile[current.id] == nil {
                    _ = try await login(profile: current)
                    current = profiles.first(where: { $0.id == profile.id }) ?? current
                }
                let encName = fileName.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? fileName
                let uploadEndpoint = try prepareEndpoint(profile: current, path: "/api/files/upload?name=\(encName)")
                var req = URLRequest(url: uploadEndpoint)
                req.httpMethod = "POST"
                req.setValue("application/octet-stream", forHTTPHeaderField: "Content-Type")
                req.setValue(encName, forHTTPHeaderField: "X-File-Name")
                if fileSize >= 0 {
                    req.setValue(String(fileSize), forHTTPHeaderField: "Content-Length")
                }
                if !current.deviceToken.isEmpty {
                    req.setValue("Bearer \(current.deviceToken)", forHTTPHeaderField: "Authorization")
                } else if let cookie = cookiesByProfile[current.id], !cookie.isEmpty {
                    req.setValue(cookie, forHTTPHeaderField: "Cookie")
                }

                let (data, http) = try await performStreamingUploadTask(request: req, fileURL: stagingURL, totalBytes: fileSize)
                if http.statusCode == 404 && http.value(forHTTPHeaderField: "X-PCPR-Stream") == nil {
                    guard fileSize <= 8 * 1024 * 1024 else {
                        throw RemoteError.serverError("Relay v1 limits uploads to 8 MiB.")
                    }
                    let rawData = try Data(contentsOf: stagingURL)
                    let res = try await callAction(profile: current, payload: [
                        "action": "files.put",
                        "name": fileName,
                        "data": rawData.base64EncodedString(),
                    ])
                    setBanner((res["message"] as? String) ?? "Uploaded \(fileName)")
                    await refreshFiles()
                    return
                }
                if !(200...299).contains(http.statusCode) {
                    let msg = ((try? JSONSerialization.jsonObject(with: data)) as? [String: Any])?["message"] as? String
                    throw RemoteError.serverError(msg ?? "Upload failed (HTTP \(http.statusCode))")
                }
                setBanner("Uploaded \(fileName)")
                await refreshFiles()
            } catch is CancellationError {
                return
            } catch {
                if !Task.isCancelled {
                    setBanner(error.localizedDescription, isError: true)
                }
            }
        }
    }

    private func performStreamingUploadTask(request: URLRequest, fileURL: URL, totalBytes: Int64) async throws -> (Data, HTTPURLResponse) {
        final class TaskBox: @unchecked Sendable {
            var task: URLSessionUploadTask?
            var observation: NSKeyValueObservation?
        }
        let box = TaskBox()
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { continuation in
                let uploadTask = streamSession.uploadTask(with: request, fromFile: fileURL) { data, resp, err in
                    box.observation?.invalidate()
                    box.observation = nil
                    if let urlErr = err as? URLError, urlErr.code == .cancelled {
                        continuation.resume(throwing: CancellationError())
                        return
                    }
                    if let err {
                        continuation.resume(throwing: err)
                        return
                    }
                    guard let http = resp as? HTTPURLResponse else {
                        continuation.resume(throwing: RemoteError.serverError("No HTTP response"))
                        return
                    }
                    continuation.resume(returning: (data ?? Data(), http))
                }
                box.task = uploadTask
                box.observation = uploadTask.progress.observe(\.fractionCompleted, options: [.new]) { [weak self] prog, _ in
                    let frac = prog.fractionCompleted
                    let done = Int64(Double(max(0, totalBytes)) * frac)
                    Task { @MainActor [weak self] in
                        guard let self, self.activeTransferName != nil else { return }
                        self.activeTransferProgress = min(1.0, max(0.0, frac))
                        if totalBytes > 0 {
                            self.activeTransferDetail = "\(ByteCountFormatter.string(fromByteCount: done, countStyle: .file)) / \(ByteCountFormatter.string(fromByteCount: totalBytes, countStyle: .file))"
                        }
                    }
                }
                uploadTask.resume()
            }
        } onCancel: {
            box.observation?.invalidate()
            box.task?.cancel()
        }
    }

    func refreshCustomButtons() async {
        guard let profile = activeProfile else { return }
        if let res = try? await callAction(profile: profile, payload: ["action": "deck.custom_list"]),
           let raw = res["buttons"] as? [[String: Any]]
        {
            customButtons = raw.map { item in
                [
                    "id": String(describing: item["id"] ?? ""),
                    "label": String(describing: item["label"] ?? ""),
                    "icon": String(describing: item["icon"] ?? "bolt"),
                    "kind": String(describing: item["kind"] ?? "hotkey"),
                    "target": String(describing: item["target"] ?? ""),
                ]
            }
        }
    }

    func saveCustomButton(id: String, label: String, kind: String, target: String) {
        guard let profile = activeProfile else { return }
        var btn: [String: Any] = ["label": label.trimmingCharacters(in: .whitespaces), "kind": kind, "target": target.trimmingCharacters(in: .whitespaces)]
        if !id.isEmpty { btn["id"] = id }
        Task {
            do {
                _ = try await callAction(profile: profile, payload: ["action": "deck.custom_save", "button": btn])
                await refreshCustomButtons()
                setBanner("Saved button: \(label)")
            } catch {
                setBanner(error.localizedDescription, isError: true)
            }
        }
    }

    func deleteCustomButton(id: String) {
        guard let profile = activeProfile else { return }
        Task {
            do {
                _ = try await callAction(profile: profile, payload: ["action": "deck.custom_delete", "id": id])
                await refreshCustomButtons()
                setBanner("Deleted button")
            } catch {
                setBanner(error.localizedDescription, isError: true)
            }
        }
    }

    func refreshVerifiedScripts() async {
        guard let profile = activeProfile else { return }
        if let res = try? await callAction(profile: profile, payload: ["action": "scripts.list"]),
           let raw = res["scripts"] as? [[String: Any]]
        {
            verifiedScripts = raw
        }
    }

    func runVerifiedScript(id: String, name: String) async -> String {
        guard let profile = activeProfile else { return "No active PC" }
        do {
            let res = try await callAction(profile: profile, payload: ["action": "scripts.run", "id": id, "confirmed": true])
            let out = (res["stdout"] as? String) ?? ""
            let err = (res["stderr"] as? String) ?? ""
            setBanner("Ran \(name)")
            await refreshAuditEvents()
            return out.isEmpty ? (err.isEmpty ? "Done" : err) : out
        } catch {
            setBanner(error.localizedDescription, isError: true)
            return error.localizedDescription
        }
    }

    func refreshAuditEvents() async {
        guard let profile = activeProfile else { return }
        if let res = try? await callAction(profile: profile, payload: ["action": "audit.list", "limit": 30]),
           let raw = res["events"] as? [[String: Any]]
        {
            auditEvents = raw
        }
    }

    func clearAuditEvents() {
        guard let profile = activeProfile else { return }
        Task {
            _ = try? await callAction(profile: profile, payload: ["action": "audit.clear"])
            auditEvents = []
            setBanner("Audit log cleared")
        }
    }

    func setMonitorProfile(_ layout: String) {
        performCommand(["action": "display.set_profile", "profile": layout], successNote: "Monitor: \(layout)")
    }

    func toggleNightLight() {
        nightLightOn.toggle()
        performCommand(["action": "display.night_light", "enabled": nightLightOn, "warmth": 65], successNote: nightLightOn ? "Night Light ON" : "Night Light OFF")
    }

    func sendLaserPointer(active: Bool, nx: Double, ny: Double, monitor: Int = 0) {
        guard let profile = activeProfile else { return }
        Task {
            _ = try? await callAction(profile: profile, payload: [
                "action": "presenter.laser",
                "active": active,
                "nx": nx,
                "ny": ny,
                "monitor": monitor,
            ])
        }
    }

    func arriveHome(profile: DeviceProfile, onReadyToUnlock: @escaping () -> Void) {
        wakePc(profile)
        Task {
            for _ in 0..<12 {
                try? await Task.sleep(nanoseconds: 2_000_000_000)
                if wolWakeSucceeded {
                    onReadyToUnlock()
                    return
                }
                if !wolWakeActive { break }
            }
        }
    }

    func togglePcAudioStream() {
        if isAudioStreaming {
            pcAudioTask?.cancel()
            pcAudioTask = nil
            pcAudioPlayerNode?.stop()
            pcAudioEngine?.stop()
            pcAudioPlayerNode = nil
            pcAudioEngine = nil
            isAudioStreaming = false
            setBanner("PC audio stopped")
            return
        }
        guard let profile = activeProfile else { return }
        isAudioStreaming = true
        pcAudioTask = Task {
            defer {
                isAudioStreaming = false
                pcAudioPlayerNode?.stop()
                pcAudioEngine?.stop()
                pcAudioPlayerNode = nil
                pcAudioEngine = nil
            }
            do {
                var current = profiles.first(where: { $0.id == profile.id }) ?? profile
                if current.deviceToken.isEmpty && cookiesByProfile[current.id] == nil {
                    _ = try await login(profile: current)
                    current = profiles.first(where: { $0.id == current.id }) ?? current
                }
                let url = try prepareEndpoint(profile: current, path: "/api/audio/stream?rate=24000&channels=1")
                var req = URLRequest(url: url)
                req.httpMethod = "GET"
                if !current.deviceToken.isEmpty {
                    req.setValue("Bearer \(current.deviceToken)", forHTTPHeaderField: "Authorization")
                } else if let cookie = cookiesByProfile[current.id], !cookie.isEmpty {
                    req.setValue(cookie, forHTTPHeaderField: "Cookie")
                }
                let (bytes, resp) = try await streamSession.bytes(for: req)
                guard let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode) else {
                    throw RemoteError.serverError("Audio stream unavailable")
                }
                let engine = AVAudioEngine()
                let player = AVAudioPlayerNode()
                let pcmFmt = AVAudioFormat(commonFormat: .pcmFormatFloat32, sampleRate: 24000, channels: 1, interleaved: false)!
                engine.attach(player)
                engine.connect(player, to: engine.mainMixerNode, format: pcmFmt)
                try AVAudioSession.sharedInstance().setCategory(.playback, mode: .default)
                try AVAudioSession.sharedInstance().setActive(true)
                try engine.start()
                player.play()
                pcAudioEngine = engine
                pcAudioPlayerNode = player
                setBanner("Playing PC audio")

                var headerSkipped = 0
                var pending = Data()
                for try await b in bytes {
                    try Task.checkCancellation()
                    if headerSkipped < 44 { headerSkipped += 1; continue }
                    pending.append(b)
                    if pending.count >= 4800 {
                        let frames = AVAudioFrameCount(pending.count / 2)
                        if let buf = AVAudioPCMBuffer(pcmFormat: pcmFmt, frameCapacity: frames),
                           let dst = buf.floatChannelData?[0]
                        {
                            buf.frameLength = frames
                            pending.withUnsafeBytes { raw in
                                let i16 = raw.bindMemory(to: Int16.self)
                                for i in 0..<Int(frames) {
                                    dst[i] = Float(i16[i]) / 32768.0
                                }
                            }
                            player.scheduleBuffer(buf, completionHandler: nil)
                        }
                        pending.removeAll(keepingCapacity: true)
                    }
                }
            } catch is CancellationError {
                return
            } catch {
                if !Task.isCancelled { setBanner(error.localizedDescription, isError: true) }
            }
        }
    }

    func togglePhoneMicStream() {
        if isMicStreaming {
            micEngine?.inputNode.removeTap(onBus: 0)
            micEngine?.stop()
            micEngine = nil
            isMicStreaming = false
            performCommand(["action": "audio.mic_stop"], successNote: "Mic stopped")
            return
        }
        guard let profile = activeProfile else { return }
        do {
            try AVAudioSession.sharedInstance().setCategory(.playAndRecord, mode: .voiceChat, options: [.defaultToSpeaker])
            try AVAudioSession.sharedInstance().setActive(true)
            let engine = AVAudioEngine()
            let input = engine.inputNode
            let srcFmt = input.outputFormat(forBus: 0)
            guard let targetFmt = AVAudioFormat(commonFormat: .pcmFormatInt16, sampleRate: 16000, channels: 1, interleaved: true),
                  let converter = AVAudioConverter(from: srcFmt, to: targetFmt)
            else {
                setBanner("Mic converter unavailable", isError: true)
                return
            }
            input.installTap(onBus: 0, bufferSize: 2048, format: srcFmt) { [weak self] buffer, _ in
                guard let self else { return }
                let outCap = AVAudioFrameCount(max(512.0, Double(buffer.frameLength) * (16000.0 / max(1.0, srcFmt.sampleRate))))
                guard let outBuf = AVAudioPCMBuffer(pcmFormat: targetFmt, frameCapacity: outCap) else { return }
                var provided = false
                var convErr: NSError?
                converter.convert(to: outBuf, error: &convErr) { _, status in
                    if provided { status.pointee = .noDataNow; return nil }
                    provided = true
                    status.pointee = .haveData
                    return buffer
                }
                guard outBuf.frameLength > 0, let ptr = outBuf.int16ChannelData?[0] else { return }
                let data = Data(bytes: ptr, count: Int(outBuf.frameLength) * 2)
                let b64 = data.base64EncodedString()
                Task { @MainActor [weak self] in
                    _ = try? await self?.callAction(profile: profile, payload: [
                        "action": "audio.mic_chunk",
                        "rate": 16000,
                        "channels": 1,
                        "pcm_b64": b64,
                    ])
                }
            }
            try engine.start()
            micEngine = engine
            isMicStreaming = true
            setBanner("Streaming mic to PC")
        } catch {
            setBanner(error.localizedDescription, isError: true)
        }
    }

    func refreshProcesses() async {
        guard let profile = activeProfile else { return }
        if let res = try? await callAction(profile: profile, payload: ["action": "processes.list"]),
           let raw = res["processes"] as? [[String: Any]]
        {
            processes = raw
        }
    }

    func refreshAudio() async {
        guard let profile = activeProfile else { return }
        if let res = try? await callAction(profile: profile, payload: ["action": "audio.list"]) {
            audioDevices = (res["devices"] as? [[String: Any]]) ?? []
            audioSessions = (res["sessions"] as? [[String: Any]]) ?? []
        }
    }

    func refreshBrightness() async {
        guard let profile = activeProfile else { return }
        if let res = try? await callAction(profile: profile, payload: ["action": "display.status"]) {
            let sup = (res["supported"] as? Bool) ?? false
            brightnessSupported = sup
            if let b = (res["brightness"] as? NSNumber)?.doubleValue {
                brightnessPercent = b
            }
        }
    }

    func streamScreenMjpg(
        profile: DeviceProfile,
        monitor: Int,
        fps: Int = 8,
        quality: Int = 58,
        maxWidth: Int = 960,
        onMonitors: @escaping ([[String: Any]]) -> Void,
        onFrame: @escaping (UIImage) -> Void
    ) async throws {
        var current = profiles.first(where: { $0.id == profile.id }) ?? profile
        if current.deviceToken.isEmpty && cookiesByProfile[current.id] == nil {
            _ = try await login(profile: current)
            current = profiles.first(where: { $0.id == profile.id }) ?? current
        }
        let url = try prepareEndpoint(
            profile: current,
            path: "/api/screen.mjpg?monitor=\(monitor)&fps=\(fps)&q=\(quality)&w=\(maxWidth)"
        )
        var req = URLRequest(url: url)
        req.httpMethod = "GET"
        if !current.deviceToken.isEmpty {
            req.setValue("Bearer \(current.deviceToken)", forHTTPHeaderField: "Authorization")
        } else if let cookie = cookiesByProfile[current.id], !cookie.isEmpty {
            req.setValue(cookie, forHTTPHeaderField: "Cookie")
        }

        let (bytes, resp) = try await streamSession.bytes(for: req)
        guard let http = resp as? HTTPURLResponse else {
            throw RemoteError.serverError("Connection failed")
        }
        if http.statusCode == 401 {
            if !current.deviceToken.isEmpty {
                if let idx = profiles.firstIndex(where: { $0.id == current.id }) {
                    profiles[idx].deviceToken = ""
                    persistProfiles()
                }
                cookiesByProfile.removeValue(forKey: current.id)
                throw RemoteError.authFailed("Device access was revoked on PC. Re-scan QR or enter PIN.")
            }
            cookiesByProfile.removeValue(forKey: current.id)
            throw RemoteError.authFailed("Session expired")
        }
        if http.statusCode == 404 {
            throw RemoteError.mjpgUnsupported
        }
        if !(200...299).contains(http.statusCode) {
            let msg = http.statusCode == 409 ? "Screen stream requires an unlocked session" : "HTTP \(http.statusCode)"
            throw RemoteError.serverError(msg)
        }
        if let monsRaw = http.value(forHTTPHeaderField: "X-Monitors")?.data(using: .utf8),
           let mons = try? JSONSerialization.jsonObject(with: monsRaw) as? [[String: Any]],
           !mons.isEmpty
        {
            onMonitors(mons)
        }

        var iterator = bytes.makeAsyncIterator()
        while !Task.isCancelled {
            var contentLength = -1
            var sawHeader = false
            while !Task.isCancelled {
                var lineBytes: [UInt8] = []
                var gotByte = false
                while let b = try await iterator.next() {
                    gotByte = true
                    if b == 0x0A { break }
                    if b != 0x0D && lineBytes.count < 512 {
                        lineBytes.append(b)
                    }
                }
                if !gotByte { return }
                if lineBytes.isEmpty {
                    if sawHeader { break }
                    continue
                }
                sawHeader = true
                if let line = String(bytes: lineBytes, encoding: .ascii),
                   line.lowercased().hasPrefix("content-length:")
                {
                    let valStr = line.dropFirst(15).trimmingCharacters(in: .whitespaces)
                    contentLength = Int(valStr) ?? -1
                }
            }
            if Task.isCancelled || contentLength <= 0 || contentLength > 8 * 1024 * 1024 { return }

            var frameData = Data()
            frameData.reserveCapacity(contentLength)
            for _ in 0..<contentLength {
                guard let b = try await iterator.next() else { return }
                frameData.append(b)
            }
            if Task.isCancelled { return }
            if let img = UIImage(data: frameData) {
                onFrame(img)
            }
        }
    }

    func sendTouchpad(op: String, dx: Int = 0, dy: Int = 0, button: String = "left") {
        guard let profile = activeProfile else { return }
        Task {
            _ = try? await callAction(profile: profile, payload: [
                "action": "touchpad",
                "op": op,
                "dx": dx,
                "dy": dy,
                "button": button,
            ])
        }
    }

    func dismissWakeBanner() {
        wolWakeTask?.cancel()
        wolWakeTask = nil
        wolWakeActive = false
        wolWakeStatus = ""
        wolWakeDiag = ""
    }

    private func pingHealth(profile: DeviceProfile) async -> Bool {
        guard let url = try? prepareEndpoint(profile: profile, path: "/health") else { return false }
        var req = URLRequest(url: url)
        req.httpMethod = "GET"
        req.timeoutInterval = 1.3
        if let (_, resp) = try? await session.data(for: req),
           let http = resp as? HTTPURLResponse,
           (200...299).contains(http.statusCode)
        {
            return true
        }
        return false
    }

    func wakePc(_ profile: DeviceProfile) {
        wolWakeTask?.cancel()
        let mac = profile.mac.isEmpty ? (statusData["mac"] as? String ?? "") : profile.mac
        let hexOnly = mac.filter { $0.isHexDigit }
        wolWakeSucceeded = false
        wolWakeElapsed = 0

        guard hexOnly.count == 12 else {
            wolWakeActive = false
            wolWakeStatus = "MAC address is missing"
            wolWakeDiag = "Connect to your PC once while it is awake so its MAC address is saved automatically, or copy MAC from Desktop Control Center."
            setBanner("MAC address required for Wake-on-LAN", isError: true)
            return
        }

        wolWakeActive = true
        wolWakeStatus = "Magic Packet sent — waiting for PC..."
        wolWakeDiag = ""
        setBanner("Wake-on-LAN packet sent")

        wolWakeTask = Task {
            Task.detached {
                Self.sendMagicPacket(macString: mac, hostHint: profile.host)
            }
            _ = try? await callAction(profile: profile, payload: ["action": "wol.wake", "mac": mac])

            let start = Date()
            let maxWait = 24
            var woke = false
            while !Task.isCancelled {
                let elapsed = Int(Date().timeIntervalSince(start))
                wolWakeElapsed = min(maxWait, max(0, elapsed))
                if elapsed >= maxWait { break }
                if await pingHealth(profile: profile) {
                    woke = true
                    break
                }
                try? await Task.sleep(nanoseconds: 1_500_000_000)
            }
            if Task.isCancelled { return }
            wolWakeActive = false
            if woke {
                wolWakeSucceeded = true
                wolWakeStatus = "PC is awake and online!"
                wolWakeDiag = ""
                setBanner("\(profile.name) is awake!")
                await refreshStatus()
            } else {
                wolWakeSucceeded = false
                wolWakeStatus = "PC did not respond within 24s"
                wolWakeDiag = "Check: 1) Same Wi-Fi subnet (no Guest VLAN); 2) Wake-on-LAN / PCI-E Wake enabled in BIOS & NIC settings; 3) Some PCs only wake from Sleep or require Windows Fast Startup off."
                setBanner("PC has not responded yet", isError: true)
            }
        }
    }

    func scanLAN() {
        isScanning = true
        discoveredPCs = []
        Task {
            async let udpTask: [DiscoveredPC] = Task.detached {
                Self.discoverLocalPCs(timeoutMs: 1800)
            }.value
            async let mdnsTask: [DiscoveredPC] = Self.discoverBonjourPCs(timeoutMs: 1700)
            let (udpFound, mdnsFound) = await (udpTask, mdnsTask)
            var merged: [String: DiscoveredPC] = [:]
            for pc in udpFound { merged[pc.id] = pc }
            for pc in mdnsFound { merged[pc.id] = pc }
            self.discoveredPCs = Array(merged.values).sorted {
                $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending
            }
            self.isScanning = false
        }
    }

    nonisolated private static func discoverBonjourPCs(timeoutMs: Int) async -> [DiscoveredPC] {
        final class BrowserBox: @unchecked Sendable {
            let lock = NSLock()
            var items: [String: DiscoveredPC] = [:]
            var browser: NWBrowser?
        }
        let box = BrowserBox()
        let params = NWParameters.tcp
        params.includePeerToPeer = true
        let browser = NWBrowser(
            for: .bonjourWithTXTRecord(type: "_pcphoneremote._tcp", domain: "local."),
            using: params
        )
        box.browser = browser
        browser.browseResultsChangedHandler = { results, _ in
            var snapshot: [String: DiscoveredPC] = [:]
            for res in results {
                var txtDict: [String: String] = [:]
                if case let .bonjour(txtRecord) = res.metadata {
                    txtDict = txtRecord.dictionary
                }
                var serviceName = "PC"
                if case let .service(name, _, _, _) = res.endpoint {
                    serviceName = name
                }
                let host = (txtDict["host"] ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                let fallbackHost = host.isEmpty ? "\(serviceName).local" : host
                guard !fallbackHost.isEmpty, fallbackHost != "127.0.0.1" else { continue }
                let port = Int(txtDict["port"] ?? "") ?? 8765
                let displayName = (txtDict["name"]?.isEmpty == false ? txtDict["name"]! : serviceName)
                let mac = txtDict["mac"] ?? ""
                let osName = txtDict["os"] ?? "windows"
                let httpsVal = (txtDict["https"] == "1" || txtDict["https"]?.lowercased() == "true")
                let tlsFp = ProfileStore.normalizeFingerprint(txtDict["fp"] ?? "")
                let entry = DiscoveredPC(
                    name: displayName,
                    host: fallbackHost,
                    port: port,
                    mac: mac,
                    os: osName,
                    https: httpsVal,
                    tlsFingerprint: tlsFp
                )
                snapshot[entry.id] = entry
            }
            box.lock.lock()
            for (k, v) in snapshot { box.items[k] = v }
            box.lock.unlock()
        }
        let queue = DispatchQueue(label: "com.pcphoneremote.mdns")
        browser.start(queue: queue)
        try? await Task.sleep(nanoseconds: UInt64(max(500, timeoutMs)) * 1_000_000)
        browser.cancel()
        box.lock.lock()
        let out = Array(box.items.values)
        box.lock.unlock()
        return out
    }

    func handleIncomingURL(_ url: URL) {
        if let comp = URLComponents(url: url, resolvingAgainstBaseURL: false),
           comp.scheme == "pcphone",
           comp.host == "quick"
        {
            let op = comp.queryItems?.first(where: { $0.name == "op" })?.value ?? ""
            currentTab = 0
            switch op {
            case "lock":
                performCommand(["action": "command", "command": "lock"], successNote: "PC locked")
            case "sleep":
                performCommand(["action": "command", "command": "sleep"], successNote: "Sleep sent")
            case "mute":
                performCommand(["action": "media", "key": "mute"], successNote: "Mute toggled")
            case "play_pause":
                performCommand(["action": "media", "key": "play_pause"], successNote: "Play / Pause sent")
            case "screen_off":
                performCommand(["action": "display.off"], successNote: "Display turned off")
            case "wake":
                if let profile = activeProfile { wakePc(profile) }
            default:
                break
            }
            return
        }

        if let parsed = UnlockCrypto.parseEnrollCode(url.absoluteString) {
            if !parsed.host.isEmpty, !parsed.pin.isEmpty {
                if let idx = profiles.firstIndex(where: { $0.host == parsed.host && $0.port == parsed.port }) {
                    profiles[idx].pin = parsed.pin
                    profiles[idx].deviceToken = ""
                    if !parsed.tlsFingerprint.isEmpty {
                        profiles[idx].tlsFingerprint = parsed.tlsFingerprint
                    }
                    persistProfiles()
                } else {
                    addOrUpdateProfile(DeviceProfile(
                        name: parsed.pcName,
                        host: parsed.host,
                        port: parsed.port,
                        pin: parsed.pin,
                        tlsFingerprint: parsed.tlsFingerprint
                    ))
                }
            }
            pendingEnrollUri = parsed
            currentTab = 0
            return
        }

        if let comp = URLComponents(url: url, resolvingAgainstBaseURL: false),
           (comp.scheme == "pcphone" && comp.host == "add") || ((comp.scheme == "http" || comp.scheme == "https") && comp.path.hasPrefix("/app"))
        {
            let params = Dictionary(
                (comp.queryItems ?? []).map { ($0.name, $0.value ?? "") },
                uniquingKeysWith: { first, _ in first }
            )
            let rawHost = params["host"] ?? comp.host ?? ""
            let pin = params["pin"] ?? ""
            guard !rawHost.isEmpty, !pin.isEmpty else { return }
            let portVal = params["port"]?.isEmpty == false ? params["port"]! : "8765"
            let rawTlsFp = params["tls_fp"] ?? (comp.scheme == "pcphone" ? params["fp"] : nil) ?? ""
            let tlsFp = ProfileStore.normalizeFingerprint(rawTlsFp)
            let finalHost = (comp.scheme == "https" && !rawHost.hasPrefix("http"))
                ? "https://\(rawHost):\(portVal)"
                : rawHost
            addOrUpdateProfile(DeviceProfile(
                name: params["name"]?.isEmpty == false ? params["name"]! : "PC",
                host: finalHost,
                port: portVal,
                pin: pin,
                mac: params["mac"] ?? "",
                tlsFingerprint: tlsFp,
                e2ePublicKey: params["e2e_pub"] ?? ""
            ))
            currentTab = 0
            Task { await refreshStatus() }
        }
    }

    // MARK: - POSIX UDP LAN Discovery + /api/discover fallback
    nonisolated private static func localIPv4Interfaces() -> [(ip: String, broadcast: String)] {
        var out: [(String, String)] = []
        var ifaddrPtr: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&ifaddrPtr) == 0, let first = ifaddrPtr else { return out }
        defer { freeifaddrs(ifaddrPtr) }

        var ptr: UnsafeMutablePointer<ifaddrs>? = first
        while let cur = ptr {
            defer { ptr = cur.pointee.ifa_next }
            guard let addr = cur.pointee.ifa_addr, addr.pointee.sa_family == UInt8(AF_INET) else { continue }
            let flags = Int32(cur.pointee.ifa_flags)
            guard (flags & IFF_UP) != 0, (flags & IFF_LOOPBACK) == 0 else { continue }

            var hostBuf = [CChar](repeating: 0, count: Int(NI_MAXHOST))
            getnameinfo(addr, socklen_t(addr.pointee.sa_len), &hostBuf, socklen_t(hostBuf.count), nil, 0, NI_NUMERICHOST)
            let ip = String(cString: hostBuf)
            var bcast = "255.255.255.255"
            if let dst = cur.pointee.ifa_dstaddr, dst.pointee.sa_family == UInt8(AF_INET) {
                var bcastBuf = [CChar](repeating: 0, count: Int(NI_MAXHOST))
                getnameinfo(dst, socklen_t(dst.pointee.sa_len), &bcastBuf, socklen_t(bcastBuf.count), nil, 0, NI_NUMERICHOST)
                let candidate = String(cString: bcastBuf)
                if !candidate.isEmpty { bcast = candidate }
            }
            out.append((ip, bcast))
        }
        return out
    }

    nonisolated private static func discoverLocalPCs(timeoutMs: Int) -> [DiscoveredPC] {
        var found: [String: DiscoveredPC] = [:]
        let ifaces = localIPv4Interfaces()
        var targets = Set(["255.255.255.255"])
        for entry in ifaces { targets.insert(entry.broadcast) }

        let fd = Darwin.socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP)
        if fd >= 0 {
            defer { Darwin.close(fd) }
            var yes: Int32 = 1
            setsockopt(fd, SOL_SOCKET, SO_BROADCAST, &yes, socklen_t(MemoryLayout<Int32>.size))
            var tv = timeval(tv_sec: 0, tv_usec: 350_000)
            setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, socklen_t(MemoryLayout<timeval>.size))

            let probe = Array("PCPHONE_DISCOVER".utf8)
            for target in targets {
                var addr = sockaddr_in()
                addr.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
                addr.sin_family = sa_family_t(AF_INET)
                addr.sin_port = UInt16(8766).bigEndian
                if inet_pton(AF_INET, target, &addr.sin_addr) == 1 {
                    withUnsafePointer(to: &addr) { ptr in
                        ptr.withMemoryRebound(to: sockaddr.self, capacity: 1) { sa in
                            _ = probe.withUnsafeBytes { buf in
                                Darwin.sendto(fd, buf.baseAddress, buf.count, 0, sa, socklen_t(MemoryLayout<sockaddr_in>.size))
                            }
                        }
                    }
                }
            }

            let deadline = Date().addingTimeInterval(Double(timeoutMs) / 1000.0)
            var recvBuf = [UInt8](repeating: 0, count: 4096)
            while Date() < deadline {
                var sender = sockaddr_in()
                var senderLen = socklen_t(MemoryLayout<sockaddr_in>.size)
                let n = withUnsafeMutablePointer(to: &sender) { ptr in
                    ptr.withMemoryRebound(to: sockaddr.self, capacity: 1) { sa in
                        Darwin.recvfrom(fd, &recvBuf, recvBuf.count, 0, sa, &senderLen)
                    }
                }
                if n <= 0 {
                    if !found.isEmpty { break }
                    continue
                }
                let data = Data(recvBuf.prefix(n))
                if let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                   (json["service"] as? String == "pc-phone-remote") || (json["ok"] as? Bool == true)
                {
                    let host = (json["host"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? String(cString: inet_ntoa(sender.sin_addr))
                    let port = (json["port"] as? Int) ?? 8765
                    let name = (json["name"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? host
                    let mac = (json["mac"] as? String) ?? ""
                    let os = (json["os"] as? String) ?? "windows"
                    let isHttps = (json["https"] as? Bool) ?? false
                    let tlsFp = ProfileStore.normalizeFingerprint((json["tls_sha256"] as? String) ?? "")
                    found["\(host):\(port)"] = DiscoveredPC(
                        name: name,
                        host: host,
                        port: port,
                        mac: mac,
                        os: os,
                        https: isHttps,
                        tlsFingerprint: tlsFp
                    )
                }
            }
        }
        return Array(found.values).sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
    }

    nonisolated static func sendMagicPacket(macString: String, hostHint: String) {
        let hex = macString.filter { $0.isHexDigit }
        guard hex.count == 12 else { return }
        var macBytes: [UInt8] = []
        var idx = hex.startIndex
        for _ in 0..<6 {
            let next = hex.index(idx, offsetBy: 2)
            if let b = UInt8(hex[idx..<next], radix: 16) {
                macBytes.append(b)
            }
            idx = next
        }
        guard macBytes.count == 6 else { return }
        var packet = [UInt8](repeating: 0xFF, count: 6)
        for _ in 0..<16 { packet.append(contentsOf: macBytes) }

        let fd = Darwin.socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP)
        guard fd >= 0 else { return }
        defer { Darwin.close(fd) }
        var yes: Int32 = 1
        setsockopt(fd, SOL_SOCKET, SO_BROADCAST, &yes, socklen_t(MemoryLayout<Int32>.size))

        var targets = Set(["255.255.255.255"])
        for entry in localIPv4Interfaces() { targets.insert(entry.broadcast) }
        if !hostHint.isEmpty { targets.insert(hostHint) }

        for target in targets {
            for port in [UInt16(9), UInt16(7), UInt16(8765)] {
                var addr = sockaddr_in()
                addr.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
                addr.sin_family = sa_family_t(AF_INET)
                addr.sin_port = port.bigEndian
                if inet_pton(AF_INET, target, &addr.sin_addr) == 1 {
                    withUnsafePointer(to: &addr) { ptr in
                        ptr.withMemoryRebound(to: sockaddr.self, capacity: 1) { sa in
                            _ = packet.withUnsafeBytes { buf in
                                Darwin.sendto(fd, buf.baseAddress, buf.count, 0, sa, socklen_t(MemoryLayout<sockaddr_in>.size))
                            }
                        }
                    }
                }
            }
        }
    }
}
