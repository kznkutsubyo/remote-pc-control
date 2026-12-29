import SwiftUI

struct RemoteTabView: View {
    @EnvironmentObject var store: AppStore
    let onOpenUnlock: () -> Void
    let onOpenAudio: () -> Void
    @State private var pendingDangerCommand: String?

    var body: some View {
        ScrollView {
            LazyVStack(spacing: 14) {
                CoachMarkBanner(
                    key: "remote",
                    message: "Tip: Use Unlock for Windows Face ID / PIN login, Audio Mixer for per-app volume, or Siri Shortcuts in the iOS Shortcuts app."
                )

                if let profile = store.activeProfile {
                    let cpu = (store.statusData["cpu"] as? NSNumber)?.intValue
                    let ram = (store.statusData["ram"] as? NSNumber)?.intValue
                    let disk = (store.statusData["disk"] as? NSNumber)?.intValue
                    let osName = (store.statusData["os"] as? String) ?? "pc"
                    let isLocked = (store.statusData["locked"] as? Bool) ?? false
                    let providerInstalled = (store.unlockStatusData["provider_installed"] as? Bool) ?? false
                    let unlockMode = (store.unlockStatusData["vault_mode"] as? String) ?? ""

                    HStack(spacing: 8) {
                        StatusBadgePill(
                            text: isLocked ? "Session Locked" : "Session Active",
                            tint: isLocked ? Theme.warning : Theme.success
                        )
                        StatusBadgePill(
                            text: !profile.tlsFingerprint.isEmpty ? "HTTPS (Pinned)" : (profile.isHttps ? "HTTPS" : "HTTP (LAN)"),
                            tint: profile.isHttps ? Theme.success : Theme.warning
                        )
                        if unlockMode == "linux_logind" || providerInstalled {
                            StatusBadgePill(
                                text: unlockMode == "linux_logind" ? "Linux PAM" : "LogonUI Ready",
                                tint: Theme.accent
                            )
                        }
                        Spacer()
                    }

                    HStack(spacing: 10) {
                        TelemetryCard(title: "CPU", value: cpu.map { "\($0)%" } ?? "--")
                        TelemetryCard(title: "RAM", value: ram.map { "\($0)%" } ?? "--")
                        TelemetryCard(title: "Disk", value: disk.map { "\($0)%" } ?? "--")
                        TelemetryCard(title: "OS", value: osName.capitalized)
                    }

                    Button(action: onOpenUnlock) {
                        Label("Sign In / Unlock PC", systemImage: "lock.open.fill")
                            .font(.headline)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 14)
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(Theme.accent)

                    Button {
                        store.arriveHome(profile: profile, onReadyToUnlock: onOpenUnlock)
                    } label: {
                        Label("Arrived Home (Wake + Unlock)", systemImage: "house.fill")
                            .font(.subheadline.bold())
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 10)
                    }
                    .buttonStyle(.bordered)
                    .tint(Theme.accent)

                    VStack(alignment: .leading, spacing: 10) {
                        HStack {
                            Text("Media & Sound").font(.subheadline.bold()).foregroundStyle(.secondary)
                            Spacer()
                            Button(action: onOpenAudio) {
                                Label("Mixer & Outputs", systemImage: "slider.horizontal.below.rectangle")
                                    .font(.caption.bold())
                            }
                            .tint(Theme.accent)
                        }
                        HStack(spacing: 10) {
                            ActionBtn("Vol -", "speaker.wave.1") { store.performCommand(["action": "media", "key": "volume_down"]) }
                            ActionBtn("Mute", "speaker.slash") { store.performCommand(["action": "media", "key": "mute"]) }
                            ActionBtn("Vol +", "speaker.wave.3") { store.performCommand(["action": "media", "key": "volume_up"]) }
                        }
                        HStack(spacing: 10) {
                            ActionBtn("Prev", "backward.fill") { store.performCommand(["action": "media", "key": "previous"]) }
                            ActionBtn("Play/Pause", "playpause.fill") { store.performCommand(["action": "media", "key": "play_pause"]) }
                            ActionBtn("Next", "forward.fill") { store.performCommand(["action": "media", "key": "next"]) }
                        }
                        HStack(spacing: 10) {
                            Button {
                                store.togglePcAudioStream()
                            } label: {
                                Label(store.isAudioStreaming ? "Stop PC Audio" : "PC Audio", systemImage: "waveform")
                                    .font(.caption.bold())
                                    .frame(maxWidth: .infinity, minHeight: 44)
                            }
                            .buttonStyle(.borderedProminent)
                            .tint(store.isAudioStreaming ? Theme.accent : Theme.surface2)

                            Button {
                                store.togglePhoneMicStream()
                            } label: {
                                Label(store.isMicStreaming ? "Stop Mic" : "Phone Mic", systemImage: "mic.fill")
                                    .font(.caption.bold())
                                    .frame(maxWidth: .infinity, minHeight: 44)
                            }
                            .buttonStyle(.borderedProminent)
                            .tint(store.isMicStreaming ? Theme.danger : Theme.surface2)
                        }
                    }
                    .padding()
                    .background(Theme.surface1)
                    .clipShape(RoundedRectangle(cornerRadius: 18))

                    VStack(alignment: .leading, spacing: 10) {
                        HStack {
                            Text("Display & Brightness").font(.subheadline.bold()).foregroundStyle(.secondary)
                            Spacer()
                            if store.brightnessSupported {
                                Text("\(Int(store.brightnessPercent))%").font(.caption.monospacedDigit()).foregroundColor(Theme.accent)
                            }
                        }
                        if store.brightnessSupported {
                            Slider(value: $store.brightnessPercent, in: 0...100, step: 5) { editing in
                                if !editing {
                                    store.performCommand(["action": "display.brightness", "brightness": Int(store.brightnessPercent)], successNote: "Brightness updated")
                                }
                            }
                            .tint(Theme.accent)
                        }
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                Button("Primary") { store.setMonitorProfile("primary") }.buttonStyle(.bordered)
                                Button("Duplicate") { store.setMonitorProfile("duplicate") }.buttonStyle(.bordered)
                                Button("Extend") { store.setMonitorProfile("extend") }.buttonStyle(.bordered)
                                Button("2nd") { store.setMonitorProfile("second_only") }.buttonStyle(.bordered)
                                Button(store.nightLightOn ? "Night Light ON" : "Night Light") {
                                    store.toggleNightLight()
                                }
                                .buttonStyle(.borderedProminent)
                                .tint(store.nightLightOn ? Theme.warning : Theme.surface2)
                            }
                        }
                        Button {
                            store.performCommand(["action": "display.off"], successNote: "Display turned off")
                        } label: {
                            Label("Turn Off Screen (Keep PC Awake)", systemImage: "display")
                                .font(.subheadline.bold())
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 10)
                        }
                        .buttonStyle(.bordered)
                        .tint(.primary)
                    }
                    .padding()
                    .background(Theme.surface1)
                    .clipShape(RoundedRectangle(cornerRadius: 18))

