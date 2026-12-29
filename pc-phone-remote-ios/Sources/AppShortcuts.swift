import AppIntents
import Foundation

private enum ShortcutRunner {
    static func activeProfile() -> DeviceProfile? {
        // Reads the PIN and pinned TLS fingerprint from the Keychain instead of UserDefaults.
        ProfileStore.activeProfile()
    }

    static func send(_ payload: [String: Any]) async throws -> String {
        guard let profile = activeProfile() else {
            return "Open PC Remote and add your PC first."
        }
        guard let loginUrl = URL(string: "\(profile.baseURL)/login"),
              let apiUrl = URL(string: "\(profile.baseURL)/api/v2")
        else {
            return "Invalid PC address."
        }
        if loginUrl.scheme?.lowercased() == "http",
           !ProfileStore.isPrivateOrLocalHost(loginUrl.host ?? "")
        {
            return "HTTPS is required for non-LAN internet addresses."
        }

        let delegate = PinnedSessionDelegate(staticExpectedFingerprint: profile.tlsFingerprint)
        let cfg = URLSessionConfiguration.ephemeral
        cfg.timeoutIntervalForRequest = 6
        let session = URLSession(configuration: cfg, delegate: delegate, delegateQueue: nil)

        if !profile.deviceToken.isEmpty {
            var apiReq = URLRequest(url: apiUrl)
            apiReq.httpMethod = "POST"
            apiReq.setValue("application/json", forHTTPHeaderField: "Content-Type")
            apiReq.setValue("Bearer \(profile.deviceToken)", forHTTPHeaderField: "Authorization")
            apiReq.httpBody = try JSONSerialization.data(withJSONObject: payload)

            let (_, apiResp) = try await session.data(for: apiReq)
            if let httpApi = apiResp as? HTTPURLResponse {
                if httpApi.statusCode == 401 {
                    ProfileStore.updateDeviceToken("", clearPin: false, for: profile.id)
                    return "Access revoked on \(profile.name). Open PC Remote to re-pair."
                }
                if (200...299).contains(httpApi.statusCode) {
                    return "Sent to \(profile.name)."
                }
            }
            return "Command rejected by \(profile.name)."
        }

        guard !profile.pin.isEmpty else {
            return "Access revoked on \(profile.name). Open PC Remote to re-pair."
        }

        var loginReq = URLRequest(url: loginUrl)
        loginReq.httpMethod = "POST"
        loginReq.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        let encodedPin = profile.pin.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? profile.pin
        let devId = ProfileStore.clientDeviceId().addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? ""
        loginReq.httpBody = Data("pin=\(encodedPin)&device_id=\(devId)&device_name=iPhone&platform=ios".utf8)

        let (_, loginResp) = try await session.data(for: loginReq)
        guard let httpLogin = loginResp as? HTTPURLResponse,
              httpLogin.statusCode == 303 || httpLogin.statusCode == 200
        else {
            return "Failed to authenticate with \(profile.name)."
        }
        if let issued = httpLogin.value(forHTTPHeaderField: "X-Device-Token")?.trimmingCharacters(in: .whitespacesAndNewlines),
           !issued.isEmpty
        {
            ProfileStore.updateDeviceToken(issued, clearPin: true, for: profile.id)
        }
        let cookie = (httpLogin.value(forHTTPHeaderField: "Set-Cookie") ?? "")
            .split(separator: ";").first.map(String.init) ?? ""

        var apiReq = URLRequest(url: apiUrl)
        apiReq.httpMethod = "POST"
        apiReq.setValue("application/json", forHTTPHeaderField: "Content-Type")
        if !cookie.isEmpty {
            apiReq.setValue(cookie, forHTTPHeaderField: "Cookie")
        }
        apiReq.httpBody = try JSONSerialization.data(withJSONObject: payload)

        let (_, apiResp) = try await session.data(for: apiReq)
        guard let httpApi = apiResp as? HTTPURLResponse, (200...299).contains(httpApi.statusCode) else {
            return "Command rejected by \(profile.name)."
        }
        return "Sent to \(profile.name)."
    }

