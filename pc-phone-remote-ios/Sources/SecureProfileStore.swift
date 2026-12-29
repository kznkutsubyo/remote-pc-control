import CryptoKit
import Foundation
import Security

struct TofuCertificateChallenge: Sendable {
    let host: String
    let port: Int
    let sha256: String
    let pinMismatch: Bool
}

/// URLSession delegate that blocks HTTP redirects and enforces SHA-256 X.509 leaf certificate pinning
/// for self-signed local HTTPS PCs while keeping standard system CA validation for public HTTPS relays.
final class PinnedSessionDelegate: NSObject, URLSessionTaskDelegate {
    private let lock = NSLock()
    private var expectedByEndpoint: [String: String] = [:]
    private let staticExpectedFp: String?
    private let onUntrusted: (@Sendable (TofuCertificateChallenge) -> Void)?

    init(
        staticExpectedFingerprint: String? = nil,
        onUntrusted: (@Sendable (TofuCertificateChallenge) -> Void)? = nil
    ) {
        self.staticExpectedFp = staticExpectedFingerprint.map { ProfileStore.normalizeFingerprint($0) }
        self.onUntrusted = onUntrusted
    }

    func setExpectedFingerprint(_ fp: String, for baseURL: String) {
        guard let url = URL(string: baseURL), let host = url.host?.lowercased() else { return }
        let port = url.port ?? (url.scheme?.lowercased() == "https" ? 443 : 80)
        lock.lock()
        expectedByEndpoint["\(host):\(port)"] = ProfileStore.normalizeFingerprint(fp)
        lock.unlock()
    }

    private func expectedFingerprint(host: String, port: Int) -> String {
        if let fixed = staticExpectedFp { return fixed }
        lock.lock()
        defer { lock.unlock() }
        return expectedByEndpoint["\(host.lowercased()):\(port)"] ?? ""
    }

    func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        willPerformHTTPRedirection response: HTTPURLResponse,
        newRequest request: URLRequest,
        completionHandler: @escaping (URLRequest?) -> Void
    ) {
        completionHandler(nil)
    }

    func urlSession(
        _ session: URLSession,
        didReceive challenge: URLAuthenticationChallenge,
        completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void
    ) {
        guard challenge.protectionSpace.authenticationMethod == NSURLAuthenticationMethodServerTrust,
              let serverTrust = challenge.protectionSpace.serverTrust
        else {
            completionHandler(.performDefaultHandling, nil)
            return
        }

        let host = challenge.protectionSpace.host
        let port = challenge.protectionSpace.port
        let expected = expectedFingerprint(host: host, port: port)

        var leafSha256 = ""
        if let chain = SecTrustCopyCertificateChain(serverTrust) as? [SecCertificate],
           let leaf = chain.first
        {
            let der = SecCertificateCopyData(leaf) as Data
            leafSha256 = SHA256.hash(data: der).map { String(format: "%02x", $0) }.joined()
        }

        if !expected.isEmpty {
            if !leafSha256.isEmpty && ProfileStore.constantTimeEquals(leafSha256, expected) {
                completionHandler(.useCredential, URLCredential(trust: serverTrust))
                return
            }
            if !leafSha256.isEmpty {
                onUntrusted?(TofuCertificateChallenge(host: host, port: port, sha256: leafSha256, pinMismatch: true))
            }
            completionHandler(.cancelAuthenticationChallenge, nil)
            return
        }

        if SecTrustEvaluateWithError(serverTrust, nil) {
            completionHandler(.useCredential, URLCredential(trust: serverTrust))
        } else {
            if !leafSha256.isEmpty {
                onUntrusted?(TofuCertificateChallenge(host: host, port: port, sha256: leafSha256, pinMismatch: false))
            }
            completionHandler(.cancelAuthenticationChallenge, nil)
        }
    }
}

/// Persists saved PC profiles in `UserDefaults` while keeping every server PIN and pinned TLS fingerprint in the Keychain.
///
/// - The profile list in `UserDefaults` (`pcpr_ios_profiles`) is stored with empty `pin` and `tlsFingerprint`.
/// - Secrets live in generic-password Keychain items (`com.pcphoneremote.profiles`)
///   with `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`, so Siri Shortcuts keep working in the
///   background after the first unlock, and secrets are never included in device backups.
enum ProfileStore {
    static let profilesKey = "pcpr_ios_profiles"
    static let selectedKey = "pcpr_ios_selected_idx"
    private static let clientDeviceIdKey = "pcpr_ios_client_device_id"
    private static let service = "com.pcphoneremote.profiles"

