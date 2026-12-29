import SwiftUI

struct StudioProTabView: View {
    @EnvironmentObject var store: AppStore
    let onOpenScreen: () -> Void
    @State private var lastDrag: CGSize = .zero
    @State private var typedText: String = ""
    @State private var killConfirmPid: Int?
    @State private var killConfirmName: String = ""
    @State private var dragLocked: Bool = false
    @State private var showPresenterSheet: Bool = false
    @State private var showCustomBtnSheet: Bool = false
    @State private var editingCustomBtn: [String: String]?
    @State private var pendingScript: [String: Any]?
    @State private var scriptOutputTitle: String = ""
    @State private var scriptOutputBody: String = ""
    @State private var showScriptOutput: Bool = false

    private let hotkeyList: [(String, String)] = [
        ("Alt+Tab", "alt_tab"),
        ("Win+D", "win_d"),
        ("Lang", "switch_lang"),
        ("Ctrl+C", "ctrl_c"),
        ("Ctrl+V", "ctrl_v"),
        ("Alt+F4", "alt_f4"),
        ("Task Mgr", "ctrl_shift_esc"),
        ("Enter", "enter"),
        ("Esc", "esc"),
    ]

    private let sceneList: [(id: String, title: String, icon: String)] = [
        ("movie", "Movie", "film"),
        ("night", "Night", "moon.stars.fill"),
        ("work", "Work", "briefcase.fill"),
        ("presentation", "Slides", "chart.bar.xaxis"),
        ("away", "Away", "figure.walk"),
    ]

    var body: some View {
        ScrollView {
            LazyVStack(spacing: 14) {
                CoachMarkBanner(
                    key: "studio",
                    message: "Tip: Open Live Screen View to tap directly on PC UI, type into focused windows, or run custom buttons."
                )

                Button(action: onOpenScreen) {
                    Label("Live PC Screen & Tap Control", systemImage: "macwindow.and.cursorarrow")
                        .font(.headline)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 13)
                }
                .buttonStyle(.borderedProminent)
                .tint(Theme.accent)

                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 10) {
                        ForEach(sceneList, id: \.id) { item in
                            Button {
                                store.performCommand(["action": "scenes.run", "scene": item.id], successNote: "Scene: \(item.title)")
                            } label: {
                                Label(item.title, systemImage: item.icon)
                                    .font(.caption.bold())
                                    .foregroundStyle(.primary)
                                    .padding(.horizontal, 14)
                                    .frame(minHeight: 44)
                                    .background(Theme.surface1)
                                    .overlay(RoundedRectangle(cornerRadius: 14).stroke(Theme.surface2, lineWidth: 1))
                                    .clipShape(RoundedRectangle(cornerRadius: 14))
                            }
                        }
                    }
                }

