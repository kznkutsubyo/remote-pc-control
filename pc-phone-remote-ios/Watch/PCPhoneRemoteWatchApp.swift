import Foundation
import Security
import SwiftUI

private enum WatchVault {
    private static let service = "com.pcphoneremote.watch"
    private static let account = "secret"

    static func saveSecret(_ value: String) {
        let data = Data(value.utf8)
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
        ]
        SecItemDelete(query as CFDictionary)
        var add = query
        add[kSecValueData as String] = data
        SecItemAdd(add as CFDictionary, nil)
    }

    static func loadSecret() -> String {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var ref: AnyObject?
        guard SecItemCopyMatching(query as CFDictionary, &ref) == errSecSuccess,
              let data = ref as? Data
        else { return "" }
        return String(data: data, encoding: .utf8) ?? ""
    }
}

@main
struct PCPhoneRemoteWatchApp: App {
    var body: some Scene {
        WindowGroup {
            WatchRemoteView()
        }
    }
}

struct WatchRemoteView: View {
    @State private var host: String = UserDefaults.standard.string(forKey: "watch_pc_host") ?? ""
    @State private var port: String = UserDefaults.standard.string(forKey: "watch_pc_port") ?? "8765"
    @State private var secret: String = WatchVault.loadSecret()
    @State private var status: String = "PC Remote"
    @State private var showSetup = false

    var body: some View {
        ScrollView {
            LazyVStack(spacing: 8) {
                Text(status)
                    .font(.caption.bold())
                    .foregroundColor(Color(red: 0.37, green: 0.92, blue: 0.83))

                Button("Lock PC") {
                    send(["action": "command", "command": "lock"])
                }
                .tint(Color(red: 0.43, green: 0.37, blue: 0.96))

                Button("Play / Pause") {
                    send(["action": "media", "key": "play_pause"])
                }

                HStack(spacing: 6) {
                    Button("-") { send(["action": "media", "key": "volume_down"]) }
                    Button("M") { send(["action": "media", "key": "mute"]) }
                    Button("+") { send(["action": "media", "key": "volume_up"]) }
                }

                Button("Wake PC") {
                    send(["action": "wol.wake"])
                }

                Button("Setup") { showSetup = true }
                    .font(.caption2)
            }
            .padding(.horizontal, 6)
        }
        .sheet(isPresented: $showSetup) {
            VStack(spacing: 6) {
                TextField("PC IP", text: $host)
                TextField("Port", text: $port)
                SecureField("Token / PIN", text: $secret)
                Button("Save") {
                    UserDefaults.standard.set(host.trimmingCharacters(in: .whitespaces), forKey: "watch_pc_host")
                    UserDefaults.standard.set(port.trimmingCharacters(in: .whitespaces), forKey: "watch_pc_port")
                    WatchVault.saveSecret(secret.trimmingCharacters(in: .whitespaces))
                    showSetup = false
                }
            }
        }
    }

    private func send(_ payload: [String: Any]) {
        let cleanHost = host.trimmingCharacters(in: .whitespaces)
        guard !cleanHost.isEmpty else {
            status = "Set PC IP"
            return
        }
        let base = cleanHost.hasPrefix("http") ? cleanHost : "http://\(cleanHost):\(port.isEmpty ? "8765" : port)"
        guard let apiUrl = URL(string: "\(base)/api/v2") else {
            status = "Bad URL"
            return
        }
        Task {
            do {
                var req = URLRequest(url: apiUrl)
                req.httpMethod = "POST"
                req.setValue("application/json", forHTTPHeaderField: "Content-Type")
                if !secret.isEmpty {
                    req.setValue("Bearer \(secret)", forHTTPHeaderField: "Authorization")
                }
                req.httpBody = try JSONSerialization.data(withJSONObject: payload)
                let (_, resp) = try await URLSession.shared.data(for: req)
                let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
                status = (200...299).contains(code) ? "Sent" : "HTTP \(code)"
            } catch {
                status = "Offline"
            }
        }
    }
}