                    VStack(alignment: .leading, spacing: 10) {
                        Text("Power, Wake & Timers").font(.subheadline.bold()).foregroundStyle(.secondary)
                        HStack(spacing: 10) {
                            ActionBtn("Wake PC", "bolt.fill") { store.wakePc(profile) }
                            ActionBtn("Lock", "lock.fill") { store.performCommand(["action": "command", "command": "lock"]) }
                            ActionBtn("Sleep", "moon.fill") { store.performCommand(["action": "command", "command": "sleep"]) }
                        }
                        if !store.wolWakeStatus.isEmpty {
                            VStack(alignment: .leading, spacing: 8) {
                                HStack {
                                    Text(store.wolWakeActive ? "\(store.wolWakeStatus) (\(store.wolWakeElapsed)s)" : store.wolWakeStatus)
                                        .font(.caption.bold())
                                        .foregroundStyle(store.wolWakeSucceeded ? Theme.success : .primary)
                                    Spacer()
                                    Button("Dismiss") { store.dismissWakeBanner() }
                                        .font(.caption)
                                }
                                if store.wolWakeActive {
                                    ProgressView(value: min(1.0, max(0.05, Double(store.wolWakeElapsed) / 24.0)))
                                        .tint(Theme.accent)
                                }
                                if !store.wolWakeDiag.isEmpty {
                                    Text(store.wolWakeDiag)
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                    Button("Send Magic Packet Again") {
                                        store.wakePc(profile)
                                    }
                                    .buttonStyle(.bordered)
                                    .tint(Theme.accent)
                                }
                            }
                            .padding(12)
                            .background(Theme.surface2)
                            .clipShape(RoundedRectangle(cornerRadius: 14))
                        }
                        HStack(spacing: 10) {
                            ActionBtn("Restart", "arrow.clockwise") { pendingDangerCommand = "restart" }
                            ActionBtn("Shutdown", "power") { pendingDangerCommand = "shutdown" }
                        }
                        Text("Shutdown Timer").font(.caption.bold()).foregroundStyle(.secondary).padding(.top, 4)
                        HStack(spacing: 8) {
                            ForEach([15, 30, 60], id: \.self) { mins in
                                Button("\(mins)m") {
                                    store.performCommand(["action": "timer.set", "minutes": mins], successNote: "Shutdown scheduled in \(mins) min")
                                }
                                .buttonStyle(.bordered)
                                .tint(.primary)
                                .frame(maxWidth: .infinity, minHeight: 44)
                            }
                            Button("Cancel") {
                                store.performCommand(["action": "timer.cancel"], successNote: "Shutdown timer cancelled")
                            }
                            .buttonStyle(.bordered)
                            .tint(Theme.danger)
                            .frame(maxWidth: .infinity, minHeight: 44)
                        }
                    }
                    .padding()
                    .background(Theme.surface1)
                    .clipShape(RoundedRectangle(cornerRadius: 18))
                } else {
                    Text("Scan QR code or tap Auto-Find PC on Wi-Fi in the Devices tab.")
                        .foregroundStyle(.secondary)
                        .padding(.top, 40)
                }
            }
            .padding()
        }
        .background(Theme.bg)
        .alert(
            pendingDangerCommand == "shutdown" ? "Shut Down PC?" : "Restart PC?",
            isPresented: Binding(get: { pendingDangerCommand != nil }, set: { if !$0 { pendingDangerCommand = nil } })
        ) {
            Button(pendingDangerCommand == "shutdown" ? "Shut Down" : "Restart", role: .destructive) {
                if let cmd = pendingDangerCommand {
                    store.performCommand(["action": "command", "command": cmd])
                }
                pendingDangerCommand = nil
            }
            Button("Cancel", role: .cancel) { pendingDangerCommand = nil }
        } message: {
            Text("Unsaved work on your computer may be closed.")
        }
    }
}