    static func queryJson(_ payload: [String: Any]) async throws -> ([String: Any], DeviceProfile)? {
        guard let profile = activeProfile(),
              let apiUrl = URL(string: "\(profile.baseURL)/api/v2")
        else { return nil }
        if apiUrl.scheme?.lowercased() == "http",
           !ProfileStore.isPrivateOrLocalHost(apiUrl.host ?? "")
        {
            return nil
        }
        let delegate = PinnedSessionDelegate(staticExpectedFingerprint: profile.tlsFingerprint)
        let cfg = URLSessionConfiguration.ephemeral
        cfg.timeoutIntervalForRequest = 6
        let session = URLSession(configuration: cfg, delegate: delegate, delegateQueue: nil)

        var apiReq = URLRequest(url: apiUrl)
        apiReq.httpMethod = "POST"
        apiReq.setValue("application/json", forHTTPHeaderField: "Content-Type")
        if !profile.deviceToken.isEmpty {
            apiReq.setValue("Bearer \(profile.deviceToken)", forHTTPHeaderField: "Authorization")
        } else if !profile.pin.isEmpty, let loginUrl = URL(string: "\(profile.baseURL)/login") {
            var loginReq = URLRequest(url: loginUrl)
            loginReq.httpMethod = "POST"
            loginReq.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
            let encodedPin = profile.pin.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? profile.pin
            let devId = ProfileStore.clientDeviceId().addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? ""
            loginReq.httpBody = Data("pin=\(encodedPin)&device_id=\(devId)&device_name=iPhone&platform=ios".utf8)
            let (_, loginResp) = try await session.data(for: loginReq)
            if let httpLogin = loginResp as? HTTPURLResponse {
                if let issued = httpLogin.value(forHTTPHeaderField: "X-Device-Token")?.trimmingCharacters(in: .whitespacesAndNewlines),
                   !issued.isEmpty
                {
                    ProfileStore.updateDeviceToken(issued, clearPin: true, for: profile.id)
                    apiReq.setValue("Bearer \(issued)", forHTTPHeaderField: "Authorization")
                } else if let rawCookie = httpLogin.value(forHTTPHeaderField: "Set-Cookie"),
                          let first = rawCookie.split(separator: ";").first
                {
                    apiReq.setValue(String(first), forHTTPHeaderField: "Cookie")
                }
            }
        } else {
            return nil
        }
        apiReq.httpBody = try JSONSerialization.data(withJSONObject: payload)
        let (data, resp) = try await session.data(for: apiReq)
        guard let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any]
        else { return nil }
        return (json, profile)
    }
}

struct LockPCIntent: AppIntent {
    static var title: LocalizedStringResource = "Lock PC"
    static var description = IntentDescription("Lock your active Windows or Linux PC.")

    func perform() async throws -> some IntentResult & ProvidesDialog {
        let msg = try await ShortcutRunner.send(["action": "command", "command": "lock"])
        return .result(dialog: IntentDialog(stringLiteral: msg))
    }
}

struct SleepPCIntent: AppIntent {
    static var title: LocalizedStringResource = "Sleep PC"
    static var description = IntentDescription("Put your active PC to sleep.")

    func perform() async throws -> some IntentResult & ProvidesDialog {
        let msg = try await ShortcutRunner.send(["action": "command", "command": "sleep"])
        return .result(dialog: IntentDialog(stringLiteral: msg))
    }
}

struct ScreenOffPCIntent: AppIntent {
    static var title: LocalizedStringResource = "Turn Off PC Screen"
    static var description = IntentDescription("Turn off the monitor without putting the PC to sleep.")

    func perform() async throws -> some IntentResult & ProvidesDialog {
        let msg = try await ShortcutRunner.send(["action": "display.off"])
        return .result(dialog: IntentDialog(stringLiteral: msg))
    }
}

struct ToggleMutePCIntent: AppIntent {
    static var title: LocalizedStringResource = "Mute PC"
    static var description = IntentDescription("Toggle mute on your active PC.")

    func perform() async throws -> some IntentResult & ProvidesDialog {
        let msg = try await ShortcutRunner.send(["action": "media", "key": "mute"])
        return .result(dialog: IntentDialog(stringLiteral: msg))
    }
}

struct PlayPausePCIntent: AppIntent {
    static var title: LocalizedStringResource = "Play or Pause Media on PC"
    static var description = IntentDescription("Toggle media playback on your active PC.")

    func perform() async throws -> some IntentResult & ProvidesDialog {
        let msg = try await ShortcutRunner.send(["action": "media", "key": "play_pause"])
        return .result(dialog: IntentDialog(stringLiteral: msg))
    }
}

struct WakePCIntent: AppIntent {
    static var title: LocalizedStringResource = "Wake PC (Wake-on-LAN)"
    static var description = IntentDescription("Send a Wake-on-LAN magic packet to power on your saved PC.")

    func perform() async throws -> some IntentResult & ProvidesDialog {
        guard let profile = ShortcutRunner.activeProfile() else {
            return .result(dialog: IntentDialog(stringLiteral: "Open PC Remote and add your PC first."))
        }
        if !profile.mac.isEmpty {
            AppStore.sendMagicPacket(macString: profile.mac, hostHint: profile.host)
            _ = try? await ShortcutRunner.send(["action": "wol.wake", "mac": profile.mac])
            return .result(dialog: IntentDialog(stringLiteral: "Wake-on-LAN packet sent to \(profile.name)."))
        }
        let msg = try await ShortcutRunner.send(["action": "wol.wake"])
        return .result(dialog: IntentDialog(stringLiteral: msg))
    }
}

struct ArriveHomeIntent: AppIntent {
    static var title: LocalizedStringResource = "Arrive Home and Wake PC"
    static var description = IntentDescription("Send Wake-on-LAN to your PC when you arrive home.")