    /// Stable per-installation iOS identifier used for per-device token pairing on the PC.
    static func clientDeviceId(defaults: UserDefaults = .standard) -> String {
        if let existing = defaults.string(forKey: clientDeviceIdKey), !existing.isEmpty {
            return existing
        }
        let created = "ios-\(UUID().uuidString)"
        defaults.set(created, forKey: clientDeviceIdKey)
        return created
    }

    // MARK: - Fingerprint & Host Helpers

    static func normalizeFingerprint(_ raw: String) -> String {
        let hex = raw.lowercased().filter { ($0 >= "0" && $0 <= "9") || ($0 >= "a" && $0 <= "f") }
        return hex.count == 64 ? hex : ""
    }

    static func formatFingerprint(_ raw: String) -> String {
        let clean = normalizeFingerprint(raw)
        guard !clean.isEmpty else { return raw }
        var chunks: [String] = []
        var idx = clean.startIndex
        while idx < clean.endIndex {
            let next = clean.index(idx, offsetBy: 4, limitedBy: clean.endIndex) ?? clean.endIndex
            chunks.append(String(clean[idx..<next]).uppercased())
            idx = next
        }
        return chunks.joined(separator: ":")
    }

    static func constantTimeEquals(_ a: String, _ b: String) -> Bool {
        let lhs = Array(a.utf8)
        let rhs = Array(b.utf8)
        guard lhs.count == rhs.count else { return false }
        var diff: UInt8 = 0
        for i in 0..<lhs.count {
            diff |= lhs[i] ^ rhs[i]
        }
        return diff == 0
    }

    /// Cleartext HTTP is restricted to loopback, RFC1918, link-local, Tailscale/CGNAT, ULA IPv6, and local mDNS/NetBIOS names.
    static func isPrivateOrLocalHost(_ rawHost: String) -> Bool {
        var h = rawHost.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if h.hasPrefix("[") && h.hasSuffix("]") {
            h.removeFirst()
            h.removeLast()
        }
        guard !h.isEmpty else { return false }
        if h == "localhost" || h == "::1" || h.hasSuffix(".local") || h.hasSuffix(".lan") || h.hasSuffix(".home") || h.hasSuffix(".arpa") {
            return true
        }
        if h.hasPrefix("fe80:") || h.hasPrefix("fc") || h.hasPrefix("fd") {
            return true
        }
        let parts = h.split(separator: ".", omittingEmptySubsequences: false)
        if parts.count == 4,
           let a = Int(parts[0]), let b = Int(parts[1]), let c = Int(parts[2]), let d = Int(parts[3]),
           (0...255).contains(a), (0...255).contains(b), (0...255).contains(c), (0...255).contains(d)
        {
            if a == 127 || a == 10 { return true }
            if a == 192 && b == 168 { return true }
            if a == 172 && (16...31).contains(b) { return true }
            if a == 169 && b == 254 { return true }
            if a == 100 && (64...127).contains(b) { return true }
            return false
        }
        return !h.contains(".") && !h.contains(":")
    }

    // MARK: - Public API

    /// Loads profiles with their PINs and pinned TLS fingerprints resolved from the Keychain.
    static func loadProfiles(defaults: UserDefaults = .standard) -> [DeviceProfile] {
        guard let data = defaults.data(forKey: profilesKey),
              var profiles = try? JSONDecoder().decode([DeviceProfile].self, from: data)
        else { return [] }

        var migrated = false
        for idx in profiles.indices {
            let id = profiles[idx].id
            if !profiles[idx].pin.isEmpty {
                saveSecret(profiles[idx].pin, account: pinAccount(for: id))
                migrated = true
            } else if let pin = loadSecret(account: pinAccount(for: id)) {
                profiles[idx].pin = pin
            }

            let cleanFp = normalizeFingerprint(profiles[idx].tlsFingerprint)
            if !cleanFp.isEmpty {
                profiles[idx].tlsFingerprint = cleanFp
                saveSecret(cleanFp, account: fpAccount(for: id))
                migrated = true
            } else if let storedFp = loadSecret(account: fpAccount(for: id)) {
                profiles[idx].tlsFingerprint = normalizeFingerprint(storedFp)
            }

            if !profiles[idx].deviceToken.isEmpty {
                saveSecret(profiles[idx].deviceToken, account: tokenAccount(for: id))
                migrated = true
            } else if let storedTok = loadSecret(account: tokenAccount(for: id)) {
                profiles[idx].deviceToken = storedTok
            }
        }
        if migrated {
            writeSanitized(profiles, defaults: defaults)
        }
        return profiles
    }