struct AudioMixerSheet: View {
    @EnvironmentObject var store: AppStore
    @Environment(\.dismiss) var dismiss

    var body: some View {
        NavigationStack {
            List {
                Section("Output Devices") {
                    if store.audioDevices.isEmpty {
                        Text("No audio outputs found").foregroundStyle(.secondary)
                    } else {
                        let keyedDevices = store.audioDevices.enumerated().map { idx, dev in
                            KeyedItem(id: (dev["id"] as? String) ?? "dev-\(idx)", value: dev)
                        }
                        ForEach(keyedDevices) { item in
                            let dev = item.value
                            let devId = (dev["id"] as? String) ?? ""
                            let name = (dev["name"] as? String) ?? devId
                            let active = (dev["active"] as? Bool) ?? false
                            Button {
                                Task {
                                    guard let p = store.activeProfile else { return }
                                    _ = try? await store.callAction(profile: p, payload: ["action": "audio.set_output", "device_id": devId])
                                    await store.refreshAudio()
                                }
                            } label: {
                                HStack {
                                    Text(name)
                                    Spacer()
                                    if active { Image(systemName: "checkmark.circle.fill").foregroundColor(Theme.success) }
                                }
                            }
                        }
                    }
                }

                Section("App Volume Mixer") {
                    if store.audioSessions.isEmpty {
                        Text("No active audio apps").foregroundStyle(.secondary)
                    } else {
                        let keyedSessions = store.audioSessions.enumerated().map { idx, sess in
                            let pid = (sess["pid"] as? NSNumber)?.intValue ?? idx
                            return KeyedItem(id: "sess-\(pid)-\(idx)", value: sess)
                        }
                        ForEach(keyedSessions) { item in
                            let sess = item.value
                            let pid = (sess["pid"] as? NSNumber)?.intValue ?? 0
                            let name = (sess["name"] as? String) ?? "App"
                            let vol = (sess["volume"] as? NSNumber)?.doubleValue ?? 100
                            let muted = (sess["muted"] as? Bool) ?? false
                            AppVolumeRow(pid: pid, name: name, initialVol: vol, initialMuted: muted)
                        }
                    }
                }
            }
            .navigationTitle("Audio Mixer")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Close") { dismiss() } }
                ToolbarItem(placement: .primaryAction) { Button("Refresh") { Task { await store.refreshAudio() } } }
            }
        }
    }
}

