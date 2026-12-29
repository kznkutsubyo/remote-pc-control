import SwiftUI

struct SettingsTabView: View {
    @EnvironmentObject var store: AppStore
    let onOpenQrCamera: () -> Void
    let onOpenScanner: () -> Void
    let onAddManual: () -> Void
    let onEdit: (DeviceProfile) -> Void

    var body: some View {
        List {
            Section("Quick Setup") {
                Button(action: onOpenQrCamera) {
                    Label("Scan QR Code on PC", systemImage: "qrcode.viewfinder")
                        .foregroundColor(Theme.accent)
                }
                Button(action: onOpenScanner) {
                    Label("Auto-Find PC on Wi-Fi (Bonjour & UDP)", systemImage: "antenna.radiowaves.left.and.right")
                        .foregroundColor(Theme.accent)
                }
                Button(action: onAddManual) {
                    Label("Add PC Manually", systemImage: "plus.circle.fill")
                }
                Button {
                    store.replayTour()
                } label: {
                    Label("Show Quick Start Tour & Hints", systemImage: "lightbulb.fill")
                        .foregroundColor(Theme.warning)
                }
            }

            Section("Saved PCs") {
                ForEach(Array(store.profiles.enumerated()), id: \.element.id) { idx, profile in
                    HStack {
                        VStack(alignment: .leading) {
                            Text(profile.name).bold()
                            Text("\(profile.host):\(profile.port)").font(.caption).foregroundColor(.gray)
                        }
                        Spacer()
                        if idx == store.selectedIndex {
                            Image(systemName: "checkmark.circle.fill").foregroundColor(Theme.success)
                        }
                        Button { onEdit(profile) } label: {
                            Image(systemName: "pencil").padding(.leading, 8)
                        }
                        .buttonStyle(.borderless)
                    }
                    .contentShape(Rectangle())
                    .onTapGesture {
                        store.selectedIndex = idx
                        store.persistProfiles()
                        Task { await store.refreshStatus() }
                    }
                }
                .onDelete { offsets in
                    offsets.forEach { store.deleteProfile(id: store.profiles[$0].id) }
                }
            }

            Section("Security Audit Feed") {
                HStack {
                    Button("Refresh Audit") {
                        Task { await store.refreshAuditEvents() }
                    }
                    Spacer()
                    Button("Clear", role: .destructive) {
                        store.clearAuditEvents()
                    }
                }
                if store.auditEvents.isEmpty {
                    Text("No audit events loaded yet.").font(.caption).foregroundStyle(.secondary)
                } else {
                    let keyed = store.auditEvents.prefix(20).enumerated().map { idx, ev in
                        KeyedItem(id: (ev["id"] as? String) ?? "aud-\(idx)", value: ev)
                    }
                    ForEach(keyed) { item in
                        let ev = item.value
                        let act = (ev["action"] as? String) ?? ""
                        let actor = (ev["actor"] as? String) ?? ""
                        let ok = (ev["ok"] as? Bool) ?? true
                        let detail = (ev["detail"] as? String) ?? ""
                        VStack(alignment: .leading, spacing: 2) {
                            Text("\(act) • \(actor)")
                                .font(.caption.bold())
                                .foregroundColor(ok ? Theme.success : Theme.danger)
                            if !detail.isEmpty {
                                Text(detail).font(.caption2).foregroundStyle(.secondary)
                            }
                        }
                    }
                }
            }
        }
        .scrollContentBackground(.hidden)
        .background(Theme.bg)
    }
}

struct LanScannerSheet: View {
    @EnvironmentObject var store: AppStore
    @Environment(\.dismiss) var dismiss
    let onSelect: (DiscoveredPC) -> Void

    var body: some View {
        NavigationStack {
            List {
                if store.isScanning {
                    HStack(spacing: 12) {
                        ProgressView()
                        Text("Scanning Wi-Fi via Bonjour (_pcphoneremote._tcp) & UDP...")
                    }
                } else if store.discoveredPCs.isEmpty {
                    Text("No PC responded. Ensure PC Phone Remote Pro is running on the same Wi-Fi network.")
                        .foregroundColor(.gray)
                } else {
                    ForEach(store.discoveredPCs) { pc in
                        Button { onSelect(pc) } label: {
                            HStack {
                                VStack(alignment: .leading) {
                                    Text(pc.name).font(.headline)
                                    Text("\(pc.host):\(pc.port) • \(pc.os.uppercased())\(pc.https ? " • HTTPS" : "")").font(.caption).foregroundColor(.gray)
                                }
                                Spacer()
                                Image(systemName: "chevron.right")
                            }
                        }
                    }
                }
            }
            .navigationTitle("Select PC on Wi-Fi")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Close") { dismiss() } }
                ToolbarItem(placement: .primaryAction) { Button("Rescan") { store.scanLAN() } }
            }
        }
    }
}