    /// Saves profiles: PINs, device tokens, and TLS pins go to the Keychain; `UserDefaults` stores sanitized metadata only.
    static func saveProfiles(_ profiles: [DeviceProfile], defaults: UserDefaults = .standard) {
        for profile in profiles {
            if profile.pin.isEmpty {
                deleteSecret(account: pinAccount(for: profile.id))
            } else {
                saveSecret(profile.pin, account: pinAccount(for: profile.id))
            }
            if profile.deviceToken.isEmpty {
                deleteSecret(account: tokenAccount(for: profile.id))
            } else {
                saveSecret(profile.deviceToken, account: tokenAccount(for: profile.id))
            }
            let cleanFp = normalizeFingerprint(profile.tlsFingerprint)
            if cleanFp.isEmpty {
                deleteSecret(account: fpAccount(for: profile.id))
            } else {
                saveSecret(cleanFp, account: fpAccount(for: profile.id))
            }
        }
        writeSanitized(profiles, defaults: defaults)
    }

    /// Atomically updates or clears a profile's per-device Bearer token in Keychain (used by Siri Shortcuts).
    static func updateDeviceToken(_ token: String, clearPin: Bool, for profileId: String) {
        guard !profileId.isEmpty else { return }
        if token.isEmpty {
            deleteSecret(account: tokenAccount(for: profileId))
        } else {
            saveSecret(token, account: tokenAccount(for: profileId))
        }
        if clearPin {
            deleteSecret(account: pinAccount(for: profileId))
        }
    }

    /// Returns the currently selected profile with its PIN and TLS pin, used by Siri Shortcuts / App Intents.
    static func activeProfile(defaults: UserDefaults = .standard) -> DeviceProfile? {
        let profiles = loadProfiles(defaults: defaults)
        guard !profiles.isEmpty else { return nil }
        let idx = defaults.integer(forKey: selectedKey)
        return profiles[max(0, min(idx, profiles.count - 1))]
    }

    static func deletePin(profileId: String) {
        deleteSecret(account: pinAccount(for: profileId))
        deleteSecret(account: fpAccount(for: profileId))
        deleteSecret(account: tokenAccount(for: profileId))
    }

    // MARK: - Keychain helpers

    private static func pinAccount(for profileId: String) -> String { "pin_\(profileId)" }
    private static func fpAccount(for profileId: String) -> String { "tlsfp_\(profileId)" }
    private static func tokenAccount(for profileId: String) -> String { "dtok_\(profileId)" }

    private static func baseQuery(account: String) -> [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
        ]
    }

    private static func deleteSecret(account: String) {
        SecItemDelete(baseQuery(account: account) as CFDictionary)
    }

    private static func saveSecret(_ value: String, account: String) {
        let query = baseQuery(account: account)
        let data = Data(value.utf8)
        let attrs: [String: Any] = [
            kSecValueData as String: data,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
        ]
        let status = SecItemUpdate(query as CFDictionary, attrs as CFDictionary)
        if status == errSecItemNotFound {
            var add = query
            add.merge(attrs) { _, new in new }
            SecItemAdd(add as CFDictionary, nil)
        }
    }

    private static func loadSecret(account: String) -> String? {
        var query = baseQuery(account: account)
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: AnyObject?
        guard SecItemCopyMatching(query as CFDictionary, &result) == errSecSuccess,
              let data = result as? Data
        else { return nil }
        return String(data: data, encoding: .utf8)
    }

    private static func writeSanitized(_ profiles: [DeviceProfile], defaults: UserDefaults) {
        let sanitized = profiles.map { profile -> DeviceProfile in
            var copy = profile
            copy.pin = ""
            copy.tlsFingerprint = ""
            copy.deviceToken = ""
            return copy
        }
        if let encoded = try? JSONEncoder().encode(sanitized) {
            defaults.set(encoded, forKey: profilesKey)
        }
    }
}