private struct AppVolumeRow: View {
    @EnvironmentObject var store: AppStore
    let pid: Int
    let name: String
    @State private var vol: Double
    @State private var muted: Bool

    init(pid: Int, name: String, initialVol: Double, initialMuted: Bool) {
        self.pid = pid
        self.name = name
        _vol = State(initialValue: initialVol)
        _muted = State(initialValue: initialMuted)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text(name).font(.subheadline.bold())
                Spacer()
                Button {
                    muted.toggle()
                    store.performCommand(["action": "audio.set_app_volume", "pid": pid, "muted": muted])
                } label: {
                    Image(systemName: muted ? "speaker.slash.fill" : "speaker.wave.2.fill")
                        .foregroundColor(muted ? Theme.danger : Theme.accent)
                }
                .buttonStyle(.borderless)
            }
            Slider(value: $vol, in: 0...100, step: 5) { editing in
                if !editing {
                    store.performCommand(["action": "audio.set_app_volume", "pid": pid, "volume": Int(vol)])
                }
            }
        }
    }
}

struct UnlockSheetView: View {
    @EnvironmentObject var store: AppStore
    @Environment(\.dismiss) var dismiss
    @State private var password = ""
    @State private var phonePin = ""
    @State private var message = ""
    @State private var isError = false
    @State private var busy = false

