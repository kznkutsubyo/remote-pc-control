import SwiftUI
import UIKit

struct ScreenLiveSheet: View {
    @Environment(\.dismiss) var dismiss

    var body: some View {
        NavigationStack {
            ScreenLivePaneView(isEmbedded: false)
                .navigationTitle("Live Screen")
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("Close") { dismiss() } }
                }
        }
    }
}

struct ScreenLivePaneView: View {
    @EnvironmentObject var store: AppStore
    var isEmbedded: Bool = false
    @State private var screenImage: UIImage?
    @State private var monitors: [[String: Any]] = []
    @State private var selectedMonitor: Int = 0
    @State private var tapButton: String = "left"
    @State private var autoRefresh = true
    @State private var usingPollingFallback = false
    @State private var statusText = "Connecting to PC screen..."

    var body: some View {
            VStack(spacing: 12) {
                if monitors.count > 1 {
                    let keyedMons = monitors.enumerated().map { idx, mon in
                        KeyedItem(id: "mon-\((mon["id"] as? NSNumber)?.intValue ?? idx)", value: (idx, mon))
                    }
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack {
                            ForEach(keyedMons) { item in
                                let (idx, mon) = item.value
                                Button((mon["name"] as? String) ?? "Monitor \(idx + 1)") {
                                    selectedMonitor = (mon["id"] as? NSNumber)?.intValue ?? idx
                                    if !autoRefresh {
                                        Task { await capture() }
                                    }
                                }
                                .buttonStyle(.borderedProminent)
                                .tint(selectedMonitor == idx ? Theme.accent : Theme.surface2)
                            }
                        }
                    }
                }

                GeometryReader { geo in
                    ZStack {
                        RoundedRectangle(cornerRadius: 14).fill(Theme.surface1)
                        if let img = screenImage {
                            Image(uiImage: img)
                                .resizable()
                                .aspectRatio(contentMode: .fit)
                                .clipShape(RoundedRectangle(cornerRadius: 12))
                                .gesture(
                                    DragGesture(minimumDistance: 0)
                                        .onEnded { value in
                                            let nx = max(0.0, min(1.0, value.location.x / max(1.0, geo.size.width)))
                                            let ny = max(0.0, min(1.0, value.location.y / max(1.0, geo.size.height)))
                                            Task {
                                                guard let p = store.activeProfile else { return }
                                                do {
                                                    _ = try await store.callAction(profile: p, payload: [
                                                        "action": "screen.tap",
                                                        "nx": nx,
                                                        "ny": ny,
                                                        "monitor": selectedMonitor,
                                                        "button": tapButton,
                                                    ])
                                                    if !autoRefresh || usingPollingFallback {
                                                        try? await Task.sleep(nanoseconds: 250_000_000)
                                                        await capture()
                                                    }
                                                } catch {
                                                    statusText = "Tap failed: \(error.localizedDescription)"
                                                }
                                            }
                                        }
                                )
                        } else {
                            Text(statusText).foregroundStyle(.secondary).padding()
                        }
                    }
                }

                Picker("Tap Mode", selection: $tapButton) {
                    Text("Left Click").tag("left")
                    Text("Right Click").tag("right")
                    Text("Double Click").tag("double")
                }
                .pickerStyle(.segmented)

                HStack {
                    Toggle("Auto Refresh", isOn: $autoRefresh)
                    Spacer()
                    Button("Capture") { Task { await capture() } }
                        .buttonStyle(.borderedProminent)
                        .tint(Theme.accent)
                }
            }
            .padding()
            .background(Theme.bg)
            .task(id: "\(autoRefresh)-\(selectedMonitor)") {
                guard let profile = store.activeProfile else { return }
                if !autoRefresh {
                    if screenImage == nil {
                        await capture()
                    }
                    return
                }
                if !usingPollingFallback {
                    do {
                        try await store.streamScreenMjpg(
                            profile: profile,
                            monitor: selectedMonitor,
                            fps: 8,
                            quality: 58,
                            maxWidth: 960,
                            onMonitors: { mons in
                                self.monitors = mons
                            },
                            onFrame: { img in
                                self.screenImage = img
                                self.statusText = ""
                            }
                        )
                        return
                    } catch RemoteError.mjpgUnsupported {
                        usingPollingFallback = true
                    } catch is CancellationError {
                        return
                    } catch {
                        if !Task.isCancelled {
                            statusText = error.localizedDescription
                        }
                        return
                    }
                }
                while !Task.isCancelled && autoRefresh {
                    await capture()
                    try? await Task.sleep(nanoseconds: 650_000_000)
                }
            }
    }

    private func capture() async {
        guard let profile = store.activeProfile else { return }
        do {
            let res = try await store.callAction(profile: profile, payload: [
                "action": "screen.capture",
                "monitor": selectedMonitor,
                "max_width": 960,
                "quality": 60,
            ])
            if let b64 = res["image_b64"] as? String,
               let data = Data(base64Encoded: b64),
               let img = UIImage(data: data)
            {
                screenImage = img
                monitors = (res["monitors"] as? [[String: Any]]) ?? monitors
                statusText = ""
            }
        } catch {
            statusText = error.localizedDescription
        }
    }
}
