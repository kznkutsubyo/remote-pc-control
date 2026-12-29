import SwiftUI

struct PresenterModeSheet: View {
    @EnvironmentObject var store: AppStore
    @Environment(\.dismiss) var dismiss
    @State private var running = false
    @State private var elapsed = 0
    @State private var notes: String = UserDefaults.standard.string(forKey: "pcpr_ios_presenter_notes") ?? ""
    @State private var timer: Timer?

    var body: some View {
        NavigationStack {
            VStack(spacing: 14) {
                HStack {
                    Text(String(format: "%02d:%02d", elapsed / 60, elapsed % 60))
                        .font(.system(.title, design: .monospaced).bold())
                        .foregroundColor(Theme.accent)
                    Spacer()
                    Button(running ? "Pause" : "Start") {
                        toggleTimer()
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(Theme.accent)
                    Button("Reset") {
                        elapsed = 0
                    }
                    .buttonStyle(.bordered)
                }

                HStack(spacing: 10) {
                    Button {
                        store.performCommand(["action": "touchpad", "mode": "key", "key": "left"])
                    } label: {
                        Label("Prev", systemImage: "chevron.left")
                            .frame(maxWidth: .infinity, minHeight: 52)
                    }
                    .buttonStyle(.bordered)
                    Button {
                        store.performCommand(["action": "touchpad", "mode": "key", "key": "right"])
                    } label: {
                        Label("Next", systemImage: "chevron.right")
                            .frame(maxWidth: .infinity, minHeight: 52)
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(Theme.accent)
                }

                HStack(spacing: 8) {
                    Button("Slideshow F5") {
                        store.performCommand(["action": "touchpad", "mode": "key", "key": "f5"])
                    }
                    .buttonStyle(.bordered)
                    Button("Blackout") {
                        store.performCommand(["action": "touchpad", "mode": "key", "key": "blackout"])
                    }
                    .buttonStyle(.bordered)
                    Button("Esc") {
                        store.performCommand(["action": "touchpad", "mode": "key", "key": "esc"])
                    }
                    .buttonStyle(.bordered)
                }

                GeometryReader { geo in
                    RoundedRectangle(cornerRadius: 16)
                        .fill(Theme.surface2)
                        .overlay(
                            Text("Hold & drag for virtual laser pointer")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        )
                        .gesture(
                            DragGesture(minimumDistance: 0)
                                .onChanged { value in
                                    let nx = max(0, min(1, value.location.x / max(1, geo.size.width)))
                                    let ny = max(0, min(1, value.location.y / max(1, geo.size.height)))
                                    store.sendLaserPointer(active: true, nx: nx, ny: ny)
                                }
                                .onEnded { _ in
                                    store.sendLaserPointer(active: false, nx: 0.5, ny: 0.5)
                                }
                        )
                }
                .frame(height: 150)

                TextEditor(text: $notes)
                    .frame(minHeight: 90)
                    .padding(8)
                    .background(Theme.surface1)
                    .clipShape(RoundedRectangle(cornerRadius: 12))
                    .onChange(of: notes) { newVal in
                        UserDefaults.standard.set(newVal, forKey: "pcpr_ios_presenter_notes")
                    }
            }
            .padding()
            .background(Theme.bg)
            .navigationTitle("Presenter")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Close") {
                        timer?.invalidate()
                        store.sendLaserPointer(active: false, nx: 0.5, ny: 0.5)
                        dismiss()
                    }
                }
            }
            .onDisappear {
                timer?.invalidate()
                store.sendLaserPointer(active: false, nx: 0.5, ny: 0.5)
            }
        }
    }

    private func toggleTimer() {
        running.toggle()
        if running {
            timer = Timer.scheduledTimer(withTimeInterval: 1.0, repeats: true) { _ in
                elapsed += 1
            }
        } else {
            timer?.invalidate()
            timer = nil
        }
    }
}

struct CustomButtonEditorSheet: View {
    @EnvironmentObject var store: AppStore
    @Environment(\.dismiss) var dismiss
    let existing: [String: String]?
    @State private var label: String
    @State private var kind: String
    @State private var target: String

    init(existing: [String: String]?) {
        self.existing = existing
        _label = State(initialValue: existing?["label"] ?? "")
        _kind = State(initialValue: existing?["kind"] ?? "hotkey")
        _target = State(initialValue: existing?["target"] ?? "alt_tab")
    }

    var body: some View {
        NavigationStack {
            Form {
                TextField("Label", text: $label)
                Picker("Type", selection: $kind) {
                    Text("Hotkey").tag("hotkey")
                    Text("URL").tag("url")
                }
                .pickerStyle(.segmented)
                TextField(kind == "url" ? "https://..." : "alt_tab / win_d / f5", text: $target)
                    .autocorrectionDisabled()
                if let bid = existing?["id"], !bid.isEmpty {
                    Button("Delete Button", role: .destructive) {
                        store.deleteCustomButton(id: bid)
                        dismiss()
                    }
                }
            }
            .navigationTitle(existing == nil ? "Add Button" : "Edit Button")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        store.saveCustomButton(id: existing?["id"] ?? "", label: label, kind: kind, target: target)
                        dismiss()
                    }
                    .disabled(label.trimmingCharacters(in: .whitespaces).isEmpty || target.trimmingCharacters(in: .whitespaces).isEmpty)
                }
            }
        }
    }
}