                VStack(alignment: .leading, spacing: 10) {
                    Text("Live Keyboard & Hotkeys").font(.subheadline.bold()).foregroundStyle(.secondary)
                    HStack {
                        TextField("Type straight into PC window...", text: $typedText)
                            .textFieldStyle(.roundedBorder)
                        Button("Send") {
                            let val = typedText
                            guard !val.isEmpty else { return }
                            typedText = ""
                            store.performCommand(["action": "keyboard.type", "text": val], successNote: "Typed on PC")
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(Theme.accent)
                    }
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(hotkeyList, id: \.1) { title, code in
                                Button(title) {
                                    store.performCommand(["action": "keyboard.hotkey", "hotkey": code])
                                }
                                .buttonStyle(.bordered)
                                .tint(.primary)
                            }
                        }
                    }
                }
                .padding()
                .background(Theme.surface1)
                .clipShape(RoundedRectangle(cornerRadius: 18))

                VStack(alignment: .leading, spacing: 8) {
                    Text("Wireless Touchpad").font(.subheadline.bold()).foregroundStyle(.secondary)
                    RoundedRectangle(cornerRadius: 18)
                        .fill(Theme.surface2)
                        .overlay(
                            VStack {
                                Image(systemName: "hand.draw.fill").font(.largeTitle).foregroundColor(Theme.accent)
                                Text("Drag to move cursor • Tap to click").font(.caption).foregroundStyle(.secondary)
                            }
                        )
                        .frame(height: 165)
                        .gesture(
                            DragGesture()
                                .onChanged { value in
                                    let dx = Int(value.translation.width - lastDrag.width)
                                    let dy = Int(value.translation.height - lastDrag.height)
                                    lastDrag = value.translation
                                    if abs(dx) > 1 || abs(dy) > 1 {
                                        store.sendTouchpad(op: "move", dx: dx * 2, dy: dy * 2)
                                    }
                                }
                                .onEnded { _ in lastDrag = .zero }
                        )
                        .onTapGesture {
                            store.sendTouchpad(op: "click", button: "left")
                        }

                    HStack(spacing: 10) {
                        ActionBtn("Left Click", "cursorarrow.click") { store.sendTouchpad(op: "click", button: "left") }
                        ActionBtn("Right Click", "cursorarrow.click.2") { store.sendTouchpad(op: "click", button: "right") }
                    }
                    HStack(spacing: 8) {
                        Button(dragLocked ? "Drag ON" : "Drag-Lock") {
                            dragLocked.toggle()
                            store.performCommand(["action": "touchpad", "mode": dragLocked ? "drag_start" : "drag_end"])
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(dragLocked ? Theme.accent : Theme.surface2)
                        .frame(maxWidth: .infinity, minHeight: 44)
                        Button("Zoom+") {
                            store.performCommand(["action": "touchpad", "mode": "zoom", "delta": 120])
                        }
                        .buttonStyle(.bordered)
                        .frame(maxWidth: .infinity, minHeight: 44)
                        Button("Desktop") {
                            store.performCommand(["action": "touchpad", "mode": "gesture", "gesture": "three_left"])
                        }
                        .buttonStyle(.bordered)
                        .frame(maxWidth: .infinity, minHeight: 44)
                        Button("Presenter") {
                            showPresenterSheet = true
                        }
                        .buttonStyle(.bordered)
                        .tint(Theme.accent)
                        .frame(maxWidth: .infinity, minHeight: 44)
                    }
                }
                .padding()
                .background(Theme.surface1)
                .clipShape(RoundedRectangle(cornerRadius: 18))

                VStack(alignment: .leading, spacing: 10) {
                    Text("Stream Deck Macros").font(.subheadline.bold()).foregroundStyle(.secondary)
                    LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 10) {
                        ActionBtn("Browser", "globe") { store.performCommand(["action": "deck.run", "macro": "browser"]) }
                        ActionBtn("Explorer", "folder") { store.performCommand(["action": "deck.run", "macro": "explorer"]) }
                        ActionBtn("Task Mgr", "cpu") { store.performCommand(["action": "deck.run", "macro": "task_manager"]) }
                        ActionBtn("Desktop", "macwindow") { store.performCommand(["action": "deck.run", "macro": "desktop"]) }
                        ActionBtn("Screenshot", "camera.viewfinder") { store.performCommand(["action": "deck.run", "macro": "screenshot"]) }
                        ActionBtn("Mute", "speaker.slash") { store.performCommand(["action": "deck.run", "macro": "mute"]) }
                    }
                    HStack {
                        Text("Custom Buttons").font(.caption.bold()).foregroundStyle(.secondary)
                        Spacer()
                        Button("+ Add") {
                            editingCustomBtn = nil
                            showCustomBtnSheet = true
                        }
                        .font(.caption.bold())
                    }
                    .padding(.top, 6)
                    if !store.customButtons.isEmpty {
                        let keyedButtons = store.customButtons.enumerated().map { idx, btn in
                            KeyedItem(id: btn["id"] ?? "custom-\(idx)", value: btn)
                        }
                        LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 8) {
                            ForEach(keyedButtons) { item in
                                let btn = item.value
                                Button {
                                    store.performCommand(["action": "deck.custom_run", "id": btn["id"] ?? ""])
                                } label: {
                                    Label(btn["label"] ?? "Btn", systemImage: "bolt.fill")
                                        .font(.caption.bold())
                                        .foregroundStyle(.primary)
                                        .frame(maxWidth: .infinity, minHeight: 44)
                                        .padding(.vertical, 8)
                                        .background(Theme.surface2)
                                        .clipShape(RoundedRectangle(cornerRadius: 12))
                                }
                                .contextMenu {
                                    Button("Edit") {
                                        editingCustomBtn = btn
                                        showCustomBtnSheet = true
                                    }
                                    Button("Delete", role: .destructive) {
                                        store.deleteCustomButton(id: btn["id"] ?? "")
                                    }
                                }
                            }
                        }
                    }
                }
                .padding()
                .background(Theme.surface1)
                .clipShape(RoundedRectangle(cornerRadius: 18))

                VStack(alignment: .leading, spacing: 8) {
                    HStack {
                        Text("Verified PC Scripts").font(.subheadline.bold()).foregroundStyle(.secondary)
                        Spacer()
                        Button("Refresh") { Task { await store.refreshVerifiedScripts() } }
                    }
                    if store.verifiedScripts.isEmpty {
                        Text("Configure allowed scripts locally in /desktop on PC.").font(.caption).foregroundStyle(.secondary)
                    } else {
                        let keyedScripts = store.verifiedScripts.enumerated().map { idx, sc in
                            KeyedItem(id: (sc["id"] as? String) ?? "sc-\(idx)", value: sc)
                        }
                        ForEach(keyedScripts) { item in
                            let sc = item.value
                            HStack {
                                VStack(alignment: .leading) {
                                    Text((sc["name"] as? String) ?? "Script").font(.callout.bold())
                                    if let desc = sc["description"] as? String, !desc.isEmpty {
                                        Text(desc).font(.caption).foregroundStyle(.secondary)
                                    }
                                }
                                Spacer()
                                Button("Run") {
                                    pendingScript = sc
                                }
                                .buttonStyle(.borderedProminent)
                                .tint(Theme.accent)
                            }
                        }
                    }
                }
                .padding()
                .background(Theme.surface1)
                .clipShape(RoundedRectangle(cornerRadius: 18))

                VStack(alignment: .leading, spacing: 8) {
                    HStack {
                        Text("PC Processes").font(.subheadline.bold()).foregroundStyle(.secondary)
                        Spacer()
                        Button("Refresh") { Task { await store.refreshProcesses() } }
                    }
                    if store.processes.isEmpty {
                        Text("Tap Refresh to view top processes.").font(.caption).foregroundStyle(.secondary)
                    } else {
                        let keyedProcs = store.processes.enumerated().map { idx, proc in
                            let pid = (proc["pid"] as? NSNumber)?.intValue ?? idx
                            return KeyedItem(id: "pid-\(pid)-\(idx)", value: proc)
                        }
                        ForEach(keyedProcs) { item in
                            let proc = item.value
                            let pid = (proc["pid"] as? NSNumber)?.intValue ?? 0
                            let name = (proc["name"] as? String) ?? "process"
                            let mb = (proc["mem_mb"] as? NSNumber)?.intValue ?? 0
                            HStack {
                                VStack(alignment: .leading) {
                                    Text(name).font(.callout.bold()).foregroundStyle(.primary).lineLimit(1)
                                    Text("PID \(pid) • \(mb) MB").font(.caption).foregroundStyle(.secondary)
                                }
                                Spacer()
                                Button {
                                    killConfirmPid = pid
                                    killConfirmName = name
                                } label: {
                                    Image(systemName: "xmark.circle.fill")
                                        .foregroundColor(Theme.danger)
                                        .frame(minWidth: 44, minHeight: 44)
                                        .contentShape(Rectangle())
                                }
                                .accessibilityLabel("Terminate \(name)")
                            }
                            .padding(.vertical, 4)
                        }
                    }
                }
                .padding()
                .background(Theme.surface1)
                .clipShape(RoundedRectangle(cornerRadius: 18))
            }
            .padding()
        }
        .background(Theme.bg)
        .onAppear {
            Task {
                await store.refreshCustomButtons()
                await store.refreshVerifiedScripts()
                await store.refreshProcesses()
            }
        }
        .sheet(isPresented: $showPresenterSheet) {
            PresenterModeSheet()
        }
        .sheet(isPresented: $showCustomBtnSheet) {
            CustomButtonEditorSheet(existing: editingCustomBtn)
        }
        .alert("Run Verified Script?", isPresented: Binding(get: { pendingScript != nil }, set: { if !$0 { pendingScript = nil } })) {
            Button("Run") {
                if let sc = pendingScript, let sid = sc["id"] as? String {
                    let sname = (sc["name"] as? String) ?? sid
                    Task {
                        let out = await store.runVerifiedScript(id: sid, name: sname)
                        scriptOutputTitle = sname
                        scriptOutputBody = out
                        showScriptOutput = true
                    }
                }
                pendingScript = nil
            }
            Button("Cancel", role: .cancel) { pendingScript = nil }
        } message: {
            Text((pendingScript?["name"] as? String) ?? "")
        }
        .alert(scriptOutputTitle, isPresented: $showScriptOutput) {
            Button("OK", role: .cancel) {}
        } message: {
            Text(scriptOutputBody)
        }
        .alert("Terminate Process?", isPresented: Binding(get: { killConfirmPid != nil }, set: { if !$0 { killConfirmPid = nil } })) {
            Button("Terminate", role: .destructive) {
                if let pid = killConfirmPid {
                    store.performCommand(["action": "processes.kill", "pid": pid], successNote: "Terminated \(killConfirmName)")
                    Task { await store.refreshProcesses() }
                }
                killConfirmPid = nil
            }
            Button("Cancel", role: .cancel) { killConfirmPid = nil }
        } message: {
            Text("Terminate \(killConfirmName) (PID \(killConfirmPid ?? 0))?")
        }
    }
}