    func perform() async throws -> some IntentResult & ProvidesDialog {
        guard let profile = ShortcutRunner.activeProfile() else {
            return .result(dialog: IntentDialog(stringLiteral: "Open PC Remote and add your PC first."))
        }
        if !profile.mac.isEmpty {
            AppStore.sendMagicPacket(macString: profile.mac, hostHint: profile.host)
        }
        _ = try? await ShortcutRunner.send(["action": "wol.wake", "mac": profile.mac])
        return .result(dialog: IntentDialog(stringLiteral: "Welcome home! Waking \(profile.name)."))
    }
}

enum PCSceneOption: String, AppEnum {
    case movie
    case night
    case work
    case presentation
    case away

    static var typeDisplayRepresentation = TypeDisplayRepresentation(name: "PC Scene")
    static var caseDisplayRepresentations: [PCSceneOption: DisplayRepresentation] = [
        .movie: "Movie Mode",
        .night: "Night Timer",
        .work: "Work Focus",
        .presentation: "Presentation",
        .away: "Away & Lock",
    ]
}

struct RunPCSceneIntent: AppIntent {
    static var title: LocalizedStringResource = "Run PC Scene"
    static var description = IntentDescription("Trigger a one-tap Studio Pro scene on your active PC.")

    @Parameter(title: "Scene")
    var scene: PCSceneOption

    func perform() async throws -> some IntentResult & ProvidesDialog {
        let msg = try await ShortcutRunner.send(["action": "scenes.run", "scene": scene.rawValue])
        return .result(dialog: IntentDialog(stringLiteral: msg))
    }
}

struct RunCustomDeckButtonIntent: AppIntent {
    static var title: LocalizedStringResource = "Run Custom Studio Pro Button"
    static var description = IntentDescription("Run one of your custom Studio Pro buttons by label or 1-based slot number.")

    @Parameter(title: "Button Name or Number")
    var buttonQuery: String

    func perform() async throws -> some IntentResult & ProvidesDialog {
        let query = buttonQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !query.isEmpty else {
            return .result(dialog: IntentDialog(stringLiteral: "Specify a custom button name or slot number."))
        }
        guard let (listJson, profile) = try await ShortcutRunner.queryJson(["action": "deck.custom_list"]),
              let buttons = listJson["buttons"] as? [[String: Any]],
              !buttons.isEmpty
        else {
            return .result(dialog: IntentDialog(stringLiteral: "No custom Studio Pro buttons found on PC."))
        }
        var matchedId = ""
        if let slot = Int(query), slot >= 1, slot <= buttons.count {
            matchedId = String(describing: buttons[slot - 1]["id"] ?? "")
        } else {
            for b in buttons {
                let lbl = String(describing: b["label"] ?? "")
                let bid = String(describing: b["id"] ?? "")
                if lbl.caseInsensitiveCompare(query) == .orderedSame || bid.caseInsensitiveCompare(query) == .orderedSame {
                    matchedId = bid
                    break
                }
            }
        }
        guard !matchedId.isEmpty else {
            return .result(dialog: IntentDialog(stringLiteral: "Custom button '\(query)' was not found on \(profile.name)."))
        }
        let msg = try await ShortcutRunner.send(["action": "deck.custom_run", "id": matchedId])
        return .result(dialog: IntentDialog(stringLiteral: msg))
    }
}

struct PCPhoneRemoteShortcuts: AppShortcutsProvider {
    static var appShortcuts: [AppShortcut] {
        AppShortcut(
            intent: LockPCIntent(),
            phrases: ["Lock my PC with \(.applicationName)", "Lock computer in \(.applicationName)"],
            shortTitle: "Lock PC",
            systemImageName: "lock.fill"
        )
        AppShortcut(
            intent: SleepPCIntent(),
            phrases: ["Put my PC to sleep with \(.applicationName)", "Sleep PC in \(.applicationName)"],
            shortTitle: "Sleep PC",
            systemImageName: "moon.fill"
        )
        AppShortcut(
            intent: ScreenOffPCIntent(),
            phrases: ["Turn off PC screen with \(.applicationName)"],
            shortTitle: "Screen Off",
            systemImageName: "display"
        )
        AppShortcut(
            intent: ToggleMutePCIntent(),
            phrases: ["Mute my PC with \(.applicationName)"],
            shortTitle: "Mute PC",
            systemImageName: "speaker.slash.fill"
        )
        AppShortcut(
            intent: PlayPausePCIntent(),
            phrases: ["Play or pause PC in \(.applicationName)"],
            shortTitle: "Play / Pause",
            systemImageName: "playpause.fill"
        )
        AppShortcut(
            intent: WakePCIntent(),
            phrases: ["Wake my PC with \(.applicationName)", "Turn on PC in \(.applicationName)"],
            shortTitle: "Wake PC",
            systemImageName: "bolt.fill"
        )
        AppShortcut(
            intent: ArriveHomeIntent(),
            phrases: ["I'm home in \(.applicationName)", "Arrive home with \(.applicationName)"],
            shortTitle: "Arrived Home",
            systemImageName: "house.fill"
        )
    }
}