    var body: some View {
        NavigationStack {
            VStack(spacing: 16) {
                if let profile = store.activeProfile {
                    let unlockSnap = store.unlockStatusData.isEmpty
                        ? (store.statusData["unlock"] as? [String: Any])
                        : store.unlockStatusData
                    let isLinux = (unlockSnap?["vault_mode"] as? String) == "linux_logind"
                    let providerInstalled = (unlockSnap?["provider_installed"] as? Bool) ?? false
                    let serviceAvailable = (unlockSnap?["available"] as? Bool) ?? false
                    let meta = UnlockCrypto.loadMeta(profileId: profile.id)

                    if !isLinux {
                        Text(
                            providerInstalled
                                ? (serviceAvailable ? "Windows Credential Provider: Ready" : "Credential Provider installed (service sleeping)")
                                : "Windows Credential Provider: Not registered on PC"
                        )
                        .font(.caption.bold())
                        .foregroundColor(providerInstalled ? Theme.success : Theme.warning)
                    }

                    if isLinux {
                        Button("Unlock Linux Session") {
                            busy = true
                            Task {
                                do {
                                    let res = try await store.callAction(profile: profile, payload: ["action": "unlock.linux"])
                                    message = (res["message"] as? String) ?? "Unlocked"
                                    isError = false
                                } catch {
                                    message = error.localizedDescription
                                    isError = true
                                }
                                busy = false
                            }
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(Theme.accent)
                        .disabled(busy)
                    } else if let meta {
                        if meta.requiresPhonePin {
                            SecureField("Phone Unlock PIN", text: $phonePin)
                                .textFieldStyle(.roundedBorder)
                        } else {
                            SecureField("Optional Windows Password (blank = Face ID vault)", text: $password)
                                .textFieldStyle(.roundedBorder)
                        }
                        Button(meta.requiresPhonePin ? "Unlock with PIN" : "Unlock with Face ID") {
                            Task { await performWindowsUnlock(profile: profile, meta: meta) }
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(Theme.accent)
                        .disabled(busy)
                    } else {
                        Text("Pair this iPhone on PC via the Desktop Control Center or scan an enrollment QR code.")
                            .multilineTextAlignment(.center)
                            .foregroundColor(.gray)
                    }

                    if !message.isEmpty {
                        Text(message)
                            .foregroundColor(isError ? Theme.danger : Theme.success)
                            .font(.callout.bold())
                    }
                }
                Spacer()
            }
            .padding()
            .navigationTitle("Sign In / Unlock")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Close") { dismiss() } }
            }
        }
    }

    private func performWindowsUnlock(profile: DeviceProfile, meta: EnrollmentMeta) async {
        busy = true
        defer { busy = false }
        if !meta.requiresPhonePin && password.isEmpty {
            let auth = await UnlockCrypto.authenticateBiometrics(reason: "Sign in to \(profile.name)")
            if case .failure(let err) = auth {
                message = err.localizedDescription
                isError = true
                return
            }
        }
        do {
            let challenge = try await store.callAction(profile: profile, payload: ["action": "unlock.challenge"])
            let submit = try UnlockCrypto.buildUnlockSubmitRequest(
                profileId: profile.id,
                challenge: challenge,
                password: password.isEmpty ? nil : password,
                phonePin: phonePin.isEmpty ? nil : phonePin
            )
            let res = try await store.callAction(profile: profile, payload: submit)
            message = (res["message"] as? String) ?? "Unlocked"
            isError = false
        } catch {
            message = error.localizedDescription
            isError = true
        }
    }
}

struct EnrollSheetView: View {
    @EnvironmentObject var store: AppStore
    @Environment(\.dismiss) var dismiss
    let parsed: ParsedEnrollUri
    @State private var status = "Confirm binding for Face ID / PIN sign-in."
    @State private var busy = false

    var body: some View {
        NavigationStack {
            VStack(spacing: 16) {
                Text(parsed.pcName).font(.title2.bold())
                Text(parsed.qualifiedUser).foregroundColor(.gray)
                Text(status).multilineTextAlignment(.center)
                Button("Pair Device") {
                    guard let profile = store.activeProfile else { return }
                    busy = true
                    Task {
                        do {
                            let prepared = try UnlockCrypto.prepareEnrollment(profileId: profile.id, parsed: parsed)
                            _ = try await store.callAction(profile: profile, payload: prepared.request)
                            _ = prepared.commit()
                            dismiss()
                        } catch {
                            status = error.localizedDescription
                        }
                        busy = false
                    }
                }
                .buttonStyle(.borderedProminent)
                .tint(Theme.accent)
                .disabled(busy)
            }
            .padding()
            .navigationTitle("Pair Phone Unlock")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
            }
        }
    }
}