struct DeviceEditorSheet: View {
    @Environment(\.dismiss) var dismiss
    @State private var name: String
    @State private var host: String
    @State private var port: String
    @State private var pin: String
    let existingId: String?
    let originalHost: String
    let mac: String
    let tlsFingerprint: String
    let existingDeviceToken: String
    let onSave: (DeviceProfile) -> Void

    init(initial: DeviceProfile?, onSave: @escaping (DeviceProfile) -> Void) {
        self.existingId = initial?.id
        self.originalHost = initial?.host ?? ""
        self.mac = initial?.mac ?? ""
        self.tlsFingerprint = initial?.tlsFingerprint ?? ""
        self.existingDeviceToken = initial?.deviceToken ?? ""
        _name = State(initialValue: initial?.name ?? "")
        _host = State(initialValue: initial?.host ?? "")
        _port = State(initialValue: initial?.port ?? "8765")
        _pin = State(initialValue: initial?.pin ?? "")
        self.onSave = onSave
    }

    var body: some View {
        NavigationStack {
            Form {
                TextField("PC Name", text: $name)
                TextField("IP / Host", text: $host).autocorrectionDisabled()
                TextField("Port (8765)", text: $port).keyboardType(.numberPad)
                SecureField(existingDeviceToken.isEmpty ? "Unified PIN" : "Paired via token (enter PIN to re-pair)", text: $pin)
            }
            .navigationTitle(existingId == nil ? "Add PC" : "Edit PC")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        let cleanHost = host.trimmingCharacters(in: .whitespaces)
                        let hostUnchanged = originalHost.isEmpty || originalHost.caseInsensitiveCompare(cleanHost) == .orderedSame
                        let keptFp = hostUnchanged ? tlsFingerprint : ""
                        let keptTok = (pin.isEmpty && hostUnchanged) ? existingDeviceToken : ""
                        onSave(DeviceProfile(
                            id: existingId ?? UUID().uuidString,
                            name: name.isEmpty ? cleanHost : name,
                            host: cleanHost,
                            port: port.isEmpty ? "8765" : port,
                            pin: pin,
                            mac: mac,
                            tlsFingerprint: keptFp,
                            deviceToken: keptTok
                        ))
                        dismiss()
                    }
                    .disabled(host.isEmpty || (pin.isEmpty && existingDeviceToken.isEmpty))
                }
            }
        }
    }
}

struct OnboardingTourSheet: View {
    let onFinish: () -> Void
    @State private var page = 0

    private let steps: [(icon: String, title: String, body: String)] = [
        ("qrcode.viewfinder", "1. One-Tap & QR Connection", "Scan the QR code from the PC Control Center or tap Auto-Find PC on Wi-Fi."),
        ("desktopcomputer", "2. Live Screen, Audio & Brightness", "View your PC screen, tap directly, adjust brightness, or switch audio output devices."),
        ("mic.fill", "3. Siri Shortcuts & Live Keyboard", "Lock, sleep, or mute via Siri Shortcuts and type directly into any PC window."),
        ("lock.shield", "4. Files, Clipboard & Face ID", "Transfer files to PC Downloads, sync live Windows/Linux clipboard, and unlock with Face ID."),
    ]

    var body: some View {
        VStack(spacing: 20) {
            Spacer()
            Image(systemName: steps[page].icon)
                .font(.largeTitle)
                .imageScale(.large)
                .foregroundColor(Theme.accent)
                .accessibilityHidden(true)
            Text(steps[page].title).font(.title2.bold()).multilineTextAlignment(.center)
            Text(steps[page].body).foregroundStyle(.secondary).multilineTextAlignment(.center).padding(.horizontal)
            Spacer()
            HStack {
                if page > 0 {
                    Button("Back") { page -= 1 }
                } else {
                    Button("Skip") { onFinish() }.foregroundStyle(.secondary)
                }
                Spacer()
                Button(page < steps.count - 1 ? "Next" : "Get Started") {
                    if page < steps.count - 1 { page += 1 } else { onFinish() }
                }
                .buttonStyle(.borderedProminent)
                .tint(Theme.accent)
            }
            .padding()
        }
        .padding()
        .background(Theme.bg)
    }
}
